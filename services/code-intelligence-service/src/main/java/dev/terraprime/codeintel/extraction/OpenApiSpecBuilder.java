package dev.terraprime.codeintel.extraction;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import dev.terraprime.codeintel.extraction.model.DtoProperty;
import dev.terraprime.codeintel.extraction.model.EndpointParameter;
import dev.terraprime.codeintel.extraction.model.ExtractedDtoSchema;
import dev.terraprime.codeintel.extraction.model.ExtractedEndpoint;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Deterministically synthesizes an OpenAPI 3.1.0 specification from extracted endpoints
 * and DTO schemas while attaching source-code provenance extensions.
 */
@Component
public class OpenApiSpecBuilder {

    private static final Set<String> SUPPORTED_OPENAPI_METHODS = Set.of(
            "get", "put", "post", "delete", "options", "head", "patch", "trace");

    private final ObjectMapper canonicalJsonMapper;

    public OpenApiSpecBuilder(ObjectMapper objectMapper) {
        this.canonicalJsonMapper = objectMapper.copy()
                .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
    }

    public String buildCanonicalSpecJson(
            String serviceTitle,
            String versionLabel,
            List<ExtractedEndpoint> endpoints,
            List<ExtractedDtoSchema> dtos) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("openapi", "3.1.0");
        doc.put("info", Map.of(
                "title", serviceTitle,
                "version", versionLabel
        ));

        Map<String, Map<String, Object>> paths = new TreeMap<>();
        List<ExtractedEndpoint> sortedEndpoints = endpoints.stream()
                .sorted(Comparator.comparing(ExtractedEndpoint::routeTemplate)
                        .thenComparing(ExtractedEndpoint::httpMethod)
                        .thenComparing(ExtractedEndpoint::filePath)
                        .thenComparingInt(ExtractedEndpoint::line))
                .toList();

        Map<String, ExtractedDtoSchema> dtoIndex = new LinkedHashMap<>();
        for (ExtractedDtoSchema dto : dtos) {
            dtoIndex.putIfAbsent(dto.name(), dto);
        }

        for (ExtractedEndpoint ep : sortedEndpoints) {
            String methodKey = ep.httpMethod().toLowerCase(Locale.ROOT);
            if ("all".equals(methodKey)) {
                methodKey = "post";
            }
            if (!SUPPORTED_OPENAPI_METHODS.contains(methodKey)) {
                continue;
            }
            Map<String, Object> pathItem = paths.computeIfAbsent(ep.routeTemplate(), k -> new LinkedHashMap<>());
            Map<String, Object> operation = new LinkedHashMap<>();
            operation.put("operationId", sanitizeOperationId(ep.controllerOrRouter(), ep.symbolName(), ep.httpMethod()));
            operation.put("summary", ep.controllerOrRouter() + "." + ep.symbolName());

            List<Map<String, Object>> opParams = new ArrayList<>();
            for (EndpointParameter param : ep.parameters()) {
                if ("BODY".equals(param.location())) {
                    continue;
                }
                opParams.add(Map.of(
                        "name", param.name(),
                        "in", param.location().toLowerCase(Locale.ROOT),
                        "required", "PATH".equals(param.location()) || param.required(),
                        "schema", mapTypeToJsonSchema(param.type(), dtoIndex)
                ));
            }
            if (!opParams.isEmpty()) {
                operation.put("parameters", opParams);
            }

            if (ep.requestDto() != null && !ep.requestDto().isBlank()) {
                operation.put("requestBody", Map.of(
                        "required", true,
                        "content", Map.of(
                                "application/json", Map.of(
                                        "schema", mapTypeToJsonSchema(ep.requestDto(), dtoIndex)
                                )
                        )
                ));
            }

            Map<String, Object> response200 = new LinkedHashMap<>();
            response200.put("description", "Extracted response");
            if (ep.responseDto() != null && !ep.responseDto().isBlank()) {
                response200.put("content", Map.of(
                        "application/json", Map.of(
                                "schema", mapTypeToJsonSchema(ep.responseDto(), dtoIndex)
                        )
                ));
            }
            operation.put("responses", Map.of("200", response200));
            operation.put("x-terraprime-source", Map.of(
                    "filePath", ep.filePath(),
                    "line", ep.line(),
                    "language", ep.language().name(),
                    "confidence", ep.confidence().name(),
                    "parser", ep.parserName()
            ));

            pathItem.putIfAbsent(methodKey, operation);
        }

