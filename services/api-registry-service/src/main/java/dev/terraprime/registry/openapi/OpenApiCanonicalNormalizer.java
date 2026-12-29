package dev.terraprime.registry.openapi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Deterministically normalizes OpenAPI 3.0.x and 3.1.x JSON trees into TERRA PRIME's
 * canonical OpenAPI 3.1.0 Intermediate Representation (ADR-007).
 */
@Component
public class OpenApiCanonicalNormalizer {

    public static final String CANONICAL_OPENAPI_VERSION = "3.1.0";
    public static final String OAS_31_SCHEMA_DIALECT = "https://spec.openapis.org/oas/3.1/dialect/base";

    private static final Set<String> SCHEMA_MAP_CONTAINERS = Set.of(
            "properties", "patternProperties", "$defs", "definitions", "dependentSchemas");
    private static final Set<String> SCHEMA_ARRAY_CONTAINERS = Set.of(
            "allOf", "anyOf", "oneOf", "prefixItems");
    private static final Set<String> SCHEMA_SINGLE_KEYS = Set.of(
            "not", "if", "then", "else", "contains", "propertyNames", "unevaluatedProperties", "contentSchema");

    private final ObjectMapper objectMapper;

    public OpenApiCanonicalNormalizer(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public NormalizationOutput normalize(ObjectNode sourceRoot, String sourceOpenApiVersion) {
        ObjectNode root = sourceRoot.deepCopy();
        List<String> warnings = new ArrayList<>();

        root.put("openapi", CANONICAL_OPENAPI_VERSION);
        if (!root.has("jsonSchemaDialect")) {
            root.put("jsonSchemaDialect", OAS_31_SCHEMA_DIALECT);
        }

        if (root.has("components") && root.get("components").isObject()) {
            ObjectNode components = (ObjectNode) root.get("components");
            normalizeMapOfSchemas(components.get("schemas"), warnings);
            normalizeNamedMapObjects(components.get("parameters"), warnings);
            normalizeNamedMapObjects(components.get("headers"), warnings);
            normalizeNamedMapObjects(components.get("requestBodies"), warnings);
            normalizeNamedMapObjects(components.get("responses"), warnings);
        }

        if (root.has("paths") && root.get("paths").isObject()) {
            normalizePathItems((ObjectNode) root.get("paths"), warnings);
        } else if (!root.has("webhooks")) {
            root.set("paths", objectMapper.createObjectNode());
        }

        if (root.has("webhooks") && root.get("webhooks").isObject()) {
            normalizePathItems((ObjectNode) root.get("webhooks"), warnings);
        }

        JsonNode canonicalTree = sortObjectKeysDeterministically(root);
        return new NormalizationOutput((ObjectNode) canonicalTree, sourceOpenApiVersion, warnings);
    }

    private void normalizePathItems(ObjectNode pathItems, List<String> warnings) {
        Iterator<Map.Entry<String, JsonNode>> paths = pathItems.fields();
        while (paths.hasNext()) {
            JsonNode pathItemNode = paths.next().getValue();
            if (!pathItemNode.isObject()) {
                continue;
            }
            ObjectNode pathItem = (ObjectNode) pathItemNode;
            normalizeParameterList(pathItem.get("parameters"), warnings);

            for (String method : List.of("get", "put", "post", "delete", "options", "head", "patch", "trace")) {
                JsonNode opNode = pathItem.get(method);
                if (opNode != null && opNode.isObject()) {
                    ObjectNode op = (ObjectNode) opNode;
                    normalizeParameterList(op.get("parameters"), warnings);
                    normalizeMediaContainer(op.get("requestBody"), warnings);
                    normalizeNamedMapObjects(op.get("responses"), warnings);
                    if (op.has("callbacks") && op.get("callbacks").isObject()) {
                        Iterator<JsonNode> cbGroups = op.get("callbacks").elements();
                        while (cbGroups.hasNext()) {
                            JsonNode cbGroup = cbGroups.next();
                            if (cbGroup.isObject()) {
                                normalizePathItems((ObjectNode) cbGroup, warnings);
                            }
                        }
                    }
                }
            }
        }
    }

    private void normalizeMapOfSchemas(JsonNode schemasNode, List<String> warnings) {
        if (schemasNode == null || !schemasNode.isObject()) {
            return;
        }
        Iterator<Map.Entry<String, JsonNode>> fields = schemasNode.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            if (entry.getValue().isObject()) {
                normalizeSchemaObject((ObjectNode) entry.getValue(), warnings);
            }
        }
    }

