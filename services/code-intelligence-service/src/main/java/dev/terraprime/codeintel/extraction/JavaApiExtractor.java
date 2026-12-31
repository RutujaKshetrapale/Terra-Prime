package dev.terraprime.codeintel.extraction;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.body.RecordDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.ArrayInitializerExpr;
import com.github.javaparser.ast.expr.BinaryExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.MemberValuePair;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.NormalAnnotationExpr;
import com.github.javaparser.ast.expr.SingleMemberAnnotationExpr;
import com.github.javaparser.ast.expr.StringLiteralExpr;
import dev.terraprime.codeintel.extraction.model.DtoProperty;
import dev.terraprime.codeintel.extraction.model.EndpointParameter;
import dev.terraprime.codeintel.extraction.model.ExtractedCallSite;
import dev.terraprime.codeintel.extraction.model.ExtractedDtoSchema;
import dev.terraprime.codeintel.extraction.model.ExtractedEndpoint;
import dev.terraprime.codeintel.extraction.model.ExtractionConfidence;
import dev.terraprime.codeintel.extraction.model.ExtractionWarning;
import dev.terraprime.codeintel.extraction.model.FileExtractionResult;
import dev.terraprime.codeintel.extraction.model.FileParseStatus;
import dev.terraprime.codeintel.extraction.model.SourceLanguage;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic Stage 5 Java API, DTO, and outbound HTTP call-site extractor combining
 * {@link TreeSitterJavaScanner} (CST pre-filter & syntax diagnostics) and JavaParser 21 AST analysis.
 */
@Component
public class JavaApiExtractor {

    private static final String PARSER_NAME = "javaparser+tree-sitter-java";
    private static final String PARSER_VERSION = "3.28.2";

    private static final Map<String, String> MAPPING_METHOD_MAP = Map.of(
            "GetMapping", "GET",
            "PostMapping", "POST",
            "PutMapping", "PUT",
            "PatchMapping", "PATCH",
            "DeleteMapping", "DELETE"
    );

    private static final Set<String> NON_BODY_TYPES = Set.of(
            "String", "Integer", "int", "Long", "long", "Double", "double", "Boolean", "boolean",
            "UUID", "Principal", "Authentication", "HttpServletRequest", "HttpServletResponse",
            "BindingResult", "Pageable", "Model"
    );

    private static final Set<String> HTTP_METHOD_NAMES = Set.of(
            "get", "post", "put", "patch", "delete", "head", "options"
    );

    private static final Pattern HOST_PATTERN = Pattern.compile("^https?://([^/]+)");

    private final TreeSitterJavaScanner treeSitterScanner;
    private final ParserConfiguration parserConfig;

