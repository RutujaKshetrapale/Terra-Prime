package dev.terraprime.registry.openapi;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import dev.terraprime.registry.domain.SpecFormat;
import dev.terraprime.registry.domain.ValidationStatus;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.parser.OpenAPIV3Parser;
import io.swagger.v3.parser.core.models.ParseOptions;
import io.swagger.v3.parser.core.models.SwaggerParseResult;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.yaml.snakeyaml.LoaderOptions;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Safely ingests, validates, canonicalizes (OpenAPI 3.0.x / 3.1.x -> Canonical 3.1.0 IR),
 * hashes (SHA-256), and extracts endpoints from uploaded OpenAPI specifications.
 */
@Component
public class OpenApiIngestionPipeline {

    private static final Pattern SUPPORTED_VERSION_PATTERN = Pattern.compile("^3\\.(0|1)\\.\\d+(?:[-+].+)?$");
    private static final List<String> SUPPORTED_METHODS = List.of(
            "GET", "PUT", "POST", "DELETE", "OPTIONS", "HEAD", "PATCH", "TRACE");

    private final ObjectMapper jsonMapper;
    private final ObjectMapper yamlMapper;
    private final OpenApiRefValidator refValidator;
    private final OpenApiCanonicalNormalizer normalizer;
    private final long maxSpecBytes;

    public OpenApiIngestionPipeline(
            ObjectMapper objectMapper,
            OpenApiRefValidator refValidator,
            OpenApiCanonicalNormalizer normalizer,
            @Value("${app.registry.max-spec-bytes:2097152}") long maxSpecBytes) {
        this.jsonMapper = objectMapper.copy()
                .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);

        LoaderOptions yamlLoaderOptions = new LoaderOptions();
        yamlLoaderOptions.setCodePointLimit((int) Math.min(Integer.MAX_VALUE, Math.max(maxSpecBytes, 1024L * 1024L)));
        yamlLoaderOptions.setMaxAliasesForCollections(50);
        yamlLoaderOptions.setAllowDuplicateKeys(false);
        this.yamlMapper = YAMLMapper.builder(YAMLFactory.builder().loaderOptions(yamlLoaderOptions).build()).build();

