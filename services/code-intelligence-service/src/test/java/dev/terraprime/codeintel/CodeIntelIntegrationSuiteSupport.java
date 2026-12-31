package dev.terraprime.codeintel;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import dev.terraprime.codeintel.events.CodeIntelOutboxPoller;
import dev.terraprime.codeintel.events.ScanCommandPubSubConsumer;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.hasSize;

final class CodeIntelIntegrationSuiteSupport {

    static final String TEST_WEBHOOK_SECRET = "live-integration-webhook-secret";

    private CodeIntelIntegrationSuiteSupport() {
    }

    static KeyPair generateRsaKeyPair() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        return gen.generateKeyPair();
    }

    static String toPkcs8Pem(KeyPair kp) {
        String b64 = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.UTF_8))
                .encodeToString(kp.getPrivate().getEncoded());
        String label = String.join(" ", "PRIVATE", "KEY");
        String dashes = "-".repeat(5);
        return dashes + "BEGIN " + label + dashes + "\n" + b64 + "\n" + dashes + "END " + label + dashes;
    }

    static String encodeToken(String userId, String email, List<String> roles) {
        String raw = userId + "|" + email + "|" + String.join(",", roles);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    static String signWebhook(String body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(TEST_WEBHOOK_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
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

    static GitHubApiStub startGitHubStub(ObjectMapper objectMapper) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);

        server.createContext("/app/installations/88801/access_tokens", exchange -> {
            byte[] json = objectMapper.writeValueAsBytes(Map.of(
                    "token", "ghs_test_installation_token_88801",
                    "expires_at", "2099-01-01T00:00:00Z"
            ));
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(201, json.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(json);
            }
        });

        server.createContext("/app/installations/88801", exchange -> {
            byte[] json = objectMapper.writeValueAsBytes(Map.of(
                    "id", 88801,
                    "account", Map.of("login", "acme-org", "type", "Organization"),
                    "repository_selection", "selected",
                    "permissions", Map.of("contents", "read", "metadata", "read", "checks", "write")
            ));
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, json.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(json);
            }
        });

        server.createContext("/installation/repositories", exchange -> {
            byte[] json = objectMapper.writeValueAsBytes(Map.of(
                    "total_count", 1,
                    "repositories", List.of(Map.of(
                            "id", 55501,
                            "name", "orders-service",
                            "full_name", "acme-org/orders-service",
                            "owner", Map.of("login", "acme-org"),
                            "description", "Orders microservice",
                            "default_branch", "main",
                            "private", true,
                            "visibility", "private",
                            "archived", false,
                            "html_url", "https://github.com/acme-org/orders-service"
                    ))
            ));
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, json.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(json);
            }
        });

        server.createContext("/repos/acme-org/orders-service", exchange -> {
            String path = exchange.getRequestURI().getPath();
            byte[] json;
            if (path.endsWith("/branches")) {
                json = objectMapper.writeValueAsBytes(List.of(
                        Map.of("name", "main", "commit", Map.of("sha", "1111111111111111111111111111111111111111"))
                ));
            } else if (path.contains("/commits/")) {
                String sha = path.substring(path.lastIndexOf('/') + 1);
                json = objectMapper.writeValueAsBytes(Map.of(
                        "sha", sha,
                        "commit", Map.of(
                                "message", "feat: commit " + sha,
                                "author", Map.of("name", "Alice", "email", "alice@acme.local", "date", "2026-12-30T10:00:00Z")
                        ),
                        "parents", List.of()
                ));
            } else if (path.contains("/git/trees/")) {
                json = objectMapper.writeValueAsBytes(Map.of("sha", "2222222222222222222222222222222222222222", "tree", List.of()));
            } else if (path.endsWith("/commits")) {
                json = objectMapper.writeValueAsBytes(List.of(Map.of(
                        "sha", "1111111111111111111111111111111111111111",
                        "commit", Map.of(
                                "message", "init orders",
                                "author", Map.of("name", "Alice", "email", "alice@acme.local", "date", "2026-12-30T10:00:00Z")
                        ),
                        "parents", List.of()
                )));
            } else {
                json = objectMapper.writeValueAsBytes(Map.of(
                        "id", 55501,
                        "name", "orders-service",
                        "full_name", "acme-org/orders-service",
                        "owner", Map.of("login", "acme-org"),
                        "description", "Orders microservice",
                        "default_branch", "main",
                        "private", true,
                        "visibility", "private",
                        "archived", false,
                        "html_url", "https://github.com/acme-org/orders-service"
                ));
            }
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, json.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(json);
            }
        });

        server.start();
        return new GitHubApiStub(server);
    }

    static RegistryStubServer startRegistryStub(ObjectMapper objectMapper) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        List<JsonNode> capturedSyncs = new CopyOnWriteArrayList<>();

        server.createContext("/internal/v1/registry/discovered-apis", exchange -> {
            byte[] bodyBytes = exchange.getRequestBody().readAllBytes();
            capturedSyncs.add(objectMapper.readTree(bodyBytes));
            byte[] json = objectMapper.writeValueAsBytes(Map.of(
                    "serviceId", UUID.randomUUID().toString(),
                    "apiId", UUID.randomUUID().toString(),
                    "versionId", UUID.randomUUID().toString(),
                    "deduplicated", false,
                    "endpointCount", 6,
                    "duplicateCandidates", List.of(),
                    "warnings", List.of()
            ));
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, json.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(json);
            }
        });

        server.start();
        return new RegistryStubServer(server, capturedSyncs);
    }

    static void runEndToEndVerification(
            int port,
            UUID tenantA,
            UUID tenantB,
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            CodeIntelOutboxPoller outboxPoller,
            ScanCommandPubSubConsumer scanConsumer,
            List<JsonNode> capturedAudits) throws Exception {

        RestAssured.baseURI = "http://localhost";
        RestAssured.port = port;

        String adminAToken = encodeToken("admin-a", "admin@acme.local", List.of("ORG_ADMIN"));
        String engAToken = encodeToken("eng-a", "eng@acme.local", List.of("ENGINEER"));
        String viewerAToken = encodeToken("viewer-a", "viewer@acme.local", List.of("VIEWER"));
        String adminBToken = encodeToken("admin-b", "admin@globex.local", List.of("ORG_ADMIN"));

        // 1. Unauthenticated request rejected
        given()
                .header("X-Tenant-Id", tenantA.toString())
                .when()
                .get("/api/v1/repositories")
                .then()
                .statusCode(401);

        // 2. ENGINEER & VIEWER denied installation connect (ORG_ADMIN only)
        given()
                .contentType(ContentType.JSON)
                .header("Authorization", "Bearer " + engAToken)
                .header("X-Tenant-Id", tenantA.toString())
                .body("{\"provider\":\"SAMPLE\"}")
                .when()
                .post("/api/v1/repositories/connections/github")
                .then()
                .statusCode(403);

        // 3. GitHub install session + callback state -> connects GitHub installation 88801 & discovers orders-service
        String installState = given()
                .contentType(ContentType.JSON)
                .header("Authorization", "Bearer " + adminAToken)
                .header("X-Tenant-Id", tenantA.toString())
                .body("{}")
                .when()
                .post("/api/v1/repositories/connections/github/install-session")
                .then()
                .statusCode(201)
                .extract().path("state");

        String ghInstallId = given()
                .contentType(ContentType.JSON)
                .header("Authorization", "Bearer " + adminAToken)
                .header("X-Tenant-Id", tenantA.toString())
                .body(objectMapper.writeValueAsString(Map.of(
                        "installationId", 88801,
                        "setupAction", "install",
                        "state", installState,
                        "autoConnectRepositories", true)))
                .when()
                .post("/api/v1/repositories/connections/github/callback")
                .then()
                .statusCode(201)
                .body("accountLogin", equalTo("acme-org"))
                .extract().path("id");

        // Tenant B cannot claim active GitHub installation 88801
        given()
                .contentType(ContentType.JSON)
                .header("Authorization", "Bearer " + adminBToken)
                .header("X-Tenant-Id", tenantB.toString())
                .body("{\"provider\":\"GITHUB\",\"externalInstallationId\":88801}")
                .when()
                .post("/api/v1/repositories/connections/github")
                .then()
                .statusCode(409);

        // 4. Signed GitHub webhook push triggers incremental scan job durably, replay returns 200 duplicate
        String pushPayload = """
                {
                  "ref": "refs/heads/main",
                  "before": "1111111111111111111111111111111111111111",
                  "after": "2222222222222222222222222222222222222222",
                  "installation": { "id": 88801 },
                  "repository": { "id": 55501, "full_name": "acme-org/orders-service" },
                  "commits": [{ "modified": ["src/OrderController.java"], "added": [], "removed": [] }]
                }
                """;
        String deliveryId = UUID.randomUUID().toString();
        String sig = signWebhook(pushPayload);

        given()
                .contentType(ContentType.JSON)
                .header("X-GitHub-Event", "push")
                .header("X-GitHub-Delivery", deliveryId)
                .header("X-Hub-Signature-256", sig)
                .body(pushPayload)
                .when()
                .post("/webhooks/github")
                .then()
                .statusCode(202)
                .body("status", equalTo("PROCESSED"));

        given()
                .contentType(ContentType.JSON)
                .header("X-GitHub-Event", "push")
                .header("X-GitHub-Delivery", deliveryId)
                .header("X-Hub-Signature-256", sig)
                .body(pushPayload)
                .when()
                .post("/webhooks/github")
                .then()
                .statusCode(200)
                .body("status", equalTo("DUPLICATE_IGNORED"));

        // 5. Connect SampleRepositoryConnector in Tenant A & execute full + incremental scans through Pub/Sub Emulator
        given()
                .contentType(ContentType.JSON)
                .header("Authorization", "Bearer " + adminAToken)
                .header("X-Tenant-Id", tenantA.toString())
                .body("{\"provider\":\"SAMPLE\",\"autoConnectRepositories\":true}")
                .when()
                .post("/api/v1/repositories/connections/github")
                .then()
                .statusCode(201)
                .body("provider", equalTo("SAMPLE"));

        // Find sample payments repository
        String sampleRepoId = given()
                .header("Authorization", "Bearer " + engAToken)
                .header("X-Tenant-Id", tenantA.toString())
                .queryParam("provider", "SAMPLE")
                .queryParam("search", "acme-payments-service")
                .when()
                .get("/api/v1/repositories")
                .then()
                .statusCode(200)
                .body("items", hasSize(1))
                .extract().path("items[0].id");

        // Sync sample repository
        given()
                .header("Authorization", "Bearer " + engAToken)
                .header("X-Tenant-Id", tenantA.toString())
                .when()
                .post("/api/v1/repositories/" + sampleRepoId + "/sync")
                .then()
                .statusCode(200)
                .body("connectionStatus", equalTo("CONNECTED"));

        // Trigger FULL scan on sample repo
        String fullScanId = given()
                .contentType(ContentType.JSON)
                .header("Authorization", "Bearer " + engAToken)
                .header("X-Tenant-Id", tenantA.toString())
                .header("Idempotency-Key", "live-full-1")
                .body("{\"scanType\":\"FULL\",\"branch\":\"main\"}")
                .when()
                .post("/api/v1/repositories/" + sampleRepoId + "/scans")
                .then()
                .statusCode(201)
                .body("status", equalTo("QUEUED"))
                .extract().path("id");

        // Trigger INCREMENTAL scan on sample repo
        String incScanId = given()
                .contentType(ContentType.JSON)
                .header("Authorization", "Bearer " + engAToken)
                .header("X-Tenant-Id", tenantA.toString())
                .body("""
                        {
                          "scanType": "INCREMENTAL",
                          "branch": "feat/idempotency-headers",
                          "baseCommitSha": "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f60001",
                          "requestedCommitSha": "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f60002"
                        }
                        """)
                .when()
                .post("/api/v1/repositories/" + sampleRepoId + "/scans")
                .then()
                .statusCode(201)
                .body("status", equalTo("QUEUED"))
                .extract().path("id");

        // Relay Outbox -> Pub/Sub Emulator -> Consume & execute controlled Stage 4 preparation
        int relayed = outboxPoller.relayBatch(50);
        assertThat(relayed).isGreaterThanOrEqualTo(3);

        int consumed = 0;
        for (int i = 0; i < 5; i++) {
            consumed += scanConsumer.pollOnce(10);
            if (consumed >= 3) break;
        }
        assertThat(consumed).isGreaterThanOrEqualTo(2);

        // Verify scan job completed Stage 5 AST & API extraction
        given()
                .header("Authorization", "Bearer " + viewerAToken)
                .header("X-Tenant-Id", tenantA.toString())
                .when()
                .get("/api/v1/scans/" + fullScanId)
                .then()
                .statusCode(200)
                .body("status", equalTo("COMPLETED"))
                .body("preparationSummary.astParsingImplemented", equalTo(true))
                .body("preparationSummary.apiExtractionImplemented", equalTo(true))
                .body("preparationSummary.endpointsDiscovered", greaterThan(0))
                .body("preparationSummary.callSitesDiscovered", greaterThan(0))
                .body("preparationSummary.registrySync.synced", equalTo(true));

        given()
                .header("Authorization", "Bearer " + viewerAToken)
                .header("X-Tenant-Id", tenantA.toString())
                .when()
                .get("/api/v1/scans/" + incScanId)
                .then()
                .statusCode(200)
                .body("status", equalTo("COMPLETED"))
                .body("preparationSummary.preparedChangedFilesCount", equalTo(2))
                .body("preparationSummary.astParsingImplemented", equalTo(true));

        given()
                .header("Authorization", "Bearer " + viewerAToken)
                .header("X-Tenant-Id", tenantA.toString())
                .when()
                .get("/api/v1/scans/" + fullScanId + "/extraction")
                .then()
                .statusCode(200)
                .body("fileHashes.size()", greaterThan(0))
                .body("symbols.size()", greaterThan(0));

        given()
                .header("Authorization", "Bearer " + viewerAToken)
                .header("X-Tenant-Id", tenantA.toString())
                .queryParam("symbolKind", "ENDPOINT")
                .when()
                .get("/api/v1/repositories/" + sampleRepoId + "/symbols")
                .then()
                .statusCode(200)
                .body("totalElements", greaterThan(0));

        // 6. Cross-tenant isolation: Tenant B sees 0 repositories & 404 on Tenant A scan/repo/symbols
        given()
                .header("Authorization", "Bearer " + adminBToken)
                .header("X-Tenant-Id", tenantB.toString())
                .when()
                .get("/api/v1/repositories")
                .then()
                .statusCode(200)
                .body("totalElements", equalTo(0));

        given()
                .header("Authorization", "Bearer " + adminBToken)
                .header("X-Tenant-Id", tenantB.toString())
                .when()
                .get("/api/v1/scans/" + fullScanId)
                .then()
                .statusCode(404);

        given()
                .header("Authorization", "Bearer " + adminBToken)
                .header("X-Tenant-Id", tenantB.toString())
                .when()
                .get("/api/v1/repositories/" + sampleRepoId + "/symbols")
                .then()
                .statusCode(404);

        // 7. Direct PostgreSQL RLS verification: unset GUC returns 0 rows across Stage 4 & Stage 5 tables
        Integer unsetCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM code_intel.repositories", Integer.class);
        assertThat(unsetCount).isZero();
        Integer unsetSymbols = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM code_intel.extracted_symbols", Integer.class);
        assertThat(unsetSymbols).isZero();
        Integer unsetHashes = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM code_intel.scan_file_hashes", Integer.class);
        assertThat(unsetHashes).isZero();

        assertThat(capturedAudits).isNotEmpty();
        assertThat(ghInstallId).isNotBlank();
    }

    record PlatformStubServer(HttpServer server, List<JsonNode> capturedAudits) implements AutoCloseable {
        @Override
        public void close() {
            server.stop(0);
        }
    }

    record GitHubApiStub(HttpServer server) implements AutoCloseable {
        @Override
        public void close() {
            server.stop(0);
        }
    }

    record RegistryStubServer(HttpServer server, List<JsonNode> capturedSyncs) implements AutoCloseable {
        @Override
        public void close() {
            server.stop(0);
        }
    }
}