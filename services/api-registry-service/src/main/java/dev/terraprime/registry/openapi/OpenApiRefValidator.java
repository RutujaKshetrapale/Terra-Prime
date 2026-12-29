package dev.terraprime.registry.openapi;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Validates JSON Reference ($ref) nodes without making network or filesystem requests.
 * Rejects any external, remote, or broken internal JSON Pointer reference.
 */
@Component
public class OpenApiRefValidator {

    public void validate(JsonNode root, Map<String, String> errors) {
        inspectNode(root, root, "#", errors);
    }

    private void inspectNode(JsonNode root, JsonNode current, String pointer, Map<String, String> errors) {
        if (current == null || current.isNull()) {
            return;
        }
        if (current.isObject()) {
            JsonNode refNode = current.get("$ref");
            if (refNode != null) {
                if (!refNode.isTextual() || refNode.asText().isBlank()) {
                    errors.put(pointer + "/$ref", "$ref must be a non-blank string.");
                } else {
                    String ref = refNode.asText().trim();
                    validateSingleRef(root, pointer + "/$ref", ref, errors);
                }
            }
            Iterator<Map.Entry<String, JsonNode>> fields = current.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                String childPointer = pointer + "/" + escapeJsonPointer(entry.getKey());
                inspectNode(root, entry.getValue(), childPointer, errors);
            }
        } else if (current.isArray()) {
            for (int i = 0; i < current.size(); i++) {
                inspectNode(root, current.get(i), pointer + "/" + i, errors);
            }
        }
    }

    private void validateSingleRef(JsonNode root, String location, String ref, Map<String, String> errors) {
        if (!ref.startsWith("#/")) {
            errors.put(location,
                    "External or non-local $ref is prohibited (zero-egress policy): " + ref);
            return;
        }
        if (resolveJsonPointer(root, ref) == null) {
            errors.put(location, "Unresolved internal $ref target: " + ref);
        }
    }

    private JsonNode resolveJsonPointer(JsonNode root, String ref) {
        String rawPath = ref.substring(2);
        if (rawPath.isEmpty()) {
            return root;
        }
        String[] segments = rawPath.split("/", -1);
        JsonNode current = root;
        for (String rawSegment : segments) {
            String decoded = decodeSegment(rawSegment);
            if (current == null) {
                return null;
            }
            if (current.isObject()) {
                current = current.get(decoded);
            } else if (current.isArray()) {
                try {
                    int idx = Integer.parseInt(decoded);
                    current = (idx >= 0 && idx < current.size()) ? current.get(idx) : null;
                } catch (NumberFormatException ex) {
                    return null;
                }
            } else {
                return null;
            }
        }
        return current;
    }

    private String decodeSegment(String segment) {
        String urlDecoded = URLDecoder.decode(segment, StandardCharsets.UTF_8);
        return urlDecoded.replace("~1", "/").replace("~0", "~");
    }

    private String escapeJsonPointer(String token) {
        return token.replace("~", "~0").replace("/", "~1");
    }
}
