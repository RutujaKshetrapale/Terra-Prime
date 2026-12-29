package dev.terraprime.platform.domain;

import java.time.Instant;
import java.util.UUID;

public record TeamRecord(
        UUID id,
        UUID tenantId,
        String slug,
        String name,
        String description,
        String ownerUserId,
        Instant createdAt,
        Instant updatedAt
) {
}
