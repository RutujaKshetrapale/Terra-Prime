import fs from "node:fs";
import path from "node:path";
import crypto from "node:crypto";
import ts from "typescript";

const PARSER_NAME = "typescript-compiler-api";
const PARSER_VERSION = ts.version;
const HTTP_METHODS = new Set(["GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "HEAD", "ALL"]);
const NEST_METHOD_DECORATORS = new Map([
  ["Get", "GET"],
  ["Post", "POST"],
  ["Put", "PUT"],
  ["Patch", "PATCH"],
  ["Delete", "DELETE"],
  ["Options", "OPTIONS"],
  ["Head", "HEAD"],
  ["All", "ALL"],
]);

function sha256(text) {
  return crypto.createHash("sha256").update(text, "utf8").digest("hex");
}

function sanitizeText(value, maxLen = 280) {
  const cleaned = String(value ?? "").replace(/[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]/g, " ").trim();
  return cleaned.length > maxLen ? `${cleaned.slice(0, maxLen - 3)}...` : cleaned;
}

function composeRoute(prefix, routePath) {
  const parts = [prefix || "", routePath || ""]
    .map((s) => s.trim().replace(/^\/+|\/+$/g, ""))
    .filter(Boolean);
  return parts.length === 0 ? "/" : `/${parts.join("/")}`;
}

function normalizeRouteParams(route) {
  return route.replace(/:([A-Za-z_][A-Za-z0-9_]*)/g, "{$1}");
}

function getLine(sourceFile, node) {
  return sourceFile.getLineAndCharacterOfPosition(node.getStart(sourceFile)).line + 1;
}

function getEndLine(sourceFile, node) {
  return sourceFile.getLineAndCharacterOfPosition(node.getEnd()).line + 1;
}

function getDecorators(node) {
  if (typeof ts.getDecorators === "function") {
    return ts.getDecorators(node) || [];
  }
  return [];
}

function resolveStringExpression(expr, constants) {
  if (!expr) return { value: null, confidence: "LOW", score: 0.35 };
  if (ts.isStringLiteral(expr) || ts.isNoSubstitutionTemplateLiteral(expr)) {
    return { value: expr.text, confidence: "HIGH", score: 0.85 };
  }
  if (ts.isIdentifier(expr) && constants.has(expr.text)) {
    return { value: constants.get(expr.text), confidence: "HIGH", score: 0.85 };
  }
  if (ts.isTemplateExpression(expr)) {
    let out = expr.head.text;
    let hasLiteral = expr.head.text.length > 0;
    for (const span of expr.templateSpans) {
      const spanText = span.expression.getText();
      if (constants.has(spanText)) {
        out += constants.get(spanText);
      } else {
        out += `{${spanText}}`;
      }
      if (span.literal.text.length > 0) hasLiteral = true;
      out += span.literal.text;
    }
    return { value: out, confidence: hasLiteral ? "MEDIUM" : "LOW", score: hasLiteral ? 0.6 : 0.35 };
  }
  if (ts.isBinaryExpression(expr) && expr.operatorToken.kind === ts.SyntaxKind.PlusToken) {
    const left = resolveStringExpression(expr.left, constants);
    const right = resolveStringExpression(expr.right, constants);
    if (left.value !== null && right.value !== null) {
      return { value: left.value + right.value, confidence: "MEDIUM", score: 0.6 };
    }
    if (left.value !== null) {
      return { value: `${left.value}{expr}`, confidence: "LOW", score: 0.35 };
    }
    if (right.value !== null) {
      return { value: `{base}${right.value}`, confidence: "LOW", score: 0.35 };
    }
  }
  return { value: null, confidence: "LOW", score: 0.35 };
}

function unwrapReturnType(typeNode, sourceFile) {
  if (!typeNode) return null;
  const raw = typeNode.getText(sourceFile).trim();
  const promiseMatch = /^(?:Promise|Observable)<(.+)>$/.exec(raw);
  const inner = promiseMatch ? promiseMatch[1].trim() : raw;
  if (inner === "void" || inner === "never" || inner === "unknown" || inner === "any") {
    return null;
  }
  return sanitizeText(inner, 120);
}

function extractHostHint(target) {
  const m = /^https?:\/\/([^/]+)/.exec(target);
  if (m) return m[1];
  const brace = /^\{([^}]+)\}/.exec(target);
  return brace ? brace[1] : null;
}

function extractControllerPrefix(decorator, constants) {
  const expr = decorator.expression;
  if (!ts.isCallExpression(expr)) return "";
  if (expr.arguments.length === 0) return "";
  const arg0 = expr.arguments[0];
  const direct = resolveStringExpression(arg0, constants);
  if (direct.value !== null) return direct.value;
  if (ts.isObjectLiteralExpression(arg0)) {
    for (const prop of arg0.properties) {
      if (ts.isPropertyAssignment(prop) && prop.name.getText() === "path") {
        const res = resolveStringExpression(prop.initializer, constants);
        if (res.value !== null) return res.value;
      }
    }
  }
  return "";
}

function extractDecoratorArgString(decorator, constants) {
  const expr = decorator.expression;
  if (!ts.isCallExpression(expr) || expr.arguments.length === 0) return "";
  const res = resolveStringExpression(expr.arguments[0], constants);
  return res.value ?? "";
}

function extractDtoFromMembers(name, members, filePath, line, language, sourceFile) {
  const props = [];
  for (const member of members) {
    if (
      (ts.isPropertySignature(member) || ts.isPropertyDeclaration(member)) &&
      member.name
    ) {
      const propName = member.name.getText(sourceFile).replace(/['"]/g, "");
      const propType = member.type ? member.type.getText(sourceFile) : "unknown";
      const required = !member.questionToken;
      const constraints = [];
      for (const dec of getDecorators(member)) {
        constraints.push(sanitizeText(dec.getText(sourceFile), 80));
      }
      props.push({
        name: sanitizeText(propName, 120),
        type: sanitizeText(propType, 120),
        required,
        constraints,
      });
    }
  }
  return {
    name,
    file_path: filePath,
    line,
    language,
    properties: props,
  };
}

export function extractTypeScriptFiles(files) {
  // Pure in-memory virtual compiler host — zero host filesystem reads or code execution.
  const fileMap = new Map();
  const orderedPaths = [];
  for (const item of files) {
    fileMap.set(item.path, item.content);
    orderedPaths.push(item.path);
  }

  const results = [];
  for (const filePath of orderedPaths) {
    const content = fileMap.get(filePath) ?? "";
    const contentHash = sha256(content);
    const isJs = /\.(jsx?|mjs|cjs)$/i.test(filePath);
    const language = isJs ? "JAVASCRIPT" : "TYPESCRIPT";
    const scriptKind = filePath.endsWith(".tsx")
      ? ts.ScriptKind.TSX
      : filePath.endsWith(".jsx")
        ? ts.ScriptKind.JSX
        : isJs
          ? ts.ScriptKind.JS
          : ts.ScriptKind.TS;

    try {
      const virtualHost = {
        getSourceFile: (name) =>
          name === filePath
            ? ts.createSourceFile(filePath, content, ts.ScriptTarget.ES2022, true, scriptKind)
            : undefined,
        getDefaultLibFileName: () => "lib.d.ts",
        writeFile: () => {},
        getCurrentDirectory: () => "",
        getCanonicalFileName: (f) => f,
        useCaseSensitiveFileNames: () => true,
        getNewLine: () => "\n",
        fileExists: (name) => name === filePath,
        readFile: (name) => (name === filePath ? content : undefined),
      };
      const program = ts.createProgram(
        [filePath],
        { allowJs: true, noLib: true, target: ts.ScriptTarget.ES2022 },
        virtualHost
      );
      const sourceFile = program.getSourceFile(filePath);
      const syntacticDiagnostics = program.getSyntacticDiagnostics(sourceFile);

      const warnings = [];
      for (const diag of syntacticDiagnostics.slice(0, 10)) {
        const line =
          diag.start !== undefined
            ? sourceFile.getLineAndCharacterOfPosition(diag.start).line + 1
            : 1;
        warnings.push({
          file_path: filePath,
          line,
          code: "TS_SYNTAX_ERROR",
          message: sanitizeText(
            ts.flattenDiagnosticMessageText(diag.messageText, " "),
            240
          ),
          severity: "ERROR",
        });
      }

      const constants = new Map();
      const routerPrefixes = new Map();
      const dtos = [];
      const endpoints = [];
      const callSites = [];

      // Collect module-level string constants
      for (const stmt of sourceFile.statements) {
        if (ts.isVariableStatement(stmt)) {
          for (const decl of stmt.declarationList.declarations) {
            if (ts.isIdentifier(decl.name) && decl.initializer) {
              const res = resolveStringExpression(decl.initializer, constants);
              if (res.value !== null && res.confidence === "HIGH") {
                constants.set(decl.name.text, res.value);
              }
            }
          }
        }
      }

      // First pass: register app.use('/prefix', router)
      function collectRouterPrefixes(node) {
        if (ts.isCallExpression(node) && ts.isPropertyAccessExpression(node.expression)) {
          const method = node.expression.name.text;
          if (method === "use" && node.arguments.length >= 2) {
            const prefixRes = resolveStringExpression(node.arguments[0], constants);
            const targetArg = node.arguments[1];
            if (prefixRes.value !== null && ts.isIdentifier(targetArg)) {
              routerPrefixes.set(targetArg.text, prefixRes.value);
            }
          }
        }
        ts.forEachChild(node, collectRouterPrefixes);
      }
      collectRouterPrefixes(sourceFile);

      const functionStack = [];

      function visit(node) {
        // DTOs: interface, type alias object, or class
        if (ts.isInterfaceDeclaration(node)) {
          dtos.push(
            extractDtoFromMembers(
              node.name.text,
              node.members,
              filePath,
              getLine(sourceFile, node),
              language,
              sourceFile
            )
          );
        } else if (ts.isTypeAliasDeclaration(node) && ts.isTypeLiteralNode(node.type)) {
          dtos.push(
            extractDtoFromMembers(
              node.name.text,
              node.type.members,
              filePath,
              getLine(sourceFile, node),
              language,
              sourceFile
            )
          );
        } else if (ts.isClassDeclaration(node) && node.name) {
          const className = node.name.text;
          const classDecorators = getDecorators(node);
          const controllerDec = classDecorators.find((d) => {
            const text = d.expression.getText(sourceFile);
            return text === "Controller" || text.startsWith("Controller(");
          });

          if (controllerDec) {
            const prefix = extractControllerPrefix(controllerDec, constants);
            for (const member of node.members) {
              if (!ts.isMethodDeclaration(member) || !member.name) continue;
              const methodDecs = getDecorators(member);
              for (const dec of methodDecs) {
                const decName = ts.isCallExpression(dec.expression)
                  ? dec.expression.expression.getText(sourceFile)
                  : dec.expression.getText(sourceFile);
                const httpMethod = NEST_METHOD_DECORATORS.get(decName);
                if (!httpMethod) continue;

                const subPath = extractDecoratorArgString(dec, constants);
                const routeTemplate = normalizeRouteParams(composeRoute(prefix, subPath));
                let requestDto = null;
                const params = [];
                for (const p of member.parameters) {
                  const pDecs = getDecorators(p);
                  const pName = p.name.getText(sourceFile);
                  const pType = p.type ? sanitizeText(p.type.getText(sourceFile), 80) : "unknown";
                  const pRequired = !p.questionToken && !p.initializer;
                  const bodyDec = pDecs.find((pd) => pd.getText(sourceFile).startsWith("@Body"));
                  const paramDec = pDecs.find((pd) => pd.getText(sourceFile).startsWith("@Param"));
                  const queryDec = pDecs.find((pd) => pd.getText(sourceFile).startsWith("@Query"));
                  const headerDec = pDecs.find((pd) => pd.getText(sourceFile).startsWith("@Headers"));
                  if (bodyDec) {
                    requestDto = pType !== "unknown" ? pType : null;
                    params.push({ name: pName, location: "BODY", type: pType, required: pRequired });
                  } else if (paramDec) {
                    params.push({ name: pName, location: "PATH", type: pType, required: true });
                  } else if (queryDec) {
                    params.push({ name: pName, location: "QUERY", type: pType, required: pRequired });
                  } else if (headerDec) {
                    params.push({ name: pName, location: "HEADER", type: pType, required: pRequired });
                  }
                }
                const responseDto = unwrapReturnType(member.type, sourceFile);
                endpoints.push({
                  file_path: filePath,
                  line: getLine(sourceFile, member),
                  end_line: getEndLine(sourceFile, member),
                  language,
                  controller_or_router: className,
                  symbol_name: member.name.getText(sourceFile),
                  http_method: httpMethod,
                  route_template: sanitizeText(routeTemplate, 256),
                  request_dto: requestDto,
                  response_dto: responseDto,
                  parameters: params,
                  confidence: "HIGH",
                  confidence_score: 0.85,
                  parser_name: PARSER_NAME,
                  parser_version: PARSER_VERSION,
                  warnings: [],
                });
              }
            }
          } else if (
            syntacticDiagnostics.length === 0 &&
            node.members.some((m) => ts.isPropertyDeclaration(m) && m.type)
          ) {
            dtos.push(
              extractDtoFromMembers(
                className,
                node.members,
                filePath,
                getLine(sourceFile, node),
                language,
                sourceFile
              )
            );
          }
        }

        // Express route registrations & outbound HTTP calls (fetch / axios / HttpService)
        let pushedName = null;
        if ((ts.isFunctionDeclaration(node) || ts.isMethodDeclaration(node)) && node.name) {
          pushedName = node.name.getText(sourceFile);
          functionStack.push(pushedName);
        }

        if (ts.isCallExpression(node)) {
          const currentSymbol = functionStack.join(".") || "<module>";

          // fetch(url, { method })
          if (ts.isIdentifier(node.expression) && node.expression.text === "fetch" && node.arguments.length >= 1) {
            const urlRes = resolveStringExpression(node.arguments[0], constants);
            let method = "GET";
            if (node.arguments.length >= 2 && ts.isObjectLiteralExpression(node.arguments[1])) {
              for (const prop of node.arguments[1].properties) {
                if (ts.isPropertyAssignment(prop) && prop.name.getText(sourceFile) === "method") {
                  const mRes = resolveStringExpression(prop.initializer, constants);
                  if (mRes.value) method = mRes.value.toUpperCase();
                }
              }
            }
            const targetUrl = urlRes.value ?? sanitizeText(node.arguments[0].getText(sourceFile), 160);
            callSites.push({
              file_path: filePath,
              line: getLine(sourceFile, node),
              language,
              symbol_name: currentSymbol,
              client_library: "fetch",
              http_method: method,
              target_url_or_path: sanitizeText(targetUrl, 240),
              resolved_host_hint: extractHostHint(targetUrl),
              confidence: urlRes.confidence,
              confidence_score: urlRes.score,
              parser_name: PARSER_NAME,
              parser_version: PARSER_VERSION,
              warnings: [],
            });
          } else if (ts.isPropertyAccessExpression(node.expression)) {
            const receiverText = node.expression.expression.getText(sourceFile);
            const receiverLeaf = receiverText.split(".").pop()?.toLowerCase() ?? "";
            const methodName = node.expression.name.text.toLowerCase();

            // Express: router.get('/path', handler) / app.post('/path', handler)
            const isExpressRouter =
              receiverLeaf === "app" ||
              receiverLeaf === "router" ||
              receiverLeaf.endsWith("router");
            if (
              isExpressRouter &&
              HTTP_METHODS.has(methodName.toUpperCase()) &&
              node.arguments.length >= 2
            ) {
              const pathRes = resolveStringExpression(node.arguments[0], constants);
              const prefix = routerPrefixes.get(receiverText) ?? "";
              if (pathRes.value !== null) {
                const routeTemplate = normalizeRouteParams(composeRoute(prefix, pathRes.value));
                endpoints.push({
                  file_path: filePath,
                  line: getLine(sourceFile, node),
                  end_line: getEndLine(sourceFile, node),
                  language,
                  controller_or_router: sanitizeText(receiverText, 120),
                  symbol_name: sanitizeText(`${receiverText}.${methodName}`, 120),
                  http_method: methodName.toUpperCase(),
                  route_template: sanitizeText(routeTemplate, 256),
                  request_dto: null,
                  response_dto: null,
                  parameters: [],
                  confidence: pathRes.confidence,
                  confidence_score: pathRes.score,
                  parser_name: PARSER_NAME,
                  parser_version: PARSER_VERSION,
                  warnings: [],
                });
              }
            }

            // Outbound axios / httpService / client calls
            const isOutboundClient =
              receiverLeaf === "axios" ||
              receiverLeaf === "httpservice" ||
              receiverLeaf === "httpclient" ||
              receiverText.includes("httpService") ||
              receiverText.includes("axios");
            if (isOutboundClient && HTTP_METHODS.has(methodName.toUpperCase()) && node.arguments.length >= 1) {
              const urlRes = resolveStringExpression(node.arguments[0], constants);
              const targetUrl = urlRes.value ?? sanitizeText(node.arguments[0].getText(sourceFile), 160);
              callSites.push({
                file_path: filePath,
                line: getLine(sourceFile, node),
                language,
                symbol_name: currentSymbol,
                client_library: receiverText.includes("httpService") ? "nestjs-http-service" : receiverLeaf,
                http_method: methodName.toUpperCase(),
                target_url_or_path: sanitizeText(targetUrl, 240),
                resolved_host_hint: extractHostHint(targetUrl),
                confidence: urlRes.confidence,
                confidence_score: urlRes.score,
                parser_name: PARSER_NAME,
                parser_version: PARSER_VERSION,
                warnings: [],
              });
            }
          }
        }

        ts.forEachChild(node, visit);
        if (pushedName) functionStack.pop();
      }

      visit(sourceFile);

      results.push({
        file_path: filePath,
        language,
        content_sha256: contentHash,
        status: syntacticDiagnostics.length > 0 && endpoints.length === 0 ? "FAILED" : "PARSED",
        parser_name: PARSER_NAME,
        parser_version: PARSER_VERSION,
        endpoints,
        dtos,
        call_sites: callSites,
        warnings,
      });
    } catch (err) {
      results.push({
        file_path: filePath,
        language,
        content_sha256: contentHash,
        status: "FAILED",
        parser_name: PARSER_NAME,
        parser_version: PARSER_VERSION,
        endpoints: [],
        dtos: [],
        call_sites: [],
        warnings: [
          {
            file_path: filePath,
            line: 1,
            code: "TS_EXTRACTION_ERROR",
            message: sanitizeText(err instanceof Error ? err.message : String(err), 240),
            severity: "ERROR",
          },
        ],
      });
    }
  }
  return results;
}

// CLI stdin/stdout mode when invoked directly by polyglot_parser_worker
const invokedDirectly =
  process.argv[1] && path.resolve(process.argv[1]) === path.resolve(new URL(import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, "$1"));

if (invokedDirectly) {
  const input = fs.readFileSync(0, "utf8");
  const payload = JSON.parse(input);
  const files = Array.isArray(payload.files) ? payload.files : [];
  const results = extractTypeScriptFiles(files);
  process.stdout.write(JSON.stringify({ file_results: results }));
}
