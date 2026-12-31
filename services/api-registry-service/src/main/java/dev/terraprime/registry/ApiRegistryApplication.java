package dev.terraprime.registry;

import dev.terraprime.common.openapi.OpenApiCommonSupport;
import dev.terraprime.common.security.BaseServiceSecurityConfig;
import dev.terraprime.common.security.KeycloakJwtAuthenticationConverter;
import dev.terraprime.common.security.OpaClient;
import dev.terraprime.common.tenant.TenantJdbcExecutor;
import dev.terraprime.common.web.CorrelationIdFilter;
import dev.terraprime.common.web.GlobalProblemExceptionHandler;
import dev.terraprime.registry.config.RegistryInternalSyncProperties;
import io.swagger.v3.oas.models.OpenAPI;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.TimeZone;

@SpringBootApplication
@EnableConfigurationProperties(RegistryInternalSyncProperties.class)
@Import({CorrelationIdFilter.class, GlobalProblemExceptionHandler.class})
public class ApiRegistryApplication extends BaseServiceSecurityConfig {

    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        SpringApplication.run(ApiRegistryApplication.class, args);
    }

    @Bean
    @Override
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(
                                "/actuator/health",
                                "/actuator/health/**",
                                "/actuator/info",
                                "/v3/api-docs/**",
                                "/swagger-ui/**",
                                "/swagger-ui.html"
                        ).permitAll()
                        // Internal service sync authenticates via constant-time X-Internal-Service-Token in DiscoverySyncController
                        .requestMatchers(HttpMethod.POST, "/internal/v1/registry/**").permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(new KeycloakJwtAuthenticationConverter())))
                .build();
    }

    @Bean
    public OpenAPI apiRegistryOpenApi() {
        return OpenApiCommonSupport.createOpenApi(
                "TERRA PRIME API Registry Service",
                "Stage 3 API inventory, ownership, lifecycle governance, canonical OpenAPI 3.1 normalization, and immutable version history.");
    }

    @Bean
    public OpaClient opaClient(
            @Value("${app.opa.base-url:http://localhost:8181}") String opaBaseUrl,
            @Value("${app.opa.policy-path:/v1/data/terraprime/authz/allow}") String policyPath) {
        return new OpaClient(opaBaseUrl, policyPath);
    }

    @Bean
    public TenantJdbcExecutor tenantJdbcExecutor(
            ObjectProvider<TransactionTemplate> transactionTemplateProvider,
            ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        TransactionTemplate txTemplate = transactionTemplateProvider.getIfAvailable();
        JdbcTemplate jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
        if (txTemplate == null || jdbcTemplate == null) {
            return new NoOpTenantJdbcExecutor();
        }
        return new TenantJdbcExecutor(txTemplate, jdbcTemplate);
    }

    static final class NoOpTenantJdbcExecutor extends TenantJdbcExecutor {
        NoOpTenantJdbcExecutor() {
            super(new TransactionTemplate(), new JdbcTemplate());
        }
    }
}
