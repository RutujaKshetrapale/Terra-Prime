package dev.terraprime.registry.domain;

import java.time.Instant;
import java.util.UUID;

public record ApiRecord(
        UUID id,
        UUID tenantId,
        UUID serviceId,
        String serviceName,
        String serviceSlug,
        String name,
        String slug,
        String description,
        ApiType apiType,
        ApiLifecycleStatus lifecycleStatus,
        UUID ownerTeamId,
        String ownerUserId,
        String ownerContact,
        UUID latestVersionId,
        String latestVersionLabel,
        long version,
        String createdBy,
        Instant createdAt,
        Instant updatedAt
) {
}