    private void normalizeNamedMapObjects(JsonNode container, List<String> warnings) {
        if (container == null || !container.isObject()) {
            return;
        }
        Iterator<JsonNode> values = container.elements();
        while (values.hasNext()) {
            JsonNode item = values.next();
            if (!item.isObject()) {
                continue;
            }
            ObjectNode obj = (ObjectNode) item;
            if (obj.has("schema") && obj.get("schema").isObject()) {
                normalizeSchemaObject((ObjectNode) obj.get("schema"), warnings);
            }
            normalizeMediaContainer(obj, warnings);
            normalizeNamedMapObjects(obj.get("headers"), warnings);
        }
    }

    private void normalizeParameterList(JsonNode paramsNode, List<String> warnings) {
        if (paramsNode == null || !paramsNode.isArray()) {
            return;
        }
        for (JsonNode item : paramsNode) {
            if (item.isObject()) {
                ObjectNode param = (ObjectNode) item;
                if (param.has("schema") && param.get("schema").isObject()) {
                    normalizeSchemaObject((ObjectNode) param.get("schema"), warnings);
                }
                normalizeMediaContainer(param, warnings);
            }
        }
    }

    private void normalizeMediaContainer(JsonNode container, List<String> warnings) {
        if (container == null || !container.isObject()) {
            return;
        }
        JsonNode content = container.get("content");
        if (content != null && content.isObject()) {
            Iterator<JsonNode> mediaTypes = content.elements();
            while (mediaTypes.hasNext()) {
                JsonNode media = mediaTypes.next();
                if (media.isObject() && media.has("schema") && media.get("schema").isObject()) {
                    normalizeSchemaObject((ObjectNode) media.get("schema"), warnings);
                }
            }
        }
    }

    private void normalizeSchemaObject(ObjectNode schema, List<String> warnings) {
        // Recurse into child schemas before rewriting nullable/exclusive bounds on the node itself
        for (String containerKey : SCHEMA_MAP_CONTAINERS) {
            normalizeMapOfSchemas(schema.get(containerKey), warnings);
        }
        for (String arrayKey : SCHEMA_ARRAY_CONTAINERS) {
            JsonNode arr = schema.get(arrayKey);
            if (arr != null && arr.isArray()) {
                for (JsonNode element : arr) {
                    if (element.isObject()) {
                        normalizeSchemaObject((ObjectNode) element, warnings);
                    }
                }
            }
        }
        for (String singleKey : SCHEMA_SINGLE_KEYS) {
            if (schema.has(singleKey) && schema.get(singleKey).isObject()) {
                normalizeSchemaObject((ObjectNode) schema.get(singleKey), warnings);
            }
        }
        if (schema.has("items") && schema.get("items").isObject()) {
            normalizeSchemaObject((ObjectNode) schema.get("items"), warnings);
        }
        if (schema.has("additionalProperties") && schema.get("additionalProperties").isObject()) {
            normalizeSchemaObject((ObjectNode) schema.get("additionalProperties"), warnings);
        }

        convertExclusiveBounds(schema);
        convertNullableSemantics(schema);
        checkFormatNotices(schema, warnings);
    }

