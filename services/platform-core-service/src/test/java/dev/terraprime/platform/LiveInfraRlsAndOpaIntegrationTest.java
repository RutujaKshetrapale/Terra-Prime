package dev.terraprime.platform;

import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import org.junit.jupiter.api.BeforeEach;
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

import java.sql.Connection;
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
 * Executes end-to-end REST Assured + real PostgreSQL 16 (least-privilege terra_platform_app + RLS)
 * + real OPA container integration verification against running Docker Compose infrastructure.
 * Run via: mvn -B -pl services/platform-core-service test -Dtest=LiveInfraRlsAndOpaIntegrationTest -Dterra.liveInfra=true
 */
@EnabledIfSystemProperty(named = "terra.liveInfra", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LiveInfraRlsAndOpaIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @DynamicPropertySource
    static void configureLiveInfra(DynamicPropertyRegistry registry) {
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("UTC"));
        String pgPort = System.getProperty("terra.postgresPort",
                System.getenv().getOrDefault("POSTGRES_PORT", "5432"));
        registry.add("spring.datasource.url", () -> "jdbc:postgresql://localhost:" + pgPort + "/terra_prime");
        registry.add("spring.datasource.username", () -> "terra_platform_app");
        registry.add("spring.datasource.password", () -> "local-dev-platform-app-password-change-me");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("spring.flyway.user", () -> "terra_prime_dev");
        registry.add("spring.flyway.password", () -> "local-dev-postgres-password-change-me");
        registry.add("app.opa.base-url", () -> "http://localhost:8181");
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
    void verifiesRealPostgresRlsOpaPoliciesTenantLifecycleAndAuditImmutability() {
        String adminAToken = testToken("live-admin-a", "admin-a@acme.local", "ORG_ADMIN,ENGINEER,VIEWER");
        String engAToken = testToken("live-eng-a", "eng-a@acme.local", "ENGINEER,VIEWER");
        String viewerAToken = testToken("live-viewer-a", "viewer-a@acme.local", "VIEWER");
        String adminBToken = testToken("live-admin-b", "bob@globex.local", "ORG_ADMIN");

        // 1. Unauthenticated request rejected
        given().when().get("/api/v1/tenants").then().statusCode(401);

        // 2. Viewer cannot create tenant (real OPA rejects)
        given()
                .auth().oauth2(viewerAToken)
                .contentType(ContentType.JSON)
                .body(Map.of("slug", "unauth-" + UUID.randomUUID().toString().substring(0, 6), "name", "Denied"))
                .when().post("/api/v1/tenants")
                .then().statusCode(403);

        // 3. Admin A creates Tenant A; Admin B creates Tenant B
        String tenantAId = given()
                .auth().oauth2(adminAToken)
                .contentType(ContentType.JSON)
                .body(Map.of("slug", "acme-" + UUID.randomUUID().toString().substring(0, 6), "name", "Acme Live"))
                .when().post("/api/v1/tenants")
                .then().statusCode(201)
                .body("status", equalTo("ACTIVE"))
                .extract().path("id");

        String tenantBId = given()
                .auth().oauth2(adminBToken)
                .contentType(ContentType.JSON)
                .body(Map.of("slug", "globex-" + UUID.randomUUID().toString().substring(0, 6), "name", "Globex Live"))
                .when().post("/api/v1/tenants")
                .then().statusCode(201)
                .extract().path("id");

        // 4. Admin A adds Engineer A and Viewer A
        given()
                .auth().oauth2(adminAToken)
                .contentType(ContentType.JSON)
                .body(Map.of("userId", "live-eng-a", "email", "eng-a@acme.local", "displayName", "Eng A", "role", "ENGINEER"))
                .when().post("/api/v1/tenants/" + tenantAId + "/members")
                .then().statusCode(201);

        given()
                .auth().oauth2(adminAToken)
                .contentType(ContentType.JSON)
                .body(Map.of("userId", "live-viewer-a", "email", "viewer-a@acme.local", "displayName", "Viewer A", "role", "VIEWER"))
                .when().post("/api/v1/tenants/" + tenantAId + "/members")
                .then().statusCode(201);

        // 5. Engineer cannot escalate privilege to ORG_ADMIN
        given()
                .auth().oauth2(engAToken)
                .contentType(ContentType.JSON)
                .body(Map.of("userId", "attacker", "email", "atk@acme.local", "displayName", "Atk", "role", "ORG_ADMIN"))
                .when().post("/api/v1/tenants/" + tenantAId + "/members")
                .then().statusCode(403);

        // 6. Engineer creates a team in Tenant A
        String teamAId = given()
                .auth().oauth2(engAToken)
                .header("X-Tenant-Id", tenantAId)
                .contentType(ContentType.JSON)
                .body(Map.of("slug", "pay-" + UUID.randomUUID().toString().substring(0, 6), "name", "Payments Live", "description", "Live test"))
                .when().post("/api/v1/teams")
                .then().statusCode(201)
                .extract().path("id");

        // 7. Cross-tenant access & forged X-Tenant-Id header denied
        given().auth().oauth2(adminAToken).when().get("/api/v1/tenants/" + tenantBId).then().statusCode(403);
        given().auth().oauth2(adminBToken).header("X-Tenant-Id", tenantAId).when().get("/api/v1/teams/" + teamAId).then().statusCode(403);

        // 8. Suspend Tenant A -> blocks team creation; reactivate restores
        given().auth().oauth2(adminAToken).when().post("/api/v1/tenants/" + tenantAId + "/suspend")
                .then().statusCode(200).body("status", equalTo("SUSPENDED"));

        given().auth().oauth2(engAToken).header("X-Tenant-Id", tenantAId).contentType(ContentType.JSON)
                .body(Map.of("slug", "blocked-live", "name", "Blocked"))
                .when().post("/api/v1/teams").then().statusCode(403);

        given().auth().oauth2(adminAToken).when().post("/api/v1/tenants/" + tenantAId + "/activate")
                .then().statusCode(200).body("status", equalTo("ACTIVE"));

        // 9. Audit logs readable by ORG_ADMIN, denied for VIEWER
        given().auth().oauth2(viewerAToken).header("X-Tenant-Id", tenantAId).when().get("/api/v1/audit-logs").then().statusCode(403);
        given().auth().oauth2(adminAToken).header("X-Tenant-Id", tenantAId).when().get("/api/v1/audit-logs")
                .then().statusCode(200).body("totalElements", greaterThanOrEqualTo(5));

        // 10. Direct PostgreSQL RLS verification (no tenant context -> 0 rows; pool reuse Tenant A -> Tenant B -> 0 Tenant A rows)
        Integer zeroTeamsWithoutContext = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM platform.teams", Integer.class);
        assertThat(zeroTeamsWithoutContext).isZero();

        Integer tenantBTeamCount = jdbcTemplate.execute((Connection conn) -> {
            conn.setAutoCommit(false);
            try (var st = conn.createStatement()) {
                st.execute("SELECT set_config('app.current_tenant_id', '" + tenantAId + "', true)");
                try (var rs = st.executeQuery("SELECT COUNT(*) FROM platform.teams")) {
                    rs.next();
                    assertThat(rs.getInt(1)).isEqualTo(1);
                }
            }
            conn.commit();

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

        // 11. Audit immutability verified at PostgreSQL layer (least-privilege role + trigger)
        assertThatThrownBy(() -> jdbcTemplate.update("DELETE FROM platform.audit_logs")).isInstanceOf(Exception.class);
        assertThatThrownBy(() -> jdbcTemplate.update("UPDATE platform.audit_logs SET action = 'TAMPERED'")).isInstanceOf(Exception.class);
    }
}
