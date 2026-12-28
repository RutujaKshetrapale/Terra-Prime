package dev.terraprime.common.tenant;

import java.util.Optional;

/**
 * Thread-local holder for the active tenant identifier.
 * Always use {@link #openScope(String)} inside background jobs and request filters
 * so pooled threads never retain stale tenant state.
 */
public final class TenantContext {

    private static final ThreadLocal<String> CURRENT_TENANT = new ThreadLocal<>();

    private TenantContext() {
    }

    public static void setTenantId(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            CURRENT_TENANT.remove();
            return;
        }
        CURRENT_TENANT.set(tenantId.trim());
    }

    public static Optional<String> getTenantId() {
        return Optional.ofNullable(CURRENT_TENANT.get());
    }

    public static void clear() {
        CURRENT_TENANT.remove();
    }

    public static Scope openScope(String tenantId) {
        String previous = CURRENT_TENANT.get();
        setTenantId(tenantId);
        return () -> {
            if (previous == null) {
                CURRENT_TENANT.remove();
            } else {
                CURRENT_TENANT.set(previous);
            }
        };
    }

    @FunctionalInterface
    public interface Scope extends AutoCloseable {
        @Override
        void close();
    }
}
