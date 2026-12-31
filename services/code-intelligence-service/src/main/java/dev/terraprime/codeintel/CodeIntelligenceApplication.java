package dev.terraprime.codeintel;

import dev.terraprime.codeintel.config.ExtractionWorkerProperties;
import dev.terraprime.codeintel.config.GitHubAppProperties;
import dev.terraprime.codeintel.config.PubSubProperties;
import dev.terraprime.codeintel.config.RegistrySyncProperties;
import dev.terraprime.codeintel.config.SampleConnectorProperties;
import dev.terraprime.common.openapi.OpenApiCommonSupport;
import dev.terraprime.common.security.BaseServiceSecurityConfig;
import dev.terraprime.common.security.KeycloakJwtAuthenticationConverter;
import dev.terraprime.common.security.OpaClient;
import dev.terraprime.common.tenant.TenantJdbcExecutor;
import dev.terraprime.common.web.CorrelationIdFilter;
import dev.terraprime.common.web.GlobalProblemExceptionHandler;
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
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.TimeZone;

@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties({
        GitHubAppProperties.class,
        PubSubProperties.class,
        SampleConnectorProperties.class,
        ExtractionWorkerProperties.class,
        RegistrySyncProperties.class
})
@Import({CorrelationIdFilter.class, GlobalProblemExceptionHandler.class})
public class CodeIntelligenceApplication extends BaseServiceSecurityConfig {

    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        SpringApplication.run(CodeIntelligenceApplication.class, args);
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
                        // GitHub webhooks authenticate via HMAC-SHA256 signature in GitHubWebhookService
                        .requestMatchers(HttpMethod.POST, "/webhooks/github").permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(new KeycloakJwtAuthenticationConverter())))
                .build();
    }

    @Bean
    public OpenAPI codeIntelOpenApi() {
        return OpenApiCommonSupport.createOpenApi(
                "TERRA PRIME Code Intelligence Service",
                "Stage 5 GitHub App integration, polyglot AST/API extraction, incremental scanning, and registry sync.");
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