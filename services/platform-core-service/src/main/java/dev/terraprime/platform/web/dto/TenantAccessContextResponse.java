package dev.terraprime.platform.web.dto;

import java.util.List;
import java.util.UUID;

public record TenantAccessContextResponse(
        UUID tenantId,
        String tenantSlug,
        String tenantStatus,
        String userId,
        String tenantRole,
        List<UUID> teamIds
) {
}
