package dev.terraprime.registry.security;

import java.util.List;
import java.util.UUID;

public record TenantAccessContext(
        UUID tenantId,
        String tenantSlug,
        String tenantStatus,
        String userId,
        String tenantRole,
        List<UUID> teamIds
) {
}
