package dev.terraprime.codeintel.security;

import dev.terraprime.common.tenant.TenantContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * Transaction-scoped helper for webhook ingestion deduplication and routing.
 * Keeps PostgreSQL RLS active while permitting {@code code_intel.webhook_deliveries}
 * ingestion via transaction-local {@code app.webhook_ingestion = 'true'}.
 */
@Component
public class WebhookTenantExecutor {

    private final TransactionTemplate transactionTemplate;
    private final JdbcTemplate jdbcTemplate;

    public WebhookTenantExecutor(
            ObjectProvider<TransactionTemplate> transactionTemplateProvider,
            ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        this.transactionTemplate = transactionTemplateProvider.getIfAvailable();
        this.jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
    }

    public <T> T executeInWebhookIngestion(Supplier<T> action) {
        if (transactionTemplate == null || jdbcTemplate == null) {
            return action.get();
        }
        return transactionTemplate.execute(status -> {
            jdbcTemplate.queryForObject(
                    "SELECT set_config('app.webhook_ingestion', 'true', true)",
                    String.class);
            jdbcTemplate.queryForObject(
                    "SELECT set_config('app.current_tenant_id', '', true)",
                    String.class);
            return action.get();
        });
    }

    public <T> T executeInResolvedTenant(UUID tenantId, String actorId, Supplier<T> action) {
        if (transactionTemplate == null || jdbcTemplate == null) {
            return action.get();
        }
        return transactionTemplate.execute(status -> {
            jdbcTemplate.queryForObject(
                    "SELECT set_config('app.webhook_ingestion', 'true', true)",
                    String.class);
            jdbcTemplate.queryForObject(
                    "SELECT set_config('app.current_tenant_id', ?, true)",
                    String.class,
                    tenantId.toString());
            jdbcTemplate.queryForObject(
                    "SELECT set_config('app.current_user_id', ?, true)",
                    String.class,
                    actorId != null ? actorId : "github-webhook");
            try (TenantContext.Scope ignored = TenantContext.openScope(tenantId.toString())) {
                return action.get();
            }
        });
    }
}