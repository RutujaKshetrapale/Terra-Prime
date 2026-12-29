package dev.terraprime.platform;

import com.sun.net.httpserver.HttpServer;
import dev.terraprime.platform.domain.PlatformRole;
import dev.terraprime.platform.domain.TenantStatus;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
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

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;

/**
 * Real end-to-end PostgreSQL Row-Level Security (RLS) + Flyway + OPA + REST Assured integration tests.
 * Uses real PostgreSQL 16 (with non-superuser terra_platform_app role) and real OPA container.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PostgresRlsAndOpaIntegrationTest {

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

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"));
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", () -> "terra_platform_app");
        registry.add("spring.datasource.password", () -> "local-dev-platform-app-password-change-me");
        registry.add("spring.flyway.user", postgres::getUsername);
        registry.add("spring.flyway.password", postgres::getPassword);
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("app.opa.base-url", () -> "http://" + opa.getHost() + ":" + opa.getMappedPort(8181));
    }

    @TestConfiguration
    static class TestJwtConfig {
        @Bean
        @Primary
        JwtDecoder testJwtDecoder() {
            return token -> {
                String decoded = new String(java.util.Base64.getUrlDecoder().decode(token), java.nio.charset.StandardCharsets.UTF_8);
                String[] parts = decoded.split("\\|", 3);
                String sub = parts[0];
                String email = parts.length > 1 ? parts[1] : sub;
                List<String> roles = parts.length > 2 && !parts[2].isBlank()
                        ? List.of(parts[2].split(","))
                        : List.of("VIEWER");
                return Jwt.withTokenValue(token)
                        .header("alg", "none")
                        .subject(sub)
                        .claim("email", email)
                        .claim("preferred_username", sub)
                        .claim("roles", roles)
                        .issuedAt(Instant.now())
                        .expiresAt(Instant.now().plusSeconds(300))
                        .build();
            };
        }
    }

    private static String testToken(String sub, String email, String roles) {
        return java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString((sub + "|" + email + "|" + roles).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    @BeforeEach
    void setUp() {
        RestAssured.baseURI = "http://localhost";
        RestAssured.port = port;
    }

    @Test
    void fullMultiTenantIsolationLifecycleAuditAndPostgresRlsVerification() {
        String adminAToken = testToken("admin-a", "admin-a@acme.local", "ORG_ADMIN,ENGINEER,VIEWER");
        String engAToken = testToken("eng-a", "eng-a@acme.local", "ENGINEER,VIEWER");
        String viewerAToken = testToken("viewer-a", "viewer-a@acme.local", "VIEWER");
        String adminBToken = testToken("admin-b", "bob@globex.local", "ORG_ADMIN");

        // 1. Viewer cannot create a tenant (OPA denies)
        given()
                .auth().oauth2(viewerAToken)
                .contentType(ContentType.JSON)
                .body(Map.of("slug", "unauthorized-tenant", "name", "Denied"))
                .when().post("/api/v1/tenants")
                .then().statusCode(403);

        // 2. Admin A creates Tenant A; Admin B creates Tenant B
        String tenantAId = given()
                .auth().oauth2(adminAToken)
                .contentType(ContentType.JSON)
                .body(Map.of("slug", "acme-" + UUID.randomUUID().toString().substring(0, 6), "name", "Acme Corp"))
                .when().post("/api/v1/tenants")
                .then().statusCode(201)
                .body("status", equalTo("ACTIVE"))
                .extract().path("id");

        String tenantBId = given()
                .auth().oauth2(adminBToken)
                .contentType(ContentType.JSON)
                .body(Map.of("slug", "globex-" + UUID.randomUUID().toString().substring(0, 6), "name", "Globex Inc"))
                .when().post("/api/v1/tenants")
                .then().statusCode(201)
                .extract().path("id");

        // 3. Admin A adds Engineer A and Viewer A to Tenant A
        given()
                .auth().oauth2(adminAToken)
                .contentType(ContentType.JSON)
                .body(Map.of("userId", "eng-a", "email", "eng-a@acme.local", "displayName", "Eng A", "role", "ENGINEER"))
                .when().post("/api/v1/tenants/" + tenantAId + "/members")
                .then().statusCode(201);

        given()
                .auth().oauth2(adminAToken)
                .contentType(ContentType.JSON)
                .body(Map.of("userId", "viewer-a", "email", "viewer-a@acme.local", "displayName", "Viewer A", "role", "VIEWER"))
                .when().post("/api/v1/tenants/" + tenantAId + "/members")
                .then().statusCode(201);

        // 4. Engineer A cannot escalate privileges by adding an ORG_ADMIN
        given()
                .auth().oauth2(engAToken)
                .contentType(ContentType.JSON)
                .body(Map.of("userId", "attacker", "email", "atk@acme.local", "displayName", "Atk", "role", "ORG_ADMIN"))
                .when().post("/api/v1/tenants/" + tenantAId + "/members")
                .then().statusCode(403);

        // 5. Engineer A creates a team in Tenant A
        String teamAId = given()
                .auth().oauth2(engAToken)
                .header("X-Tenant-Id", tenantAId)
                .contentType(ContentType.JSON)
                .body(Map.of("slug", "payments-team", "name", "Payments Platform", "description", "Core payments"))
                .when().post("/api/v1/teams")
                .then().statusCode(201)
                .extract().path("id");

        // 6. Cross-tenant attack: Admin A cannot access Tenant B or Tenant A team with forged Tenant B header
        given()
                .auth().oauth2(adminAToken)
                .when().get("/api/v1/tenants/" + tenantBId)
                .then().statusCode(403);

        given()
                .auth().oauth2(adminBToken)
                .header("X-Tenant-Id", tenantAId)
                .when().get("/api/v1/teams/" + teamAId)
                .then().statusCode(403);

        // 7. Suspend Tenant A -> Engineer A cannot create teams while suspended; Admin A can reactivate
        given()
                .auth().oauth2(adminAToken)
                .when().post("/api/v1/tenants/" + tenantAId + "/suspend")
                .then().statusCode(200)
                .body("status", equalTo("SUSPENDED"));

        given()
                .auth().oauth2(engAToken)
                .header("X-Tenant-Id", tenantAId)
                .contentType(ContentType.JSON)
                .body(Map.of("slug", "blocked-team", "name", "Blocked"))
                .when().post("/api/v1/teams")
                .then().statusCode(403);

        given()
                .auth().oauth2(adminAToken)
                .when().post("/api/v1/tenants/" + tenantAId + "/activate")
                .then().statusCode(200)
                .body("status", equalTo("ACTIVE"));

        // 8. Audit logs are populated and inaccessible to VIEWER
        given()
                .auth().oauth2(viewerAToken)
                .header("X-Tenant-Id", tenantAId)
                .when().get("/api/v1/audit-logs")
                .then().statusCode(403);

        given()
                .auth().oauth2(adminAToken)
                .header("X-Tenant-Id", tenantAId)
                .when().get("/api/v1/audit-logs")
                .then().statusCode(200)
                .body("totalElements", greaterThanOrEqualTo(5));

        // 9. Direct PostgreSQL RLS verification: unset tenant context sees 0 teams (fail-closed)
        Integer zeroTeamsWithoutContext = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM platform.teams", Integer.class);
        assertThat(zeroTeamsWithoutContext).isZero();

        // 10. Connection-pool reuse safety: Tenant B context on pooled connection never leaks Tenant A rows
        Integer tenantBTeamCount = jdbcTemplate.execute((java.sql.Connection conn) -> {
            conn.setAutoCommit(false);
            try (var st = conn.createStatement()) {
                st.execute("SELECT set_config('app.current_tenant_id', '" + tenantAId + "', true)");
                try (var rs = st.executeQuery("SELECT COUNT(*) FROM platform.teams")) {
                    rs.next();
                    assertThat(rs.getInt(1)).isEqualTo(1);
                }
            }
            conn.commit();

            // Simulate next request on same pooled connection under Tenant B
            conn.setAutoCommit(false);
            try (var st = conn.createStatement()) {
                st.execute("SELECT set_config('app.current_tenant_id', '" + tenantBId + "', true)");
                try (var rs = st.executeQuery("SELECT COUNT(*) FROM platform.teams")) {
                    rs.next();
                    return rs.getInt(1);
                }
            } finally {
                conn.rollback();
            }
        });
        assertThat(tenantBTeamCount).isZero();

        // 11. Audit immutability verification: UPDATE/DELETE on audit_logs fails at database layer
        assertThatThrownBy(() -> jdbcTemplate.update("DELETE FROM platform.audit_logs"))
                .isInstanceOf(Exception.class);
        assertThatThrownBy(() -> jdbcTemplate.update("UPDATE platform.audit_logs SET action = 'TAMPERED'"))
                .isInstanceOf(Exception.class);
    }
}
