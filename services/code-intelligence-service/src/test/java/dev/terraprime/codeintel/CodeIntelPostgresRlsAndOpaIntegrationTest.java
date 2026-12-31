package dev.terraprime.codeintel;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.terraprime.codeintel.events.CodeIntelOutboxPoller;
import dev.terraprime.codeintel.events.ScanCommandPubSubConsumer;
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
import java.security.KeyPair;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CodeIntelPostgresRlsAndOpaIntegrationTest {

    private static final UUID TENANT_A = UUID.randomUUID();
    private static final UUID TENANT_B = UUID.randomUUID();
    private static CodeIntelIntegrationSuiteSupport.PlatformStubServer platformStub;
    private static CodeIntelIntegrationSuiteSupport.GitHubApiStub githubStub;
    private static CodeIntelIntegrationSuiteSupport.RegistryStubServer registryStub;
    private static String githubPrivateKeyPem;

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

    @Container
    static GenericContainer<?> pubsub = new GenericContainer<>("gcr.io/google.com/cloudsdktool/google-cloud-cli:emulators")
            .withExposedPorts(8085)
            .withCommand("gcloud", "beta", "emulators", "pubsub", "start", "--host-port=0.0.0.0:8085");

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private CodeIntelOutboxPoller outboxPoller;

    @Autowired
    private ScanCommandPubSubConsumer scanConsumer;

    @BeforeAll
    static void startStubs() throws Exception {
        ObjectMapper om = new ObjectMapper();
        platformStub = CodeIntelIntegrationSuiteSupport.startPlatformStub(TENANT_A, TENANT_B, om);
        githubStub = CodeIntelIntegrationSuiteSupport.startGitHubStub(om);
        registryStub = CodeIntelIntegrationSuiteSupport.startRegistryStub(om);
        KeyPair kp = CodeIntelIntegrationSuiteSupport.generateRsaKeyPair();
        githubPrivateKeyPem = CodeIntelIntegrationSuiteSupport.toPkcs8Pem(kp);
    }

    @AfterAll
    static void stopStubs() {
        if (platformStub != null) {
            platformStub.close();
        }
        if (githubStub != null) {
            githubStub.close();
        }
        if (registryStub != null) {
            registryStub.close();
        }
    }

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"));
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "terra_code_intel_app");
        registry.add("spring.datasource.password", () -> "local-dev-code-intel-app-password-change-me");
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "1");
        registry.add("spring.flyway.user", postgres::getUsername);
        registry.add("spring.flyway.password", postgres::getPassword);
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("app.opa.base-url", () -> "http://" + opa.getHost() + ":" + opa.getMappedPort(8181));
        registry.add("app.platform-core.base-url",
                () -> "http://localhost:" + platformStub.server().getAddress().getPort());
        registry.add("app.codeintel.github.app-id", () -> "123456");
        registry.add("app.codeintel.github.private-key-pem", () -> githubPrivateKeyPem);
        registry.add("app.codeintel.github.webhook-secret", () -> CodeIntelIntegrationSuiteSupport.TEST_WEBHOOK_SECRET);
        registry.add("app.codeintel.github.api-base-url",
                () -> "http://localhost:" + githubStub.server().getAddress().getPort());
        registry.add("app.codeintel.pubsub.enabled", () -> "true");
        registry.add("app.codeintel.pubsub.emulator-host",
                () -> pubsub.getHost() + ":" + pubsub.getMappedPort(8085));
        registry.add("app.codeintel.pubsub.outbox-poll-ms", () -> "60000");
        registry.add("app.codeintel.pubsub.consumer-poll-ms", () -> "60000");
        registry.add("app.codeintel.registry.sync-enabled", () -> "true");
        registry.add("app.codeintel.registry.base-url",
                () -> "http://localhost:" + registryStub.server().getAddress().getPort());
    }

    @TestConfiguration
    static class TestJwtConfig {
        @Bean
        @Primary
        JwtDecoder testCodeIntelJwtDecoder() {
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
    void enforcesEndToEndGitHubSampleWebhookRlsOpaAndPubSubWorkflow() throws Exception {
        CodeIntelIntegrationSuiteSupport.runEndToEndVerification(
                port, TENANT_A, TENANT_B, jdbcTemplate, objectMapper,
                outboxPoller, scanConsumer, platformStub.capturedAudits());
    }
}