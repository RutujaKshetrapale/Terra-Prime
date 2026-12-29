package dev.terraprime.registry.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ApiEndpointRecord(
        UUID id,
        UUID tenantId,
        UUID apiId,
        UUID apiVersionId,
        String path,
        String httpMethod,
        String operationId,
        String summary,
        String description,
        List<String> tags,
        boolean deprecated,
        Instant createdAt
) {
}
