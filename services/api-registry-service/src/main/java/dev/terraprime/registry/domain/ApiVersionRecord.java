package dev.terraprime.registry.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ApiVersionRecord(
        UUID id,
        UUID tenantId,
        UUID apiId,
        String versionLabel,
        String sourceOpenApiVersion,
        String canonicalOpenApiVersion,
        SpecFormat sourceFormat,
        String contentHash,
        ValidationStatus validationStatus,
        List<String> validationWarnings,
        int endpointCount,
        boolean latest,
        String createdBy,
        Instant createdAt
) {
}
