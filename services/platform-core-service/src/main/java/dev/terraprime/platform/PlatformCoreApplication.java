package dev.terraprime.platform;

import dev.terraprime.common.openapi.OpenApiCommonSupport;
import dev.terraprime.common.security.BaseServiceSecurityConfig;
import dev.terraprime.common.security.OpaClient;
import dev.terraprime.common.tenant.TenantJdbcExecutor;
import dev.terraprime.common.web.CorrelationIdFilter;
import dev.terraprime.common.web.GlobalProblemExceptionHandler;
import io.swagger.v3.oas.models.OpenAPI;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.TimeZone;

@SpringBootApplication
@Import({CorrelationIdFilter.class, GlobalProblemExceptionHandler.class})
public class PlatformCoreApplication extends BaseServiceSecurityConfig {

    static {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
    }

    public static void main(String[] args) {
        SpringApplication.run(PlatformCoreApplication.class, args);
    }

    @Bean
    public OpenAPI platformCoreOpenApi() {
        return OpenApiCommonSupport.createOpenApi(
                "TERRA PRIME Platform Core Service",
                "Stage 2 multi-tenant identity, team, membership, OPA authorization, and immutable audit service.");
    }

    @Bean
    public OpaClient opaClient(
            @Value("${app.opa.base-url:http://localhost:8181}") String opaBaseUrl,
            @Value("${app.opa.policy-path:/v1/data/terraprime/authz/allow}") String policyPath) {
        return new OpaClient(opaBaseUrl, policyPath);
    }

    @Bean
    public TenantJdbcExecutor tenantJdbcExecutor(
            TransactionTemplate transactionTemplate,
            JdbcTemplate jdbcTemplate) {
        return new TenantJdbcExecutor(transactionTemplate, jdbcTemplate);
    }
}
