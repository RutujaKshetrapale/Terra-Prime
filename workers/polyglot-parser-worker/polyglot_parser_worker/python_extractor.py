from __future__ import annotations

import posixpath
import re
from typing import Any

import libcst as cst
from libcst.metadata import MetadataWrapper, PositionProvider

from polyglot_parser_worker.models import (
    DtoProperty,
    EndpointParameter,
    ExtractedCallSite,
    ExtractedDtoSchema,
    ExtractedEndpoint,
    ExtractionWarning,
    FileExtractionResult,
)
from polyglot_parser_worker.security import sanitize_untrusted_text, sha256_text

PARSER_NAME = "libcst-python-extractor"
PARSER_VERSION = libcst_version = getattr(cst, "__version__", "1.x")

HTTP_METHODS = {"get", "post", "put", "patch", "delete", "options", "head"}
CLIENT_MODULES = {"httpx", "requests", "aiohttp"}
CLIENT_VAR_HINTS = {
    "client",
    "http_client",
    "async_client",
    "session",
    "payments_client",
    "api_client",
}
SKIP_BODY_TYPES = {
    "str",
    "int",
    "float",
    "bool",
    "bytes",
    "Request",
    "Response",
    "BackgroundTasks",
    "Depends",
    "Session",
    "AsyncSession",
}
PATH_PARAM_RE = re.compile(r"\{([a-zA-Z_][a-zA-Z0-9_]*)\}")


def _code(node: cst.CSTNode | None) -> str:
    if node is None:
        return ""
    return cst.Module(body=[]).code_for_node(node).strip()


def _unquote(expr: cst.BaseExpression | None) -> str | None:
    if isinstance(expr, cst.SimpleString):
        raw = expr.evaluated_value
        return raw if isinstance(raw, str) else None
    if isinstance(expr, cst.ConcatenatedString):
        parts: list[str] = []
        for item in (expr.left, expr.right):
            val = _unquote(item)
            if val is None:
                return None
            parts.append(val)
        return "".join(parts)
    return None


def _compose_route(prefix: str, path: str) -> str:
    clean_prefix = (prefix or "").strip()
    clean_path = (path or "").strip()
    if not clean_prefix and not clean_path:
        return "/"
    combined = "/".join(
        segment.strip("/")
        for segment in (clean_prefix, clean_path)
        if segment and segment.strip("/")
    )
    return "/" + combined if combined else "/"


def _resolve_string_expr(
    expr: cst.BaseExpression | None,
    constants: dict[str, str],
) -> tuple[str | None, str, float]:
    """Resolve URL or route expression; returns (value, confidence, score)."""
    if expr is None:
        return None, "LOW", 0.35
    literal = _unquote(expr)
    if literal is not None:
        return literal, "HIGH", 0.85
    if isinstance(expr, cst.Name) and expr.value in constants:
        return constants[expr.value], "HIGH", 0.85
    if isinstance(expr, cst.FormattedString):
        rendered_parts: list[str] = []
        has_literal = False
        for part in expr.parts:
            if isinstance(part, cst.FormattedStringText):
                rendered_parts.append(part.value)
                has_literal = True
            elif isinstance(part, cst.FormattedStringExpression):
                expr_code = _code(part.expression)
                if expr_code in constants:
                    rendered_parts.append(constants[expr_code])
                else:
                    rendered_parts.append("{" + expr_code + "}")
        rendered = "".join(rendered_parts)
        if has_literal:
            return rendered, "MEDIUM", 0.60
        return rendered, "LOW", 0.35
    if isinstance(expr, cst.BinaryOperation) and isinstance(expr.operator, cst.Add):
        left_val, _, _ = _resolve_string_expr(expr.left, constants)
        right_val, _, _ = _resolve_string_expr(expr.right, constants)
        if left_val is not None and right_val is not None:
            return left_val + right_val, "MEDIUM", 0.60
        if left_val is not None:
            return left_val + "{expr}", "LOW", 0.35
        if right_val is not None:
            return "{base}" + right_val, "LOW", 0.35
    return None, "LOW", 0.35