    public JavaApiExtractor(TreeSitterJavaScanner treeSitterScanner) {
        this.treeSitterScanner = treeSitterScanner;
        this.parserConfig = new ParserConfiguration()
                .setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_21);
    }

    public FileExtractionResult extract(String filePath, String blobSha, String content) {
        String contentHash = SourceSanitizer.sha256Hex(content);
        TreeSitterJavaScanner.ScanOutcome tsOutcome = treeSitterScanner.inspect(content);

        List<ExtractionWarning> warnings = new ArrayList<>();
        if (tsOutcome.hasSyntaxErrors()) {
            warnings.add(new ExtractionWarning(
                    filePath,
                    tsOutcome.firstErrorLine(),
                    "JAVA_TREE_SITTER_SYNTAX",
                    SourceSanitizer.sanitizeText(tsOutcome.diagnosticSummary(), 240),
                    "WARNING"));
        }

        if (!tsOutcome.relevantForJavaParser()) {
            return new FileExtractionResult(
                    filePath, SourceLanguage.JAVA, contentHash, blobSha,
                    FileParseStatus.PARSED, PARSER_NAME, PARSER_VERSION,
                    List.of(), List.of(), List.of(), warnings, null);
        }

        JavaParser javaParser = new JavaParser(parserConfig);
        ParseResult<CompilationUnit> parseResult = javaParser.parse(content);
        if (!parseResult.isSuccessful() || parseResult.getResult().isEmpty()) {
            int errLine = tsOutcome.firstErrorLine();
            String msg = parseResult.getProblems().isEmpty()
                    ? "JavaParser failed to parse compilation unit"
                    : parseResult.getProblems().getFirst().getMessage();
            warnings.add(new ExtractionWarning(
                    filePath,
                    errLine,
                    "JAVA_SYNTAX_ERROR",
                    SourceSanitizer.sanitizeText(msg, 240),
                    "ERROR"));
            return new FileExtractionResult(
                    filePath, SourceLanguage.JAVA, contentHash, blobSha,
                    FileParseStatus.FAILED, PARSER_NAME, PARSER_VERSION,
                    List.of(), List.of(), List.of(), warnings, null);
        }

        CompilationUnit cu = parseResult.getResult().get();
        List<ExtractedEndpoint> endpoints = new ArrayList<>();
        List<ExtractedDtoSchema> dtos = new ArrayList<>();
        List<ExtractedCallSite> callSites = new ArrayList<>();

        Map<String, String> constants = collectStringConstants(cu);

        for (RecordDeclaration recordDecl : cu.findAll(RecordDeclaration.class)) {
            dtos.add(extractRecordDto(filePath, recordDecl));
        }

        for (ClassOrInterfaceDeclaration classDecl : cu.findAll(ClassOrInterfaceDeclaration.class)) {

            boolean isRestController = hasAnnotation(classDecl.getAnnotations(), "RestController");
            boolean isMvcController = hasAnnotation(classDecl.getAnnotations(), "Controller");
            boolean classResponseBody = hasAnnotation(classDecl.getAnnotations(), "ResponseBody");
            Optional<AnnotationExpr> feignAnnotation = findAnnotation(classDecl.getAnnotations(), "FeignClient");

            if (feignAnnotation.isPresent()) {
                extractFeignClientCalls(filePath, classDecl, feignAnnotation.get(), constants, callSites);
                continue;
            }

            if (isRestController || isMvcController) {
                List<String> classPrefixes = extractMappingPaths(
                        findAnnotation(classDecl.getAnnotations(), "RequestMapping").orElse(null), constants);
                if (classPrefixes.isEmpty()) {
                    classPrefixes = List.of("");
                }

                for (MethodDeclaration method : classDecl.getMethods()) {
                    List<MappingSpec> mappings = extractMethodMappings(method, constants);
                    if (mappings.isEmpty()) {
                        continue;
                    }
                    boolean hasMethodResponseBody = hasAnnotation(method.getAnnotations(), "ResponseBody");
                    String returnTypeRaw = method.getType().asString();
                    boolean returnsResponseEntity = returnTypeRaw.startsWith("ResponseEntity");

                    // Do not assume every @Controller method is an HTTP JSON API (skip pure MVC view templates)
                    if (!isRestController && !classResponseBody && !hasMethodResponseBody && !returnsResponseEntity) {
                        warnings.add(new ExtractionWarning(
                                filePath,
                                lineOf(method),
                                "MVC_VIEW_METHOD_SKIPPED",
                                "Skipped @Controller method '" + method.getNameAsString()
                                        + "' without @ResponseBody or ResponseEntity return type",
                                "INFO"));
                        continue;
                    }
                    if (!method.isPublic()) {
                        warnings.add(new ExtractionWarning(
                                filePath,
                                lineOf(method),
                                "NON_PUBLIC_ENDPOINT_METHOD",
                                "Non-public method '" + method.getNameAsString() + "' carries HTTP mapping annotation",
                                "WARNING"));
                    }

                    String responseDto = unwrapType(returnTypeRaw);
                    List<EndpointParameter> params = new ArrayList<>();
                    String requestDto = null;
                    for (Parameter param : method.getParameters()) {
                        EndpointParameter extractedParam = extractParameter(param);
                        if (extractedParam != null) {
                            params.add(extractedParam);
                            if ("BODY".equals(extractedParam.location())) {
                                requestDto = extractedParam.type();
                            }
                        }
                    }

                    for (String prefix : classPrefixes) {
                        for (MappingSpec mapping : mappings) {
                            String route = composeRoute(prefix, mapping.path());
                            endpoints.add(new ExtractedEndpoint(
                                    filePath,
                                    lineOf(method),
                                    endLineOf(method),
                                    SourceLanguage.JAVA,
                                    classDecl.getNameAsString(),
                                    method.getNameAsString(),
                                    mapping.httpMethod(),
                                    SourceSanitizer.sanitizeText(route, 256),
                                    requestDto,
                                    responseDto,
                                    params,
                                    mapping.confidence(),
                                    mapping.confidence().score(),
                                    PARSER_NAME,
                                    PARSER_VERSION,
                                    List.of()));
                        }
                    }
                }
            } else if (!classDecl.isInterface()) {
                // Collect DTO classes (classes with fields and no Controller/Service/Component/Repository suffix/annotations)
                if (!hasAnnotation(classDecl.getAnnotations(), "Service")
                        && !hasAnnotation(classDecl.getAnnotations(), "Component")
                        && !hasAnnotation(classDecl.getAnnotations(), "Repository")
                        && !hasAnnotation(classDecl.getAnnotations(), "Configuration")
                        && !classDecl.getFields().isEmpty()) {
                    dtos.add(extractClassDto(filePath, classDecl));
                }
            }

            // Scan outbound HTTP client invocations inside methods of any class
            for (MethodDeclaration method : classDecl.getMethods()) {
                extractOutboundHttpCalls(filePath, classDecl.getNameAsString(), method, constants, callSites);
            }
        }

        return new FileExtractionResult(
                filePath,
                SourceLanguage.JAVA,
                contentHash,
                blobSha,
                FileParseStatus.PARSED,
                PARSER_NAME,
                PARSER_VERSION,
                endpoints,
                dtos,
                callSites,
                warnings,
                null);
    }

    private void extractFeignClientCalls(
            String filePath,
            ClassOrInterfaceDeclaration iface,
            AnnotationExpr feignAnn,
            Map<String, String> constants,
            List<ExtractedCallSite> out) {
        String serviceName = extractAnnotationAttribute(feignAnn, "name", constants)
                .or(() -> extractAnnotationAttribute(feignAnn, "value", constants))
                .orElse(iface.getNameAsString());
        String baseUrl = extractAnnotationAttribute(feignAnn, "url", constants).orElse("");
        String classPrefix = extractMappingPaths(
                findAnnotation(iface.getAnnotations(), "RequestMapping").orElse(null), constants)
                .stream().findFirst().orElse("");

        for (MethodDeclaration method : iface.getMethods()) {
            List<MappingSpec> mappings = extractMethodMappings(method, constants);
            for (MappingSpec mapping : mappings) {
                String route = composeRoute(classPrefix, mapping.path());
                String target = baseUrl.isBlank() ? route : composeUrl(baseUrl, route);
                out.add(new ExtractedCallSite(
                        filePath,
                        lineOf(method),
                        SourceLanguage.JAVA,
                        iface.getNameAsString() + "." + method.getNameAsString(),
                        "openfeign",
                        mapping.httpMethod(),
                        SourceSanitizer.sanitizeText(target, 240),
                        SourceSanitizer.sanitizeText(serviceName, 120),
                        ExtractionConfidence.HIGH,
                        ExtractionConfidence.HIGH.score(),
                        PARSER_NAME,
                        PARSER_VERSION,
                        List.of()));
            }
        }
    }

    private void extractOutboundHttpCalls(
            String filePath,
            String className,
            MethodDeclaration method,
            Map<String, String> constants,
            List<ExtractedCallSite> out) {
        String symbol = className + "." + method.getNameAsString();
        method.findAll(MethodCallExpr.class).forEach(call -> {
            String name = call.getNameAsString();
            String scopeStr = call.getScope().map(Expression::toString).orElse("");

            // Fluent RestClient / WebClient: restClient.post().uri("...")
            if ("uri".equals(name) && !call.getArguments().isEmpty()) {
                String fullChain = call.toString();
                if (looksLikeHttpClientChain(fullChain)) {
                    String httpMethod = detectMethodInChain(call.getScope().orElse(null));
                    ResolvedString url = resolveExpression(call.getArgument(0), constants);
                    String clientLib = fullChain.contains("WebClient") || fullChain.contains("webClient")
                            ? "webclient"
                            : "restclient";
                    out.add(new ExtractedCallSite(
                            filePath,
                            lineOf(call),
                            SourceLanguage.JAVA,
                            symbol,
                            clientLib,
                            httpMethod,
                            SourceSanitizer.sanitizeText(url.value(), 240),
                            extractHostHint(url.value()),
                            url.confidence(),
                            url.confidence().score(),
                            PARSER_NAME,
                            PARSER_VERSION,
                            List.of()));
                }
                return;
            }

            // RestTemplate: getForObject, postForEntity, postForObject, put, delete, exchange
            if (scopeStr.toLowerCase(Locale.ROOT).contains("resttemplate")
                    && Set.of("getForObject", "getForEntity", "postForObject", "postForEntity",
                            "put", "delete", "exchange").contains(name)
                    && !call.getArguments().isEmpty()) {
                String httpMethod = switch (name) {
                    case "postForObject", "postForEntity" -> "POST";
                    case "put" -> "PUT";
                    case "delete" -> "DELETE";
                    case "exchange" -> call.getArguments().size() >= 2
                            ? normalizeHttpMethod(call.getArgument(1).toString())
                            : "GET";
                    default -> "GET";
                };
                ResolvedString url = resolveExpression(call.getArgument(0), constants);
                out.add(new ExtractedCallSite(
                        filePath,
                        lineOf(call),
                        SourceLanguage.JAVA,
                        symbol,
                        "resttemplate",
                        httpMethod,
                        SourceSanitizer.sanitizeText(url.value(), 240),
                        extractHostHint(url.value()),
                        url.confidence(),
                        url.confidence().score(),
                        PARSER_NAME,
                        PARSER_VERSION,
                        List.of()));
            }
        });
    }

    private static boolean looksLikeHttpClientChain(String chain) {
        String lower = chain.toLowerCase(Locale.ROOT);
        return lower.contains("restclient")
                || lower.contains("webclient")
                || lower.contains(".get()")
                || lower.contains(".post()")
                || lower.contains(".put()")
                || lower.contains(".patch()")
                || lower.contains(".delete()")
                || lower.contains(".method(");
    }

    private static String detectMethodInChain(Expression scope) {
        Expression cur = scope;
        while (cur instanceof MethodCallExpr mce) {
            String mName = mce.getNameAsString().toLowerCase(Locale.ROOT);
            if (HTTP_METHOD_NAMES.contains(mName)) {
                return mName.toUpperCase(Locale.ROOT);
            }
            if ("method".equals(mName) && !mce.getArguments().isEmpty()) {
                return normalizeHttpMethod(mce.getArgument(0).toString());
            }
            cur = mce.getScope().orElse(null);
        }
        return "GET";
    }

    private static String normalizeHttpMethod(String raw) {
        String upper = raw.toUpperCase(Locale.ROOT);
        for (String m : List.of("POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS", "GET")) {
            if (upper.contains(m)) {
                return m;
            }
        }
        return "GET";
    }

    private EndpointParameter extractParameter(Parameter param) {
        String type = SourceSanitizer.sanitizeText(param.getTypeAsString(), 80);
        String name = param.getNameAsString();

        if (hasAnnotation(param.getAnnotations(), "RequestBody")) {
            return new EndpointParameter(name, "BODY", unwrapType(type) != null ? unwrapType(type) : type, true);
        }
        Optional<AnnotationExpr> pathVar = findAnnotation(param.getAnnotations(), "PathVariable");
        if (pathVar.isPresent()) {
            String attr = extractAnnotationSingleOrValue(pathVar.get()).orElse(name);
            return new EndpointParameter(attr, "PATH", type, true);
        }
        Optional<AnnotationExpr> reqParam = findAnnotation(param.getAnnotations(), "RequestParam");
        if (reqParam.isPresent()) {
            String attr = extractAnnotationSingleOrValue(reqParam.get()).orElse(name);
            boolean req = !param.getAnnotations().toString().contains("required = false");
            return new EndpointParameter(attr, "QUERY", type, req);
        }
        Optional<AnnotationExpr> reqHeader = findAnnotation(param.getAnnotations(), "RequestHeader");
        if (reqHeader.isPresent()) {
            String attr = extractAnnotationSingleOrValue(reqHeader.get()).orElse(name);
            boolean req = !param.getAnnotations().toString().contains("required = false");
            return new EndpointParameter(attr, "HEADER", type, req);
        }
        if (!NON_BODY_TYPES.contains(type) && Character.isUpperCase(type.charAt(0))) {
            return new EndpointParameter(name, "QUERY", type, false);
        }
        return null;
    }

    private ExtractedDtoSchema extractRecordDto(String filePath, RecordDeclaration recordDecl) {
        List<DtoProperty> props = new ArrayList<>();
        for (Parameter param : recordDecl.getParameters()) {
            List<String> constraints = extractConstraintAnnotations(param.getAnnotations());
            boolean required = isRequiredField(param.getTypeAsString(), param.getAnnotations());
            props.add(new DtoProperty(
                    param.getNameAsString(),
                    SourceSanitizer.sanitizeText(param.getTypeAsString(), 100),
                    required,
                    constraints));
        }
        return new ExtractedDtoSchema(
                recordDecl.getNameAsString(),
                filePath,
                lineOf(recordDecl),
                SourceLanguage.JAVA,
                props);
    }

    private ExtractedDtoSchema extractClassDto(String filePath, ClassOrInterfaceDeclaration classDecl) {
        List<DtoProperty> props = new ArrayList<>();
        for (FieldDeclaration field : classDecl.getFields()) {
            if (field.isStatic()) {
                continue;
            }
            List<String> constraints = extractConstraintAnnotations(field.getAnnotations());
            for (VariableDeclarator var : field.getVariables()) {
                String type = SourceSanitizer.sanitizeText(var.getTypeAsString(), 100);
                boolean required = isRequiredField(type, field.getAnnotations());
                props.add(new DtoProperty(var.getNameAsString(), type, required, constraints));
            }
        }
        return new ExtractedDtoSchema(
                classDecl.getNameAsString(),
                filePath,
                lineOf(classDecl),
                SourceLanguage.JAVA,
                props);
    }

    private static List<String> extractConstraintAnnotations(List<AnnotationExpr> annotations) {
        List<String> list = new ArrayList<>();
        for (AnnotationExpr ann : annotations) {
            String n = ann.getNameAsString();
            if (Set.of("NotNull", "NotBlank", "NotEmpty", "Size", "Min", "Max",
                    "DecimalMin", "DecimalMax", "Pattern", "Email", "Positive", "JsonProperty").contains(n)) {
                list.add(SourceSanitizer.sanitizeText(ann.toString(), 80));
            }
        }
        return list;
    }

    private static boolean isRequiredField(String type, List<AnnotationExpr> annotations) {
        if (hasAnnotation(annotations, "NotNull")
                || hasAnnotation(annotations, "NotBlank")
                || hasAnnotation(annotations, "NotEmpty")) {
            return true;
        }
        return !type.startsWith("Optional<") && !hasAnnotation(annotations, "Nullable");
    }

    private List<MappingSpec> extractMethodMappings(MethodDeclaration method, Map<String, String> constants) {
        List<MappingSpec> specs = new ArrayList<>();
        for (AnnotationExpr ann : method.getAnnotations()) {
            String name = ann.getNameAsString();
            if (MAPPING_METHOD_MAP.containsKey(name)) {
                String httpMethod = MAPPING_METHOD_MAP.get(name);
                List<String> paths = extractMappingPaths(ann, constants);
                if (paths.isEmpty()) {
                    paths = List.of("");
                }
                for (String p : paths) {
                    specs.add(new MappingSpec(httpMethod, p, ExtractionConfidence.HIGH));
                }
            } else if ("RequestMapping".equals(name)) {
                List<String> paths = extractMappingPaths(ann, constants);
                if (paths.isEmpty()) {
                    paths = List.of("");
                }
                List<String> methods = extractRequestMappingMethods(ann);
                if (methods.isEmpty()) {
                    methods = List.of("GET");
                }
                for (String m : methods) {
                    for (String p : paths) {
                        specs.add(new MappingSpec(m, p, ExtractionConfidence.HIGH));
                    }
                }
            }
        }
        return specs;
    }

    private List<String> extractMappingPaths(AnnotationExpr ann, Map<String, String> constants) {
        if (ann == null) {
            return List.of();
        }
        if (ann instanceof SingleMemberAnnotationExpr single) {
            return extractPathsFromExpression(single.getMemberValue(), constants);
        }
        if (ann instanceof NormalAnnotationExpr normal) {
            for (MemberValuePair pair : normal.getPairs()) {
                String key = pair.getNameAsString();
                if ("value".equals(key) || "path".equals(key)) {
                    return extractPathsFromExpression(pair.getValue(), constants);
                }
            }
        }
        return List.of();
    }

    private List<String> extractPathsFromExpression(Expression expr, Map<String, String> constants) {
        if (expr instanceof ArrayInitializerExpr arr) {
            List<String> out = new ArrayList<>();
            for (Expression e : arr.getValues()) {
                out.add(resolveExpression(e, constants).value());
            }
            return out;
        }
        return List.of(resolveExpression(expr, constants).value());
    }

    private List<String> extractRequestMappingMethods(AnnotationExpr ann) {
        if (!(ann instanceof NormalAnnotationExpr normal)) {
            return List.of();
        }
        List<String> methods = new ArrayList<>();
        for (MemberValuePair pair : normal.getPairs()) {
            if ("method".equals(pair.getNameAsString())) {
                String text = pair.getValue().toString().toUpperCase(Locale.ROOT);
                for (String candidate : List.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS")) {
                    if (text.contains(candidate)) {
                        methods.add(candidate);
                    }
                }
            }
        }
        return methods;
    }

    private static Map<String, String> collectStringConstants(CompilationUnit cu) {
        Map<String, String> constants = new LinkedHashMap<>();
        cu.findAll(FieldDeclaration.class).forEach(field -> {
            if (field.isStatic() && field.isFinal()) {
                for (VariableDeclarator var : field.getVariables()) {
                    var.getInitializer().ifPresent(init -> {
                        if (init instanceof StringLiteralExpr lit) {
                            constants.put(var.getNameAsString(), lit.asString());
                        }
                    });
                }
            }
        });
        return constants;
    }

    private static ResolvedString resolveExpression(Expression expr, Map<String, String> constants) {
        if (expr instanceof StringLiteralExpr lit) {
            return new ResolvedString(lit.asString(), ExtractionConfidence.HIGH);
        }
        if (expr instanceof NameExpr name && constants.containsKey(name.getNameAsString())) {
            return new ResolvedString(constants.get(name.getNameAsString()), ExtractionConfidence.HIGH);
        }
        if (expr instanceof FieldAccessExpr fa && constants.containsKey(fa.getNameAsString())) {
            return new ResolvedString(constants.get(fa.getNameAsString()), ExtractionConfidence.HIGH);
        }
        if (expr instanceof BinaryExpr bin && bin.getOperator() == BinaryExpr.Operator.PLUS) {
            ResolvedString left = resolveExpression(bin.getLeft(), constants);
            ResolvedString right = resolveExpression(bin.getRight(), constants);
            if (left.confidence() == ExtractionConfidence.HIGH && right.confidence() == ExtractionConfidence.HIGH) {
                return new ResolvedString(left.value() + right.value(), ExtractionConfidence.MEDIUM);
            }
            return new ResolvedString(left.value() + right.value(), ExtractionConfidence.LOW);
        }
        return new ResolvedString("{" + SourceSanitizer.sanitizeText(expr.toString(), 60) + "}",
                ExtractionConfidence.LOW);
    }

    private static Optional<String> extractAnnotationAttribute(
            AnnotationExpr ann, String attrName, Map<String, String> constants) {
        if (ann instanceof SingleMemberAnnotationExpr single && "value".equals(attrName)) {
            return Optional.of(resolveExpression(single.getMemberValue(), constants).value());
        }
        if (ann instanceof NormalAnnotationExpr normal) {
            for (MemberValuePair pair : normal.getPairs()) {
                if (attrName.equals(pair.getNameAsString())) {
                    return Optional.of(resolveExpression(pair.getValue(), constants).value());
                }
            }
        }
        return Optional.empty();
    }

    private static Optional<String> extractAnnotationSingleOrValue(AnnotationExpr ann) {
        if (ann instanceof SingleMemberAnnotationExpr single && single.getMemberValue() instanceof StringLiteralExpr lit) {
            return Optional.of(lit.asString());
        }
        if (ann instanceof NormalAnnotationExpr normal) {
            for (MemberValuePair pair : normal.getPairs()) {
                if (("value".equals(pair.getNameAsString()) || "name".equals(pair.getNameAsString()))
                        && pair.getValue() instanceof StringLiteralExpr lit) {
                    return Optional.of(lit.asString());
                }
            }
        }
        return Optional.empty();
    }

    private static boolean hasAnnotation(List<AnnotationExpr> annotations, String simpleName) {
        return findAnnotation(annotations, simpleName).isPresent();
    }

    private static Optional<AnnotationExpr> findAnnotation(List<AnnotationExpr> annotations, String simpleName) {
        for (AnnotationExpr ann : annotations) {
            String name = ann.getNameAsString();
            if (simpleName.equals(name) || name.endsWith("." + simpleName)) {
                return Optional.of(ann);
            }
        }
        return Optional.empty();
    }

    private static String unwrapType(String rawType) {
        if (rawType == null || rawType.isBlank()) {
            return null;
        }
        String t = rawType.trim();
        for (String wrapper : List.of("ResponseEntity<", "Optional<", "CompletableFuture<", "Mono<", "Flux<", "List<", "Set<")) {
            if (t.startsWith(wrapper) && t.endsWith(">")) {
                t = t.substring(wrapper.length(), t.length() - 1).trim();
            }
        }
        if (Set.of("void", "Void", "Object", "?").contains(t)) {
            return null;
        }
        return SourceSanitizer.sanitizeText(t, 120);
    }

    private static String composeRoute(String prefix, String subPath) {
        String p1 = prefix != null ? prefix.trim().replaceAll("^/+|/+$", "") : "";
        String p2 = subPath != null ? subPath.trim().replaceAll("^/+|/+$", "") : "";
        if (p1.isEmpty() && p2.isEmpty()) {
            return "/";
        }
        if (p1.isEmpty()) {
            return "/" + p2;
        }
        if (p2.isEmpty()) {
            return "/" + p1;
        }
        return "/" + p1 + "/" + p2;
    }

    private static String composeUrl(String baseUrl, String path) {
        String b = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        String p = path.startsWith("/") ? path : "/" + path;
        return b + p;
    }

    private static String extractHostHint(String url) {
        Matcher m = HOST_PATTERN.matcher(url);
        return m.find() ? m.group(1) : null;
    }

    private static int lineOf(com.github.javaparser.ast.Node node) {
        return node.getBegin().map(pos -> pos.line).orElse(1);
    }

    private static int endLineOf(com.github.javaparser.ast.Node node) {
        return node.getEnd().map(pos -> pos.line).orElse(lineOf(node));
    }

    private record MappingSpec(String httpMethod, String path, ExtractionConfidence confidence) {
    }

    private record ResolvedString(String value, ExtractionConfidence confidence) {
    }
}
