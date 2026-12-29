package dev.terraprime.registry.openapi;

import java.util.List;

public record ExtractedEndpoint(
        String path,
        String httpMethod,
        String operationId,
        String summary,
        String description,
        List<String> tags,
        boolean deprecated
) {
}
