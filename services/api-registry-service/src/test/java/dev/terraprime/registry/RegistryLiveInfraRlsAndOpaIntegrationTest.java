package dev.terraprime.registry;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * Executes Stage 3 end-to-end REST Assured + real PostgreSQL 16 (terra_registry_app + RLS)
 * + real OPA container integration verification against running Docker Compose infrastructure.
 */
@EnabledIfSystemProperty(named = "terra.liveInfra", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RegistryLiveInfraRlsAndOpaIntegrationTest {

    private static final UUID TENANT_A = UUID.randomUUID();
    private static final UUID TENANT_B = UUID.randomUUID();
    private static RegistryIntegrationSuiteSupport.PlatformStubServer platformStub;

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeAll
    static void startStub() throws Exception {
        platformStub = RegistryIntegrationSuiteSupport.startPlatformStub(TENANT_A, TENANT_B, new ObjectMapper());
    }

    @AfterAll
    static void stopStub() {
        if (platformStub != null) {
            platformStub.close();
        }
    }

    @DynamicPropertySource
    static void configureLiveInfra(DynamicPropertyRegistry registry) {
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"));
        String pgPort = System.getProperty("terra.postgresPort",
                System.getenv().getOrDefault("POSTGRES_PORT", "5432"));
        registry.add("spring.datasource.url", () -> "jdbc:postgresql://localhost:" + pgPort + "/terra_prime");
        registry.add("spring.datasource.username", () -> "terra_registry_app");
        registry.add("spring.datasource.password", () -> "local-dev-registry-app-password-change-me");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.flyway.user", () -> "terra_prime_dev");
        registry.add("spring.flyway.password", () -> "local-dev-postgres-password-change-me");
        registry.add("app.opa.base-url", () -> "http://localhost:8181");
        registry.add("app.platform-core.base-url",
                () -> "http://localhost:" + platformStub.server().getAddress().getPort());
        registry.add("app.registry.cache.enabled", () -> "false");
    }

    @TestConfiguration
    static class LiveTestJwtConfig {
        @Bean
        @Primary
        JwtDecoder liveRegistryJwtDecoder() {
            return token -> {
                String decoded = new String(java.util.Base64.getUrlDecoder().decode(token), StandardCharsets.UTF_8);
                String[] parts = decoded.split("\\|", 3);
                List<String> roles = parts.length > 2 && !parts[2].isBlank()
                        ? Arrays.asList(parts[2].split(","))
                        : List.of();
                return Jwt.withTokenValue(token)
                        .header("alg", "none")
                        .subject(parts[0])
                        .claim("email", parts[1])
                        .claim("roles", roles)
                        .issuedAt(Instant.now())
                        .expiresAt(Instant.now().plusSeconds(300))
                        .build();
            };
        }
    }

    @Test
    void enforcesStage3WorkflowOpaRlsAndOutboxAgainstLiveInfra() throws Exception {
        RegistryIntegrationSuiteSupport.runEndToEndVerification(
                port, TENANT_A, TENANT_B, jdbcTemplate, objectMapper, platformStub.capturedAudits());
    }
}
