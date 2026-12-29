package dev.terraprime.platform.domain;

import java.time.Instant;
import java.util.UUID;

public record TenantMemberRecord(
        UUID id,
        UUID tenantId,
        String userId,
        String email,
        String displayName,
        PlatformRole role,
        String status,
        Instant createdAt,
        Instant updatedAt
) {
}