    private void convertExclusiveBounds(ObjectNode schema) {
        if (schema.has("exclusiveMinimum") && schema.get("exclusiveMinimum").isBoolean()) {
            boolean exclusive = schema.get("exclusiveMinimum").asBoolean();
            schema.remove("exclusiveMinimum");
            if (exclusive && schema.has("minimum") && schema.get("minimum").isNumber()) {
                schema.set("exclusiveMinimum", schema.remove("minimum"));
            }
        }
        if (schema.has("exclusiveMaximum") && schema.get("exclusiveMaximum").isBoolean()) {
            boolean exclusive = schema.get("exclusiveMaximum").asBoolean();
            schema.remove("exclusiveMaximum");
            if (exclusive && schema.has("maximum") && schema.get("maximum").isNumber()) {
                schema.set("exclusiveMaximum", schema.remove("maximum"));
            }
        }
    }

    private void convertNullableSemantics(ObjectNode schema) {
        JsonNode nullableNode = schema.remove("nullable");
        if (nullableNode == null || !nullableNode.asBoolean(false)) {
            return;
        }
        if (schema.has("type")) {
            JsonNode typeNode = schema.get("type");
            if (typeNode.isTextual()) {
                String existing = typeNode.asText();
                if (!"null".equals(existing)) {
                    ArrayNode types = objectMapper.createArrayNode();
                    types.add(existing);
                    types.add("null");
                    schema.set("type", types);
                }
            } else if (typeNode.isArray()) {
                ArrayNode existingArr = (ArrayNode) typeNode;
                boolean hasNull = false;
                for (JsonNode entry : existingArr) {
                    if ("null".equals(entry.asText())) {
                        hasNull = true;
                        break;
                    }
                }
                if (!hasNull) {
                    existingArr.add("null");
                }
            }
            return;
        }

        // $ref or combinator nullable: true -> wrap target in JSON Schema 2020-12 anyOf with {"type": "null"}
        if (schema.has("$ref")) {
            String refTarget = schema.remove("$ref").asText();
            ArrayNode anyOf = objectMapper.createArrayNode();
            anyOf.add(objectMapper.createObjectNode().put("$ref", refTarget));
            anyOf.add(objectMapper.createObjectNode().put("type", "null"));
            schema.set("anyOf", anyOf);
        } else if (schema.has("anyOf") && schema.get("anyOf").isArray()) {
            ((ArrayNode) schema.get("anyOf")).add(objectMapper.createObjectNode().put("type", "null"));
        } else if (schema.has("oneOf") && schema.get("oneOf").isArray()) {
            ((ArrayNode) schema.get("oneOf")).add(objectMapper.createObjectNode().put("type", "null"));
        }
    }

    private void checkFormatNotices(ObjectNode schema, List<String> warnings) {
        if (schema.has("format") && "binary".equals(schema.get("format").asText())
                && !schema.has("contentMediaType")) {
            String notice = "Normalized schema contains OAS 3.0 format='binary' without contentMediaType; preserved in IR.";
            if (!warnings.contains(notice)) {
                warnings.add(notice);
            }
        }
    }

    public JsonNode sortObjectKeysDeterministically(JsonNode node) {
        if (node == null || node.isValueNode()) {
            return node;
        }
        if (node.isArray()) {
            ArrayNode sortedArray = objectMapper.createArrayNode();
            for (JsonNode item : node) {
                sortedArray.add(sortObjectKeysDeterministically(item));
            }
            return sortedArray;
        }
        if (node.isObject()) {
            TreeMap<String, JsonNode> sorted = new TreeMap<>();
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                sorted.put(entry.getKey(), sortObjectKeysDeterministically(entry.getValue()));
            }
            ObjectNode result = objectMapper.createObjectNode();
            sorted.forEach(result::set);
            return result;
        }
        return node;
    }

    public record NormalizationOutput(
            ObjectNode canonicalTree,
            String sourceOpenApiVersion,
            List<String> warnings
    ) {
    }
}
