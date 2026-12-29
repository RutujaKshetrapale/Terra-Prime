package dev.terraprime.registry;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.equalTo;

final class RegistryIntegrationSuiteSupport {

    private RegistryIntegrationSuiteSupport() {
    }

    static String encodeToken(String userId, String email, List<String> roles) {
        String raw = userId + "|" + email + "|" + String.join(",", roles);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    static PlatformStubServer startPlatformStub(
            UUID tenantA,
            UUID tenantB,
            ObjectMapper objectMapper) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        List<JsonNode> capturedAudits = new CopyOnWriteArrayList<>();

        server.createContext("/api/v1/tenants/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            if (auth == null || !auth.startsWith("Bearer ")) {
                exchange.sendResponseHeaders(401, -1);
                exchange.close();
                return;
            }
            String token = auth.substring("Bearer ".length());
            String[] parts = new String(Base64.getUrlDecoder().decode(token), StandardCharsets.UTF_8).split("\\|", 3);
            String userId = parts[0];

            String[] segments = path.split("/");
            if (segments.length != 6 || !"access-context".equals(segments[5])) {
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
                return;
            }
            UUID reqTenant = UUID.fromString(segments[4]);
            String tenantRole = null;
            if (reqTenant.equals(tenantA)) {
                if ("admin-a".equals(userId)) {
                    tenantRole = "ORG_ADMIN";
                } else if ("eng-a".equals(userId)) {
                    tenantRole = "ENGINEER";
                } else if ("viewer-a".equals(userId)) {
                    tenantRole = "VIEWER";
                }
            } else if (reqTenant.equals(tenantB) && "admin-b".equals(userId)) {
                tenantRole = "ORG_ADMIN";
            }

            if (tenantRole == null) {
                exchange.sendResponseHeaders(403, -1);
                exchange.close();
                return;
            }

            byte[] json = objectMapper.writeValueAsBytes(Map.of(
                    "tenantId", reqTenant.toString(),
                    "tenantSlug", reqTenant.equals(tenantA) ? "acme" : "globex",
                    "tenantStatus", "ACTIVE",
                    "userId", userId,
                    "tenantRole", tenantRole,
                    "teamIds", List.of()
            ));
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, json.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(json);
            }
        });

        server.createContext("/api/v1/audit-logs/events", exchange -> {
            byte[] bodyBytes = exchange.getRequestBody().readAllBytes();
            capturedAudits.add(objectMapper.readTree(bodyBytes));
            exchange.sendResponseHeaders(202, -1);
            exchange.close();
        });

        server.start();
        return new PlatformStubServer(server, capturedAudits);
    }

    static void runEndToEndVerification(
            int port,
            UUID tenantA,
            UUID tenantB,
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            List<JsonNode> capturedAudits) throws Exception {
        RestAssured.baseURI = "http://localhost";
        RestAssured.port = port;

        String adminAToken = encodeToken("admin-a", "admin@acme.local", List.of("ORG_ADMIN"));
        String engAToken = encodeToken("eng-a", "eng@acme.local", List.of("ENGINEER"));
        String viewerAToken = encodeToken("viewer-a", "viewer@acme.local", List.of("VIEWER"));
        String adminBToken = encodeToken("admin-b", "admin@globex.local", List.of("ORG_ADMIN"));

        // 1. Unauthenticated caller rejected
        given()
                .header("X-Tenant-Id", tenantA.toString())
                .when()
                .get("/api/v1/services")
                .then()
                .statusCode(401);

        // 2. Engineer creates Service A in Tenant A
        String serviceAId = given()
                .contentType(ContentType.JSON)
                .header("Authorization", "Bearer " + engAToken)
                .header("X-Tenant-Id", tenantA.toString())
                .body("""
                        {
                          "name": "Payments Core Service",
                          "slug": "payments-core",
                          "description": "Primary ledger service",
                          "criticalityTier": "TIER_1"
                        }
                        """)
                .when()
                .post("/api/v1/services")
                .then()
                .statusCode(201)
                .body("slug", equalTo("payments-core"))
                .extract().path("id");

        // Duplicate slug within Tenant A rejected (409)
        given()
                .contentType(ContentType.JSON)
                .header("Authorization", "Bearer " + engAToken)
                .header("X-Tenant-Id", tenantA.toString())
                .body("""
                        { "name": "Duplicate Payments", "slug": "payments-core" }
                        """)
                .when()
                .post("/api/v1/services")
                .then()
                .statusCode(409);

        // 3. Same slug in Tenant B is allowed (tenant-scoped uniqueness!)
        given()
                .contentType(ContentType.JSON)
                .header("Authorization", "Bearer " + adminBToken)
                .header("X-Tenant-Id", tenantB.toString())
                .body("""
                        { "name": "Globex Payments", "slug": "payments-core" }
                        """)
                .when()
                .post("/api/v1/services")
                .then()
                .statusCode(201);

        // Cross-tenant API registration referencing Tenant A serviceId fails cleanly (404 under RLS)
        given()
                .contentType(ContentType.JSON)
                .header("Authorization", "Bearer " + adminBToken)
                .header("X-Tenant-Id", tenantB.toString())
                .body(String.format("""
                        { "serviceId": "%s", "name": "Stolen Ref", "slug": "stolen-api" }
                        """, serviceAId))
                .when()
                .post("/api/v1/apis")
                .then()
                .statusCode(404);

        // 4. Register API under Service A in Tenant A + lifecycle transition
        String apiId = given()
                .contentType(ContentType.JSON)
                .header("Authorization", "Bearer " + engAToken)
                .header("X-Tenant-Id", tenantA.toString())
                .body(String.format("""
                        { "serviceId": "%s", "name": "Payments REST API", "slug": "payments-rest" }
                        """, serviceAId))
                .when()
                .post("/api/v1/apis")
                .then()
                .statusCode(201)
                .body("lifecycleStatus", equalTo("DRAFT"))
                .extract().path("id");

        // Invalid DRAFT -> DEPRECATED rejected
        given()
                .contentType(ContentType.JSON)
                .header("Authorization", "Bearer " + engAToken)
                .header("X-Tenant-Id", tenantA.toString())
                .body("""
                        { "lifecycleStatus": "DEPRECATED", "version": 0 }
                        """)
                .when()
                .patch("/api/v1/apis/" + apiId)
                .then()
                .statusCode(409);

        // Legal DRAFT -> ACTIVE transition succeeds
        given()
                .contentType(ContentType.JSON)
                .header("Authorization", "Bearer " + engAToken)
                .header("X-Tenant-Id", tenantA.toString())
                .body("""
                        { "lifecycleStatus": "ACTIVE", "version": 0 }
                        """)
                .when()
                .patch("/api/v1/apis/" + apiId)
                .then()
                .statusCode(200)
                .body("lifecycleStatus", equalTo("ACTIVE"));

        // 5. Upload OAS 3.0.3 YAML -> Canonical 3.1.0 IR & Endpoint Extraction
        String yaml30 = new String(new ClassPathResource("fixtures/payments-v1-openapi-3.0.yaml")
                .getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        String v1Id = given()
                .contentType(ContentType.JSON)
                .header("Authorization", "Bearer " + engAToken)
                .header("X-Tenant-Id", tenantA.toString())
                .body(objectMapper.writeValueAsString(Map.of(
                        "versionLabel", "1.0.0",
                        "specification", yaml30)))
                .when()
                .post("/api/v1/apis/" + apiId + "/versions")
                .then()
                .statusCode(201)
                .body("sourceOpenApiVersion", equalTo("3.0.3"))
                .body("canonicalOpenApiVersion", equalTo("3.1.0"))
                .body("endpointCount", equalTo(3))
                .extract().path("id");

        // Duplicate version 1.0.0 rejected
        given()
                .contentType(ContentType.JSON)
                .header("Authorization", "Bearer " + engAToken)
                .header("X-Tenant-Id", tenantA.toString())
                .body(objectMapper.writeValueAsString(Map.of(
                        "versionLabel", "1.0.0",
                        "specification", yaml30)))
                .when()
                .post("/api/v1/apis/" + apiId + "/versions")
                .then()
                .statusCode(409);

        // Upload OAS 3.1.0 2.0.0 -> history preserves 1.0.0 and marks 2.0.0 latest
        String yaml31 = new String(new ClassPathResource("fixtures/ledger-v2-openapi-3.1.yaml")
                .getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        given()
                .contentType(ContentType.JSON)
                .header("Authorization", "Bearer " + engAToken)
                .header("X-Tenant-Id", tenantA.toString())
                .body(objectMapper.writeValueAsString(Map.of(
                        "versionLabel", "2.0.0",
                        "specification", yaml31)))
                .when()
                .post("/api/v1/apis/" + apiId + "/versions")
                .then()
                .statusCode(201)
                .body("latest", equalTo(true));

        given()
                .header("Authorization", "Bearer " + viewerAToken)
                .header("X-Tenant-Id", tenantA.toString())
                .when()
                .get("/api/v1/apis/" + apiId + "/versions/" + v1Id)
                .then()
                .statusCode(200)
                .body("latest", equalTo(false));

        given()
                .header("Authorization", "Bearer " + viewerAToken)
                .header("X-Tenant-Id", tenantA.toString())
                .queryParam("method", "GET")
                .when()
                .get("/api/v1/apis/" + apiId + "/versions/" + v1Id + "/endpoints")
                .then()
                .statusCode(200)
                .body("totalElements", equalTo(2));

        // 6. VIEWER blocked on mutations (403) + Admin blocked from deleting API with versions (409)
        given()
                .contentType(ContentType.JSON)
                .header("Authorization", "Bearer " + viewerAToken)
                .header("X-Tenant-Id", tenantA.toString())
                .body("""
                        { "name": "Denied", "slug": "denied-svc" }
                        """)
                .when()
                .post("/api/v1/services")
                .then()
                .statusCode(403);

        given()
                .header("Authorization", "Bearer " + adminAToken)
                .header("X-Tenant-Id", tenantA.toString())
                .when()
                .delete("/api/v1/apis/" + apiId)
                .then()
                .statusCode(409);

        // Forged cross-tenant header rejected
        given()
                .header("Authorization", "Bearer " + adminAToken)
                .header("X-Tenant-Id", tenantB.toString())
                .when()
                .get("/api/v1/apis/" + apiId)
                .then()
                .statusCode(403);

        // 7. Direct PostgreSQL RLS & Immutability verification as terra_registry_app (NOBYPASSRLS)
        Integer unsetServices = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM registry.services", Integer.class);
        Integer unsetApis = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM registry.apis", Integer.class);
        Integer unsetVersions = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM registry.api_versions", Integer.class);
        Integer unsetEndpoints = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM registry.api_endpoints", Integer.class);
        assertThat(unsetServices).isZero();
        assertThat(unsetApis).isZero();
        assertThat(unsetVersions).isZero();
        assertThat(unsetEndpoints).isZero();

        Integer tenantBCrossRead = jdbcTemplate.execute((java.sql.Connection conn) -> {
            conn.setAutoCommit(false);
            try {
                try (var st = conn.prepareStatement("SELECT set_config('app.current_tenant_id', ?, true)")) {
                    st.setString(1, tenantB.toString());
                    st.execute();
                }
                try (var ps = conn.prepareStatement("SELECT COUNT(*) FROM registry.apis WHERE id = ?::uuid")) {
                    ps.setString(1, apiId);
                    try (var rs = ps.executeQuery()) {
                        rs.next();
                        return rs.getInt(1);
                    }
                }
            } finally {
                conn.rollback();
            }
        });
        assertThat(tenantBCrossRead).isZero();

        // Outbox & Audit Verification under Tenant A RLS
        List<String> eventTypes = jdbcTemplate.execute((java.sql.Connection conn) -> {
            conn.setAutoCommit(false);
            try {
                try (var st = conn.prepareStatement("SELECT set_config('app.current_tenant_id', ?, true)")) {
                    st.setString(1, tenantA.toString());
                    st.execute();
                }
                try (var ps = conn.prepareStatement("SELECT event_type FROM registry.outbox_events ORDER BY created_at ASC");
                     var rs = ps.executeQuery()) {
                    List<String> types = new java.util.ArrayList<>();
                    while (rs.next()) {
                        types.add(rs.getString(1));
                    }
                    return types;
                }
            } finally {
                conn.rollback();
            }
        });
        assertThat(eventTypes).containsExactlyInAnyOrder(
                "ServiceRegistered", "ApiRegistered", "ApiLifecycleChanged", "ApiVersionCreated", "ApiVersionCreated");

        // Verify immutable trigger blocks UPDATE on registry.api_versions even inside owning tenant
        assertThatThrownBy(() -> jdbcTemplate.execute((java.sql.Connection conn) -> {
            conn.setAutoCommit(false);
            try {
                try (var st = conn.prepareStatement("SELECT set_config('app.current_tenant_id', ?, true)")) {
                    st.setString(1, tenantA.toString());
                    st.execute();
                }
                try (var ps = conn.prepareStatement("UPDATE registry.api_versions SET version_label = 'tampered' WHERE id = ?::uuid")) {
                    ps.setString(1, v1Id);
                    ps.executeUpdate();
                }
                return null;
            } finally {
                conn.rollback();
            }
        })).isNotNull();

        assertThat(capturedAudits.stream().map(n -> n.get("action").asText()).toList())
                .contains("SERVICE_REGISTERED", "API_REGISTERED", "API_LIFECYCLE_CHANGED", "API_VERSION_CREATED", "registry:service:create");
    }

    record PlatformStubServer(HttpServer server, List<JsonNode> capturedAudits) implements AutoCloseable {
        @Override
        public void close() {
            server.stop(0);
        }
    }
}