        this.refValidator = refValidator;
        this.normalizer = normalizer;
        this.maxSpecBytes = maxSpecBytes;
    }

    public OpenApiIngestionResult ingest(String rawSpec) {
        if (rawSpec == null || rawSpec.isBlank()) {
            throw new OpenApiValidationException("Specification content is empty.",
                    Map.of("specification", "OpenAPI YAML or JSON content must not be empty."));
        }
        byte[] rawBytes = rawSpec.getBytes(StandardCharsets.UTF_8);
        if (rawBytes.length > maxSpecBytes) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE,
                    "Specification exceeds maximum allowed size of " + maxSpecBytes + " bytes.");
        }

        SpecFormat format = detectFormat(rawSpec);
        ObjectNode sourceTree = parseToObjectTree(rawSpec, format);

        Map<String, String> errors = new LinkedHashMap<>();
        String sourceVersion = validateHeaderAndVersion(sourceTree, errors);
        refValidator.validate(sourceTree, errors);
        if (!errors.isEmpty()) {
            throw new OpenApiValidationException("OpenAPI specification failed pre-normalization validation.", errors);
        }

        // Convert tree to JSON for OpenAPIV3Parser with resolve=false (zero remote network egress)
        String sourceAsJson = writeCompactJson(sourceTree);
        SwaggerParseResult sourceParse = parseWithSwagger(sourceAsJson);
        List<String> warnings = new ArrayList<>();
        collectSwaggerMessages(sourceParse, errors, warnings, "source");
        if (!errors.isEmpty() || sourceParse.getOpenAPI() == null) {
            throw new OpenApiValidationException("OpenAPI specification failed structural validation.", errors);
        }

        OpenApiCanonicalNormalizer.NormalizationOutput normalized = normalizer.normalize(sourceTree, sourceVersion);
        warnings.addAll(normalized.warnings());

        String canonicalJson = writeCompactJson(normalized.canonicalTree());
        SwaggerParseResult canonicalParse = parseWithSwagger(canonicalJson);
        collectSwaggerMessages(canonicalParse, errors, warnings, "canonical");
        if (!errors.isEmpty() || canonicalParse.getOpenAPI() == null) {
            throw new OpenApiValidationException("Normalized OpenAPI 3.1 IR failed validation.", errors);
        }

        validateSemanticDocumentCore(canonicalParse.getOpenAPI(), errors);
        if (!errors.isEmpty()) {
            throw new OpenApiValidationException("OpenAPI 3.1 specification is missing required metadata.", errors);
        }

        String contentHash = sha256Hex(canonicalJson.getBytes(StandardCharsets.UTF_8));
        List<ExtractedEndpoint> endpoints = extractEndpoints(canonicalParse.getOpenAPI());
        ValidationStatus validationStatus = warnings.isEmpty()
                ? ValidationStatus.VALID
                : ValidationStatus.VALID_WITH_WARNINGS;

        return new OpenApiIngestionResult(
                format,
                sourceVersion,
                OpenApiCanonicalNormalizer.CANONICAL_OPENAPI_VERSION,
                rawSpec,
                canonicalJson,
                contentHash,
                validationStatus,
                List.copyOf(warnings),
                endpoints
        );
    }

    private SpecFormat detectFormat(String rawSpec) {
        String trimmed = rawSpec.stripLeading();
        return trimmed.startsWith("{") ? SpecFormat.JSON : SpecFormat.YAML;
    }

    private ObjectNode parseToObjectTree(String rawSpec, SpecFormat format) {
        try {
            JsonNode tree = (format == SpecFormat.JSON)
                    ? jsonMapper.readTree(rawSpec)
                    : yamlMapper.readTree(rawSpec);
            if (tree == null || !tree.isObject()) {
                throw new OpenApiValidationException("Specification root must be an object.",
                        Map.of("specification", "Root document must be a JSON or YAML mapping object."));
            }
            return (ObjectNode) tree;
        } catch (JsonProcessingException ex) {
            throw new OpenApiValidationException("Malformed " + format + " OpenAPI document.",
                    Map.of("syntax", format + " parse error: " + ex.getOriginalMessage()));
        }
    }

    private String validateHeaderAndVersion(ObjectNode root, Map<String, String> errors) {
        if (root.has("swagger")) {
            errors.put("swagger",
                    "Legacy Swagger " + root.get("swagger").asText()
                            + " is not supported. Supply OpenAPI 3.0.x or 3.1.x.");
            return "";
        }
        JsonNode versionNode = root.get("openapi");
        if (versionNode == null || !versionNode.isTextual() || versionNode.asText().isBlank()) {
            errors.put("openapi", "Missing required 'openapi' version string (expected 3.0.x or 3.1.x).");
            return "";
        }
        String version = versionNode.asText().trim();
        if (!SUPPORTED_VERSION_PATTERN.matcher(version).matches()) {
            errors.put("openapi",
                    "Unsupported OpenAPI version '" + version + "'. Supported versions are 3.0.x and 3.1.x.");
        }
        return version;
    }

    private SwaggerParseResult parseWithSwagger(String jsonContent) {
        ParseOptions options = new ParseOptions();
        options.setResolve(false);
        options.setResolveFully(false);
        options.setResolveCombinators(false);
        options.setValidateInternalRefs(true);
        options.setOaiAuthor(true);
        return new OpenAPIV3Parser().readContents(jsonContent, null, options);
    }

    private void collectSwaggerMessages(
            SwaggerParseResult result,
            Map<String, String> errors,
            List<String> warnings,
            String phase) {
        if (result == null) {
            errors.put(phase, "OpenAPI parser returned no result.");
            return;
        }
        if (result.getMessages() != null) {
            int idx = 0;
            for (String msg : result.getMessages()) {
                if (msg == null || msg.isBlank()) {
                    continue;
                }
                String lower = msg.toLowerCase(Locale.ROOT);
                // Ignore spurious parser resolver warnings for local disabled resolution unless schema is invalid
                if (lower.contains("unable to read location") || lower.contains("attribute") || lower.contains("missing")) {
                    if (lower.contains("missing") || lower.contains("malformed") || lower.contains("invalid")
                            || lower.contains("unresolved") || lower.contains("is not of type")) {
                        errors.put(phase + ".validation[" + idx++ + "]", msg);
                    } else if (!warnings.contains(msg)) {
                        warnings.add(msg);
                    }
                } else if (!warnings.contains(msg)) {
                    warnings.add(msg);
                }
            }
        }
    }

    private void validateSemanticDocumentCore(OpenAPI openApi, Map<String, String> errors) {
        if (openApi.getInfo() == null) {
            errors.put("info", "Missing required 'info' object.");
        } else {
            if (openApi.getInfo().getTitle() == null || openApi.getInfo().getTitle().isBlank()) {
                errors.put("info.title", "Missing required 'info.title'.");
            }
            if (openApi.getInfo().getVersion() == null || openApi.getInfo().getVersion().isBlank()) {
                errors.put("info.version", "Missing required 'info.version'.");
            }
        }
        boolean hasPaths = openApi.getPaths() != null && !openApi.getPaths().isEmpty();
        boolean hasWebhooks = openApi.getWebhooks() != null && !openApi.getWebhooks().isEmpty();
        if (!hasPaths && !hasWebhooks) {
            errors.put("paths", "Specification must define at least one path or webhook.");
        }
    }

    private List<ExtractedEndpoint> extractEndpoints(OpenAPI openApi) {
        if (openApi.getPaths() == null || openApi.getPaths().isEmpty()) {
            return List.of();
        }
        List<ExtractedEndpoint> extracted = new ArrayList<>();
        TreeMap<String, PathItem> sortedPaths = new TreeMap<>(openApi.getPaths());
        for (Map.Entry<String, PathItem> entry : sortedPaths.entrySet()) {
            String path = entry.getKey();
            PathItem pathItem = entry.getValue();
            if (pathItem == null) {
                continue;
            }
            Map<PathItem.HttpMethod, Operation> opMap = pathItem.readOperationsMap();
            for (String methodName : SUPPORTED_METHODS) {
                PathItem.HttpMethod httpMethod = PathItem.HttpMethod.valueOf(methodName);
                Operation operation = opMap.get(httpMethod);
                if (operation == null) {
                    continue;
                }
                List<String> tags = operation.getTags() != null ? List.copyOf(operation.getTags()) : List.of();
                extracted.add(new ExtractedEndpoint(
                        path,
                        methodName,
                        operation.getOperationId(),
                        operation.getSummary(),
                        operation.getDescription(),
                        tags,
                        Boolean.TRUE.equals(operation.getDeprecated())
                ));
            }
        }
        return List.copyOf(extracted);
    }

    private String writeCompactJson(JsonNode node) {
        try {
            return jsonMapper.writeValueAsString(node);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize OpenAPI AST", ex);
        }
    }

    private String sha256Hex(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
