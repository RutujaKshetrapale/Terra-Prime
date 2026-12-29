package dev.terraprime.common.tenant;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Safely applies transaction-scoped PostgreSQL GUC variables for Row-Level Security
 * using {@code set_config(..., true)} inside an explicit ACID transaction boundary.
 * Ensures pooled connections never leak tenant or user context across requests.
 */
public class TenantJdbcExecutor {

    private final TransactionTemplate transactionTemplate;
    private final JdbcTemplate jdbcTemplate;

    public TenantJdbcExecutor(TransactionTemplate transactionTemplate, JdbcTemplate jdbcTemplate) {
        this.transactionTemplate = Objects.requireNonNull(transactionTemplate);
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate);
    }

    public <T> T executeInTenant(UUID tenantId, String userId, Supplier<T> action) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        return transactionTemplate.execute(status -> {
            jdbcTemplate.queryForObject(
                    "SELECT set_config('app.current_tenant_id', ?, true)",
                    String.class,
                    tenantId.toString());
            if (userId != null && !userId.isBlank()) {
                jdbcTemplate.queryForObject(
                        "SELECT set_config('app.current_user_id', ?, true)",
                        String.class,
                        userId.trim());
            } else {
                jdbcTemplate.queryForObject(
                        "SELECT set_config('app.current_user_id', '', true)",
                        String.class);
            }
            try (TenantContext.Scope ignored = TenantContext.openScope(tenantId.toString())) {
                return action.get();
            }
        });
    }

    public <T> T executeAsUser(String userId, Supplier<T> action) {
        if (userId == null || userId.isBlank()) {
            throw new IllegalArgumentException("userId must not be blank");
        }
        return transactionTemplate.execute(status -> {
            jdbcTemplate.queryForObject(
                    "SELECT set_config('app.current_tenant_id', '', true)",
                    String.class);
            jdbcTemplate.queryForObject(
                    "SELECT set_config('app.current_user_id', ?, true)",
                    String.class,
                    userId.trim());
            return action.get();
        });
    }
}
