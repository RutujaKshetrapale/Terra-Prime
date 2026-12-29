package dev.terraprime.platform.domain;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record TenantRecord(
        UUID id,
        String slug,
        String name,
        TenantStatus status,
        String planTier,
        Map<String, Object> config,
        String createdBy,
        long version,
        Instant createdAt,
        Instant updatedAt
) {
}
