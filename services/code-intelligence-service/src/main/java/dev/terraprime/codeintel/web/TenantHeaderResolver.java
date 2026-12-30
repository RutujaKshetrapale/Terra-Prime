package dev.terraprime.codeintel.web;

import java.util.UUID;

final class TenantHeaderResolver {

    private TenantHeaderResolver() {
    }

    static UUID resolve(UUID headerTenantId, UUID queryTenantId) {
        UUID resolved = queryTenantId != null ? queryTenantId : headerTenantId;
        if (resolved == null) {
            throw new IllegalArgumentException(
                    "Tenant ID must be provided via X-Tenant-Id header or tenantId query parameter.");
        }
        return resolved;
    }

    static int clampPage(int page) {
        return Math.max(page, 0);
    }

    static int clampSize(int size) {
        return Math.min(Math.max(size, 1), 100);
    }
}