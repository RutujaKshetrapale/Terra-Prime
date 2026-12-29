package dev.terraprime.registry;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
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
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RegistryPostgresRlsAndOpaIntegrationTest {

    private static final UUID TENANT_A = UUID.randomUUID();
    private static final UUID TENANT_B = UUID.randomUUID();
    private static RegistryIntegrationSuiteSupport.PlatformStubServer platformStub;

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("pgvector/pgvector:pg16")
            .withDatabaseName("terra_prime")
            .withUsername("terra_prime_dev")
            .withPassword("local-dev-postgres-password-change-me")
            .withCopyFileToContainer(
                    MountableFile.forHostPath("../../infra/docker/postgres/init-schemas.sql"),
                    "/docker-entrypoint-initdb.d/01-init-schemas.sql");

    @Container
    static GenericContainer<?> opa = new GenericContainer<>("openpolicyagent/opa:latest")
            .withExposedPorts(8181)
            .withCommand("run", "--server", "--addr=0.0.0.0:8181", "/policies")
            .withCopyFileToContainer(
                    MountableFile.forHostPath("../../contracts/opa/policies"),
                    "/policies");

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
    static void configureProperties(DynamicPropertyRegistry registry) {
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"));
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "terra_registry_app");
        registry.add("spring.datasource.password", () -> "local-dev-registry-app-password-change-me");
        registry.add("spring.flyway.user", postgres::getUsername);
        registry.add("spring.flyway.password", postgres::getPassword);
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("app.opa.base-url", () -> "http://" + opa.getHost() + ":" + opa.getMappedPort(8181));
        registry.add("app.platform-core.base-url",
                () -> "http://localhost:" + platformStub.server().getAddress().getPort());
        registry.add("app.registry.cache.enabled", () -> "false");
    }

    @TestConfiguration
    static class TestJwtConfig {
        @Bean
        @Primary
        JwtDecoder testRegistryJwtDecoder() {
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
    void enforcesEndToEndRegistryWorkflowOpaRlsAndOutboxWithRealContainers() throws Exception {
        RegistryIntegrationSuiteSupport.runEndToEndVerification(
                port, TENANT_A, TENANT_B, jdbcTemplate, objectMapper, platformStub.capturedAudits());
    }
}