def _extract_host_hint(target: str) -> str | None:
    match = re.match(r"^https?://([^/]+)", target)
    if match:
        return match.group(1)
    if target.startswith("{") and "}" in target:
        inner = target[1 : target.index("}")]
        if inner:
            return inner
    return None


def _unwrap_type_name(annotation_code: str) -> str:
    cleaned = annotation_code.strip()
    for wrapper in ("Optional[", "list[", "List[", "Sequence[", "Annotated["):
        if cleaned.startswith(wrapper) and cleaned.endswith("]"):
            inner = cleaned[len(wrapper) : -1]
            if wrapper == "Annotated[" and "," in inner:
                return inner.split(",", 1)[0].strip()
            return inner.split(",", 1)[0].strip()
    if "|" in cleaned:
        parts = [p.strip() for p in cleaned.split("|") if p.strip() != "None"]
        if parts:
            return parts[0]
    return cleaned


class _PythonModuleVisitor(cst.CSTVisitor):
    METADATA_DEPENDENCIES = (PositionProvider,)

    def __init__(self, file_path: str) -> None:
        self.file_path = file_path
        self.constants: dict[str, str] = {}
        self.router_prefixes: dict[str, str] = {}
        self.include_router_prefixes: dict[str, str] = {}
        self.dtos: list[ExtractedDtoSchema] = []
        self.dto_names: set[str] = set()
        self.endpoints: list[ExtractedEndpoint] = []
        self.endpoint_router_vars: list[str] = []
        self.call_sites: list[ExtractedCallSite] = []
        self.warnings: list[ExtractionWarning] = []
        self._func_stack: list[str] = []
        self._class_stack: list[str] = []

    def _line(self, node: cst.CSTNode) -> int:
        try:
            pos = self.get_metadata(PositionProvider, node)
            return pos.start.line
        except KeyError:
            return 1

    def _end_line(self, node: cst.CSTNode) -> int:
        try:
            pos = self.get_metadata(PositionProvider, node)
            return pos.end.line
        except KeyError:
            return self._line(node)

    def visit_Assign(self, node: cst.Assign) -> None:
        if len(node.targets) != 1:
            return
        target = node.targets[0].target
        if not isinstance(target, cst.Name):
            return
        var_name = target.value

        str_val = _unquote(node.value)
        if str_val is not None:
            self.constants[var_name] = str_val
            return

        if isinstance(node.value, cst.Call):
            callee = _code(node.value.func)
            if callee.endswith("APIRouter"):
                prefix = self._extract_kw_string(node.value, "prefix") or ""
                self.router_prefixes[var_name] = prefix
            elif callee.endswith("Blueprint"):
                prefix = self._extract_kw_string(node.value, "url_prefix") or ""
                self.router_prefixes[var_name] = prefix

    def visit_ClassDef(self, node: cst.ClassDef) -> None:
        self._class_stack.append(node.name.value)
        base_names = {_code(b.value).split(".")[-1] for b in node.bases}
        decorator_names = {_code(d.decorator).split(".")[-1].split("(")[0] for d in node.decorators}

        is_dto = (
            "BaseModel" in base_names
            or "TypedDict" in base_names
            or "dataclass" in decorator_names
        )
        if not is_dto:
            return

        props: list[DtoProperty] = []
        body_stmts = node.body.body if isinstance(node.body, cst.IndentedBlock) else []
        for stmt in body_stmts:
            if not isinstance(stmt, cst.SimpleStatementLine):
                continue
            for item in stmt.body:
                if isinstance(item, cst.AnnAssign) and isinstance(item.target, cst.Name):
                    field_name = item.target.value
                    if field_name.startswith("_"):
                        continue
                    type_str = _code(item.annotation.annotation)
                    required = True
                    constraints: list[str] = []
                    if "Optional[" in type_str or "| None" in type_str or "None |" in type_str:
                        required = False
                    if item.value is not None:
                        val_code = _code(item.value)
                        if val_code == "None":
                            required = False
                        elif (
                            isinstance(item.value, cst.Call)
                            and _code(item.value.func).endswith("Field")
                        ):
                            constraints.append(sanitize_untrusted_text(val_code, 120))
                            if item.value.args and _code(item.value.args[0].value) == "None":
                                required = False
                    props.append(
                        DtoProperty(
                            name=field_name,
                            type=sanitize_untrusted_text(type_str, 120),
                            required=required,
                            constraints=constraints,
                        )
                    )

        self.dto_names.add(node.name.value)
        self.dtos.append(
            ExtractedDtoSchema(
                name=node.name.value,
                file_path=self.file_path,
                line=self._line(node),
                language="PYTHON",
                properties=props,
            )
        )

    def leave_ClassDef(self, node: cst.ClassDef) -> None:
        if self._class_stack:
            self._class_stack.pop()

    def visit_FunctionDef(self, node: cst.FunctionDef) -> None:
        self._func_stack.append(node.name.value)
        for dec in node.decorators:
            self._inspect_route_decorator(node, dec)

    def leave_FunctionDef(self, node: cst.FunctionDef) -> None:
        if self._func_stack:
            self._func_stack.pop()

    def visit_Call(self, node: cst.Call) -> None:
        # Handle app.include_router(router, prefix="/api/v1")
        func_code = _code(node.func)
        if func_code.endswith(".include_router") and node.args:
            arg0 = _code(node.args[0].value)
            extra_prefix = self._extract_kw_string(node, "prefix") or ""
            if extra_prefix:
                self.include_router_prefixes[arg0] = extra_prefix
            return

        # Outbound HTTP call site detection
        if not isinstance(node.func, cst.Attribute):
            return
        method_attr = node.func.attr.value.lower()
        receiver = _code(node.func.value)
        receiver_leaf = receiver.split(".")[-1].lower()
        is_http_client = (
            receiver_leaf in CLIENT_MODULES
            or receiver_leaf in CLIENT_VAR_HINTS
            or "httpx" in receiver.lower()
            or "requests" in receiver.lower()
            or "aiohttp" in receiver.lower()
            or receiver_leaf.endswith("client")
        )
        if not is_http_client:
            return
        if method_attr not in HTTP_METHODS and method_attr != "request":
            return

        http_method = method_attr.upper()
        url_expr: cst.BaseExpression | None = None
        if method_attr == "request":
            if node.args:
                m_lit = _unquote(node.args[0].value)
                if m_lit:
                    http_method = m_lit.upper()
            if len(node.args) >= 2 and node.args[1].keyword is None:
                url_expr = node.args[1].value
            else:
                url_expr = self._extract_kw_expr(node, "url")
        else:
            url_expr = self._extract_kw_expr(node, "url")
            if url_expr is None and node.args and node.args[0].keyword is None:
                url_expr = node.args[0].value

        target_url, conf, score = _resolve_string_expr(url_expr, self.constants)
        if target_url is None:
            target_url = sanitize_untrusted_text(_code(url_expr) or "<dynamic>", 120)

        symbol = ".".join(self._class_stack + self._func_stack) or "<module>"
        client_lib = (
            "httpx"
            if "httpx" in receiver.lower()
            else "requests"
            if "requests" in receiver.lower()
            else "aiohttp"
            if "aiohttp" in receiver.lower()
            else receiver
        )
        self.call_sites.append(
            ExtractedCallSite(
                file_path=self.file_path,
                line=self._line(node),
                language="PYTHON",
                symbol_name=symbol,
                client_library=sanitize_untrusted_text(client_lib, 80),
                http_method=http_method,
                target_url_or_path=sanitize_untrusted_text(target_url, 240),
                resolved_host_hint=_extract_host_hint(target_url),
                confidence=conf,  # type: ignore[arg-type]
                confidence_score=score,
                parser_name=PARSER_NAME,
                parser_version=PARSER_VERSION,
            )
        )

    def _inspect_route_decorator(self, func: cst.FunctionDef, dec: cst.Decorator) -> None:
        if not isinstance(dec.decorator, cst.Call):
            return
        call = dec.decorator
        if not isinstance(call.func, cst.Attribute):
            return

        attr_name = call.func.attr.value.lower()
        router_name = _code(call.func.value)
        if attr_name not in HTTP_METHODS and attr_name not in ("route", "api_route"):
            return

        # Determine path expression
        path_expr = self._extract_kw_expr(call, "path") or self._extract_kw_expr(call, "rule")
        if path_expr is None and call.args and call.args[0].keyword is None:
            path_expr = call.args[0].value
        raw_path, conf, score = _resolve_string_expr(path_expr, self.constants)
        if raw_path is None:
            self.warnings.append(
                ExtractionWarning(
                    file_path=self.file_path,
                    line=self._line(dec),
                    code="DYNAMIC_ROUTE_PATH",
                    message=f"Could not statically resolve route path on {func.name.value}",
                    severity="WARNING",
                )
            )
            return

        prefix = self.router_prefixes.get(router_name, "")
        route_template = _compose_route(prefix, raw_path)

        methods: list[str]
        if attr_name in HTTP_METHODS:
            methods = [attr_name.upper()]
        else:
            methods = self._extract_methods_kw(call) or ["GET"]

        resp_model_expr = self._extract_kw_expr(call, "response_model")
        response_dto = _code(resp_model_expr) if resp_model_expr is not None else None
        if not response_dto and func.returns is not None:
            ret_type = _unwrap_type_name(_code(func.returns.annotation))
            if ret_type and ret_type not in ("None", "dict", "Any", "Response", "JSONResponse"):
                response_dto = ret_type

        request_dto, params = self._extract_func_params(func, route_template)
        controller_name = router_name or posixpath.basename(self.file_path)
        for http_method in methods:
            self.endpoint_router_vars.append(router_name)
            self.endpoints.append(
                ExtractedEndpoint(
                    file_path=self.file_path,
                    line=self._line(func),
                    end_line=self._end_line(func),
                    language="PYTHON",
                    controller_or_router=sanitize_untrusted_text(controller_name, 120),
                    symbol_name=func.name.value,
                    http_method=http_method,
                    route_template=sanitize_untrusted_text(route_template, 256),
                    request_dto=(
                        sanitize_untrusted_text(request_dto, 120) if request_dto else None
                    ),
                    response_dto=(
                        sanitize_untrusted_text(response_dto, 120) if response_dto else None
                    ),
                    parameters=params,
                    confidence=conf,  # type: ignore[arg-type]
                    confidence_score=score,
                    parser_name=PARSER_NAME,
                    parser_version=PARSER_VERSION,
                )
            )

    def _extract_func_params(
        self, func: cst.FunctionDef, route_template: str
    ) -> tuple[str | None, list[EndpointParameter]]:
        path_vars = set(PATH_PARAM_RE.findall(route_template))
        request_dto: str | None = None
        params: list[EndpointParameter] = []

        all_params = list(func.params.params) + list(func.params.kwonly_params)
        for param in all_params:
            name = param.name.value
            if name in ("self", "cls"):
                continue
            ann_code = _code(param.annotation.annotation) if param.annotation else "Any"
            base_type = _unwrap_type_name(ann_code)
            default_code = _code(param.default) if param.default else ""

            if name in path_vars or "Path(" in ann_code or "Path(" in default_code:
                params.append(
                    EndpointParameter(
                        name=name,
                        location="PATH",
                        type=sanitize_untrusted_text(base_type, 80),
                        required=True,
                    )
                )
            elif "Header(" in ann_code or "Header(" in default_code:
                params.append(
                    EndpointParameter(
                        name=name,
                        location="HEADER",
                        type=sanitize_untrusted_text(base_type, 80),
                        required=param.default is None and "Optional[" not in ann_code,
                    )
                )
            elif "Depends(" in ann_code or "Depends(" in default_code:
                continue
            elif (
                "Body(" in ann_code
                or "Body(" in default_code
                or base_type in self.dto_names
                or (
                    base_type
                    and base_type[0].isupper()
                    and base_type not in SKIP_BODY_TYPES
                    and not base_type.startswith("Optional[")
                )
            ):
                request_dto = base_type
                params.append(
                    EndpointParameter(
                        name=name,
                        location="BODY",
                        type=sanitize_untrusted_text(base_type, 80),
                        required=True,
                    )
                )
            elif param.annotation is not None:
                params.append(
                    EndpointParameter(
                        name=name,
                        location="QUERY",
                        type=sanitize_untrusted_text(base_type, 80),
                        required=param.default is None and "Optional[" not in ann_code,
                    )
                )

        return request_dto, params

    @staticmethod
    def _extract_kw_expr(call: cst.Call, kw: str) -> cst.BaseExpression | None:
        for arg in call.args:
            if arg.keyword is not None and arg.keyword.value == kw:
                return arg.value
        return None

    @classmethod
    def _extract_kw_string(cls, call: cst.Call, kw: str) -> str | None:
        return _unquote(cls._extract_kw_expr(call, kw))

    @classmethod
    def _extract_methods_kw(cls, call: cst.Call) -> list[str]:
        expr = cls._extract_kw_expr(call, "methods")
        if not isinstance(expr, (cst.List, cst.Tuple, cst.Set)):
            return []
        methods: list[str] = []
        for elem in expr.elements:
            val = _unquote(elem.value)
            if val:
                methods.append(val.upper())
        return methods