        doc.put("paths", paths);

        if (!dtoIndex.isEmpty()) {
            Map<String, Object> schemas = new TreeMap<>();
            for (ExtractedDtoSchema dto : dtoIndex.values()) {
                Map<String, Object> props = new LinkedHashMap<>();
                List<String> requiredFields = new ArrayList<>();
                for (DtoProperty prop : dto.properties()) {
                    props.put(prop.name(), mapTypeToJsonSchema(prop.type(), dtoIndex));
                    if (prop.required()) {
                        requiredFields.add(prop.name());
                    }
                }
                Map<String, Object> schemaObj = new LinkedHashMap<>();
                schemaObj.put("type", "object");
                schemaObj.put("properties", props);
                if (!requiredFields.isEmpty()) {
                    schemaObj.put("required", requiredFields);
                }
                schemaObj.put("x-terraprime-source", Map.of(
                        "filePath", dto.filePath(),
                        "line", dto.line(),
                        "language", dto.language().name()
                ));
                schemas.put(dto.name(), schemaObj);
            }
            doc.put("components", Map.of("schemas", schemas));
        }

        try {
            return canonicalJsonMapper.writeValueAsString(doc);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize synthesized OpenAPI 3.1 document", ex);
        }
    }

    private static Map<String, Object> mapTypeToJsonSchema(
            String rawType,
            Map<String, ExtractedDtoSchema> dtoIndex) {
        if (rawType == null || rawType.isBlank()) {
            return Map.of("type", "string");
        }
        String clean = rawType.trim();
        if (dtoIndex.containsKey(clean)) {
            return Map.of("$ref", "#/components/schemas/" + clean);
        }
        int dotIdx = clean.lastIndexOf('.');
        if (dotIdx > 0) {
            String simpleName = clean.substring(dotIdx + 1);
            if (dtoIndex.containsKey(simpleName)) {
                return Map.of("$ref", "#/components/schemas/" + simpleName);
            }
        }
        String lower = clean.toLowerCase(Locale.ROOT);
        if (lower.startsWith("list<") || lower.startsWith("set<") || lower.endsWith("[]") || lower.startsWith("array<")) {
            String inner = clean.endsWith("[]")
                    ? clean.substring(0, clean.length() - 2)
                    : clean.substring(clean.indexOf('<') + 1, clean.lastIndexOf('>'));
            return Map.of("type", "array", "items", mapTypeToJsonSchema(inner, dtoIndex));
        }
        if (lower.equals("int") || lower.equals("integer") || lower.equals("long") || lower.equals("bigint")) {
            return Map.of("type", "integer");
        }
        if (lower.equals("double") || lower.equals("float") || lower.equals("decimal")
                || lower.equals("bigdecimal") || lower.equals("number")) {
            return Map.of("type", "number");
        }
        if (lower.equals("bool") || lower.equals("boolean")) {
            return Map.of("type", "boolean");
        }
        if (lower.equals("uuid")) {
            return Map.of("type", "string", "format", "uuid");
        }
        if (lower.equals("instant") || lower.equals("datetime") || lower.equals("offsetdatetime")) {
            return Map.of("type", "string", "format", "date-time");
        }
        return Map.of("type", "string");
    }

    private static String sanitizeOperationId(String controller, String symbol, String method) {
        String raw = (controller + "_" + symbol + "_" + method).replaceAll("[^a-zA-Z0-9_]", "_");
        return raw.length() > 120 ? raw.substring(0, 120) : raw;
    }
}
