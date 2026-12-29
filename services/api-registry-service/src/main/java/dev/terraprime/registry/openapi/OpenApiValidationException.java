package dev.terraprime.registry.openapi;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Thrown when an uploaded OpenAPI specification fails structural, version,
 * external-$ref, or canonical OpenAPI 3.1 validation.
 */
public class OpenApiValidationException extends RuntimeException {

    private final Map<String, String> errors;

    public OpenApiValidationException(String message, Map<String, String> errors) {
        super(message);
        this.errors = errors == null
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(errors));
    }

    public Map<String, String> getErrors() {
        return errors;
    }
}
