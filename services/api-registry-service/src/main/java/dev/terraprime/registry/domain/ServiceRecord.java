package dev.terraprime.registry.domain;

import java.time.Instant;
import java.util.UUID;

public record ServiceRecord(
        UUID id,
        UUID tenantId,
        String name,
        String slug,
        String description,
        UUID ownerTeamId,
        String ownerUserId,
        String ownerContact,
        CriticalityTier criticalityTier,
        ServiceLifecycleStatus lifecycleStatus,
        long version,
        String createdBy,
        Instant createdAt,
        Instant updatedAt
) {
}