def extract_python_file(file_path: str, content: str) -> FileExtractionResult:
    content_hash = sha256_text(content)
    try:
        module = cst.parse_module(content)
        wrapper = MetadataWrapper(module, unsafe_skip_copy=True)
        visitor = _PythonModuleVisitor(file_path)
        wrapper.visit(visitor)
        resolved_endpoints: list[ExtractedEndpoint] = []
        for idx, ep in enumerate(visitor.endpoints):
            router_var = visitor.endpoint_router_vars[idx]
            include_prefix = visitor.include_router_prefixes.get(router_var, "")
            if include_prefix:
                composed = _compose_route(include_prefix, ep.route_template)
                ep = ep.model_copy(
                    update={"route_template": sanitize_untrusted_text(composed, 256)}
                )
            resolved_endpoints.append(ep)
        return FileExtractionResult(
            file_path=file_path,
            language="PYTHON",
            content_sha256=content_hash,
            status="PARSED",
            parser_name=PARSER_NAME,
            parser_version=PARSER_VERSION,
            endpoints=resolved_endpoints,
            dtos=visitor.dtos,
            call_sites=visitor.call_sites,
            warnings=visitor.warnings,
        )
    except cst.ParserSyntaxError as exc:
        return FileExtractionResult(
            file_path=file_path,
            language="PYTHON",
            content_sha256=content_hash,
            status="FAILED",
            parser_name=PARSER_NAME,
            parser_version=PARSER_VERSION,
            warnings=[
                ExtractionWarning(
                    file_path=file_path,
                    line=max(getattr(exc, "raw_line", 1), 1),
                    code="PYTHON_SYNTAX_ERROR",
                    message=sanitize_untrusted_text(f"LibCST parse error: {exc.message}", 250),
                    severity="ERROR",
                )
            ],
        )
    except Exception as exc:  # pragma: no cover - defensive guard for adversarial ASTs
        return FileExtractionResult(
            file_path=file_path,
            language="PYTHON",
            content_sha256=content_hash,
            status="FAILED",
            parser_name=PARSER_NAME,
            parser_version=PARSER_VERSION,
            warnings=[
                ExtractionWarning(
                    file_path=file_path,
                    line=1,
                    code="PYTHON_EXTRACTION_ERROR",
                    message=sanitize_untrusted_text(f"Python extraction error: {exc}", 250),
                    severity="ERROR",
                )
            ],
        )


def _normalize_export_check() -> Any:
    return extract_python_file
