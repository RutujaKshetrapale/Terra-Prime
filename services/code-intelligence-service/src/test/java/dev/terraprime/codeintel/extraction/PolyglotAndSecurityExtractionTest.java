package dev.terraprime.codeintel.extraction;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import dev.terraprime.codeintel.config.ExtractionWorkerProperties;
import dev.terraprime.codeintel.config.RegistrySyncProperties;
import dev.terraprime.codeintel.connector.ConnectorProvider;
import dev.terraprime.codeintel.connector.SourceControlConnector;
import dev.terraprime.codeintel.connector.SourceControlConnectorRegistry;
import dev.terraprime.codeintel.connector.model.ConnectorAuthContext;
import dev.terraprime.codeintel.connector.model.InstallationConnectionContext;
import dev.terraprime.codeintel.connector.model.InstallationMetadata;
import dev.terraprime.codeintel.connector.model.RemoteBranchMetadata;
import dev.terraprime.codeintel.connector.model.RemoteChangedFile;
import dev.terraprime.codeintel.connector.model.RemoteCommitMetadata;
import dev.terraprime.codeintel.connector.model.RemotePullRequestMetadata;
import dev.terraprime.codeintel.connector.model.RemoteRepositoryMetadata;
import dev.terraprime.codeintel.connector.model.RemoteSourceFile;
import dev.terraprime.codeintel.connector.model.RepositoryAccessCheck;
import dev.terraprime.codeintel.domain.GitHubInstallationRecord;
import dev.terraprime.codeintel.domain.InstallationStatus;
import dev.terraprime.codeintel.domain.RepositoryConnectionStatus;
import dev.terraprime.codeintel.domain.RepositoryRecord;
import dev.terraprime.codeintel.domain.RepositoryScanJobRecord;
import dev.terraprime.codeintel.domain.RepositoryVisibility;
import dev.terraprime.codeintel.domain.ScanFileHashRecord;
import dev.terraprime.codeintel.domain.ScanJobStatus;
import dev.terraprime.codeintel.domain.ScanType;
import dev.terraprime.codeintel.extraction.model.FileExtractionResult;
import dev.terraprime.codeintel.extraction.model.FileParseStatus;
import dev.terraprime.codeintel.extraction.model.SourceLanguage;
import dev.terraprime.codeintel.extraction.model.SymbolKind;
import dev.terraprime.codeintel.repository.CodeIntelOutboxRepository;
import dev.terraprime.codeintel.repository.ExtractedSymbolRepository;
import dev.terraprime.codeintel.repository.GitHubInstallationRepository;
import dev.terraprime.codeintel.repository.RepositoryCatalogRepository;
import dev.terraprime.codeintel.repository.RepositoryScanJobRepository;
import dev.terraprime.codeintel.repository.ScanFileHashRepository;
import dev.terraprime.codeintel.service.ScanExecutionService;
import dev.terraprime.common.tenant.TenantJdbcExecutor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PolyglotAndSecurityExtractionTest {

    private HttpServer stubServer;

    @AfterEach
    void tearDown() {
        if (stubServer != null) {
            stubServer.stop(0);
        }
    }

    @Test
    void enforcesPathTraversalIgnoreFiltersAndResourceLimits() {
        assertThatThrownBy(() -> SourceSanitizer.normalizeAndValidatePath("../etc/passwd"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("traversal");
        assertThatThrownBy(() -> SourceSanitizer.normalizeAndValidatePath("/etc/shadow"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Absolute");
        assertThatThrownBy(() -> SourceSanitizer.normalizeAndValidatePath("a\0b.py"))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(SourceSanitizer.isIgnoredPath("node_modules/pkg/index.ts", List.of())).isTrue();
        assertThat(SourceSanitizer.isIgnoredPath(".venv/lib/site.py", List.of())).isTrue();
        assertThat(SourceSanitizer.isIgnoredPath("dist/bundle.min.js", List.of())).isTrue();
        assertThat(SourceSanitizer.isIgnoredPath("generated/mock.py", List.of("generated/"))).isTrue();

        PolyglotWorkerClient limitedClient = new PolyglotWorkerClient(
                new ExtractionWorkerProperties("http", "http://127.0.0.1:1", "python", "workers/polyglot-parser-worker",
                        1, 512, 1024, 5),
                new ObjectMapper());

        assertThatThrownBy(() -> limitedClient.extractBatch(
                UUID.randomUUID(),
                "abc",
                List.of(
                        new RemoteSourceFile("a.py", "1", 10, "x = 1", false),
                        new RemoteSourceFile("b.py", "2", 10, "y = 2", false))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("exceeds limit");

        assertThatThrownBy(() -> limitedClient.extractBatch(
                UUID.randomUUID(),
                "abc",
                List.of(new RemoteSourceFile("big.py", "1", 1024, "x".repeat(600), false))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxFileBytes");
    }

    @Test
    void validatesWorkerOutputBeforePersistenceAndRejectsMaliciousResponses() {
        PolyglotWorkerClient client = new PolyglotWorkerClient(
                new ExtractionWorkerProperties("http", "http://127.0.0.1:1", "python", "workers/polyglot-parser-worker",
                        50, 1024 * 1024, 5 * 1024 * 1024, 5),
                new ObjectMapper());

        String unexpectedPathJson = """
                {
                  "file_results": [
                    {
                      "file_path": "evil/unrequested.py",
                      "language": "PYTHON",
                      "content_sha256": "abc",
                      "status": "PARSED",
                      "endpoints": []
                    }
                  ]
                }
                """;
        assertThatThrownBy(() -> client.parseAndValidateResponse(
                unexpectedPathJson, Map.of("app/main.py", "blob-1")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("unexpected file path");

        String invalidMethodJson = """
                {
                  "file_results": [
                    {
                      "file_path": "app/main.py",
                      "language": "PYTHON",
                      "content_sha256": "abc",
                      "status": "PARSED",
                      "endpoints": [
                        {
                          "http_method": "EXEC_SHELL",
                          "route_template": "/admin",
                          "controller_or_router": "app",
                          "symbol_name": "run",
                          "line": 1,
                          "end_line": 2
                        }
                      ]
                    }
                  ]
                }
                """;
        assertThatThrownBy(() -> client.parseAndValidateResponse(
                invalidMethodJson, Map.of("app/main.py", "blob-1")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("invalid HTTP method");
    }

    @Test
    void invokesIsolatedWorkerOverHttpAndExecutesRealPythonAndTsFixturesWhenAvailable() throws Exception {
        stubServer = HttpServer.create(new InetSocketAddress(0), 0);
        stubServer.createContext("/parse", exchange -> {
            byte[] resp = """
                    {
                      "repository_id": "repo-1",
                      "commit_sha": "sha-1",
                      "file_results": [
                        {
                          "file_path": "app/main.py",
                          "language": "PYTHON",
                          "content_sha256": "hash-1",
                          "status": "PARSED",
                          "parser_name": "libcst-python-extractor",
                          "parser_version": "1.x",
                          "endpoints": [
                            {
                              "file_path": "app/main.py",
                              "line": 10,
                              "end_line": 15,
                              "language": "PYTHON",
                              "controller_or_router": "router",
                              "symbol_name": "create_invoice",
                              "http_method": "POST",
                              "route_template": "/api/v1/invoices",
                              "request_dto": "CreateInvoiceRequest",
                              "response_dto": "InvoiceResponse",
                              "parameters": [],
                              "confidence": "HIGH",
                              "confidence_score": 0.85,
                              "parser_name": "libcst-python-extractor",
                              "parser_version": "1.x",
                              "warnings": []
                            }
                          ],
                          "dtos": [],
                          "call_sites": [],
                          "warnings": []
                        }
                      ]
                    }
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        stubServer.start();

        PolyglotWorkerClient httpClient = new PolyglotWorkerClient(
                new ExtractionWorkerProperties(
                        "http",
                        "http://localhost:" + stubServer.getAddress().getPort(),
                        "python",
                        "workers/polyglot-parser-worker",
                        50, 1024 * 1024, 5 * 1024 * 1024, 10),
                new ObjectMapper());

        List<FileExtractionResult> httpRes = httpClient.extractBatch(
                UUID.randomUUID(),
                "sha-1",
                List.of(new RemoteSourceFile("app/main.py", "blob-1", 20, "@router.post('/invoices')", false)));
        assertThat(httpRes).hasSize(1);
        assertThat(httpRes.getFirst().endpoints()).hasSize(1);
        assertThat(httpRes.getFirst().endpoints().getFirst().routeTemplate()).isEqualTo("/api/v1/invoices");

        // Also test real isolated subprocess worker if local .venv exists
        Path workerDir = resolveWorkerDir();
        if (Files.exists(workerDir.resolve(".venv"))) {
            Path fixturesRoot = resolveFixturesRoot();
            String pyMain = Files.readString(fixturesRoot.resolve("python-billing-api/app/main.py"));
            String pyBroken = Files.readString(fixturesRoot.resolve("python-billing-api/app/broken.py"));
            String tsCtrl = Files.readString(fixturesRoot.resolve("ts-checkout-api/src/checkout.controller.ts"));
            String tsBroken = Files.readString(fixturesRoot.resolve("ts-checkout-api/src/broken.ts"));

            PolyglotWorkerClient subClient = new PolyglotWorkerClient(
                    new ExtractionWorkerProperties("subprocess", "http://127.0.0.1:1",
                            "python", workerDir.toString(), 50, 1024 * 1024, 5 * 1024 * 1024, 20),
                    new ObjectMapper());
            List<FileExtractionResult> subRes = subClient.extractBatch(
                    UUID.randomUUID(),
                    "sha-real",
                    List.of(
                            new RemoteSourceFile("app/main.py", "b1", pyMain.length(), pyMain, false),
                            new RemoteSourceFile("app/broken.py", "b2", pyBroken.length(), pyBroken, false),
                            new RemoteSourceFile("src/checkout.controller.ts", "b3", tsCtrl.length(), tsCtrl, false),
                            new RemoteSourceFile("src/broken.ts", "b4", tsBroken.length(), tsBroken, false)
                    ));
            assertThat(subRes).hasSize(4);
            FileExtractionResult pyOk = subRes.stream().filter(r -> r.filePath().equals("app/main.py")).findFirst().orElseThrow();
            assertThat(pyOk.status()).isEqualTo(FileParseStatus.PARSED);
            assertThat(pyOk.endpoints()).extracting(e -> e.httpMethod() + " " + e.routeTemplate())
                    .containsExactlyInAnyOrder("POST /api/v1/invoices", "PATCH /api/v1/invoices/{invoice_id}/void");
            assertThat(pyOk.callSites()).hasSize(1);

            FileExtractionResult tsOk = subRes.stream().filter(r -> r.filePath().equals("src/checkout.controller.ts")).findFirst().orElseThrow();
            assertThat(tsOk.status()).isEqualTo(FileParseStatus.PARSED);
            assertThat(tsOk.endpoints()).hasSize(2);
            assertThat(tsOk.callSites()).hasSize(2);

            assertThat(subRes.stream().filter(r -> r.status() == FileParseStatus.FAILED)).hasSize(2);
        }
    }

    @Test
    void incrementalCoordinatorSkipsUnchangedFilesAndCleansDeletedFiles() {
        ScanFileHashRepository hashRepo = mock(ScanFileHashRepository.class);
        ExtractedSymbolRepository symbolRepo = mock(ExtractedSymbolRepository.class);
        PolyglotWorkerClient workerClient = mock(PolyglotWorkerClient.class);

        CodeExtractionCoordinator coordinator = new CodeExtractionCoordinator(
                new JavaApiExtractor(new TreeSitterJavaScanner()),
                workerClient,
                hashRepo,
                symbolRepo);

        UUID tenantId = UUID.randomUUID();
        UUID repoId = UUID.randomUUID();
        UUID scanId = UUID.randomUUID();

        String unchangedJava = "package demo; public class Util { public int add(int a, int b) { return a + b; } }";
        String unchangedHash = SourceSanitizer.sha256Hex(unchangedJava);

        RepositoryScanJobRecord incJob = new RepositoryScanJobRecord(
                scanId, tenantId, repoId, ScanType.INCREMENTAL, "eng",
                "sha-2", "sha-1", "main", null, List.of(), null, null,
                ScanJobStatus.RUNNING, 5, 1, 3, "corr-1", Map.of(), null,
                0L, Instant.now(), Instant.now(), null, Instant.now());

        Map<String, ScanFileHashRecord> existingHashes = Map.of(
                "src/Util.java", new ScanFileHashRecord(
                        UUID.randomUUID(), tenantId, repoId, "src/Util.java",
                        SourceLanguage.JAVA, unchangedHash, "b1", "sha-1", scanId,
                        FileParseStatus.PARSED, "sum-1", Instant.now()),
                "src/RemovedController.java", new ScanFileHashRecord(
                        UUID.randomUUID(), tenantId, repoId, "src/RemovedController.java",
                        SourceLanguage.JAVA, "old-hash", "b2", "sha-1", scanId,
                        FileParseStatus.PARSED, "sum-2", Instant.now())
        );

        CodeExtractionCoordinator.PreparedExtraction prepared = coordinator.prepareExtraction(
                incJob,
                List.of(
                        new RemoteSourceFile("src/Util.java", "b1", unchangedJava.length(), unchangedJava, false),
                        new RemoteSourceFile("src/RemovedController.java", "", 0, "", true)
                ),
                existingHashes);

        assertThat(prepared.result().filesSkipped()).isEqualTo(1);
        assertThat(prepared.result().filesScanned()).isZero();
        assertThat(prepared.result().filesDeleted()).isEqualTo(1);

        coordinator.persistExtraction(tenantId, incJob, prepared);
        verify(symbolRepo).deleteByFilePaths(tenantId, repoId, List.of("src/RemovedController.java"));
        verify(hashRepo).deleteByFilePaths(tenantId, repoId, List.of("src/RemovedController.java"));
        verify(symbolRepo, never()).replaceSymbolsForFile(eq(tenantId), eq(repoId), eq(scanId), anyString(), eq("src/Util.java"), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void failedRegistrySyncNeverMarksScanJobCompleted() {
        TenantJdbcExecutor txExec = mock(TenantJdbcExecutor.class);
        when(txExec.executeInTenant(any(UUID.class), anyString(), any(Supplier.class)))
                .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(2)).get());

        UUID tenantId = UUID.randomUUID();
        UUID repoId = UUID.randomUUID();
        UUID installId = UUID.randomUUID();
        UUID scanId = UUID.randomUUID();

        RepositoryScanJobRepository scanRepo = mock(RepositoryScanJobRepository.class);
        RepositoryCatalogRepository repoRepo = mock(RepositoryCatalogRepository.class);
        GitHubInstallationRepository installRepo = mock(GitHubInstallationRepository.class);
        CodeIntelOutboxRepository outboxRepo = mock(CodeIntelOutboxRepository.class);
        ScanFileHashRepository hashRepo = mock(ScanFileHashRepository.class);
        ExtractedSymbolRepository symbolRepo = mock(ExtractedSymbolRepository.class);

        RepositoryScanJobRecord queued = new RepositoryScanJobRecord(
                scanId, tenantId, repoId, ScanType.FULL, "eng",
                "sha-1", null, "main", null, List.of(), null, null,
                ScanJobStatus.QUEUED, 5, 0, 3, "corr-1", Map.of(), null,
                0L, Instant.now(), null, null, Instant.now());
        RepositoryScanJobRecord running = new RepositoryScanJobRecord(
                scanId, tenantId, repoId, ScanType.FULL, "eng",
                "sha-1", null, "main", null, List.of(), null, null,
                ScanJobStatus.RUNNING, 5, 1, 3, "corr-1", Map.of(), null,
                1L, Instant.now(), Instant.now(), null, Instant.now());
        RepositoryScanJobRecord failed = new RepositoryScanJobRecord(
                scanId, tenantId, repoId, ScanType.FULL, "eng",
                "sha-1", null, "main", null, List.of(), null, null,
                ScanJobStatus.FAILED, 5, 1, 3, "corr-1", Map.of(), "Registry rejected sync",
                2L, Instant.now(), Instant.now(), Instant.now(), Instant.now());

        when(scanRepo.findById(tenantId, scanId)).thenReturn(Optional.of(queued));
        when(scanRepo.transitionToRunning(tenantId, scanId)).thenReturn(Optional.of(running));
        when(scanRepo.markFailedOrRequeue(eq(tenantId), eq(scanId), anyString(), anyBoolean()))
                .thenReturn(Optional.of(failed));
        when(repoRepo.findById(tenantId, repoId)).thenReturn(Optional.of(new RepositoryRecord(
                repoId, tenantId, installId, ConnectorProvider.SAMPLE, 1L,
                "acme", "payments", "acme/payments", "desc", "main",
                RepositoryVisibility.PRIVATE, false, "https://sample", true,
                Instant.now(), RepositoryConnectionStatus.CONNECTED, null,
                "eng", null, 0L, Instant.now(), Instant.now())));
        when(installRepo.findById(tenantId, installId)).thenReturn(Optional.of(new GitHubInstallationRecord(
                installId, tenantId, ConnectorProvider.SAMPLE, 1L, "acme", "SAMPLE_ORG",
                "sample://", "ALL", Map.of(), InstallationStatus.ACTIVE, "eng",
                null, Instant.now(), 0L, Instant.now(), Instant.now())));
        when(hashRepo.findMapByRepository(tenantId, repoId)).thenReturn(Map.of());
        when(symbolRepo.findAllByRepositoryAndKind(tenantId, repoId, SymbolKind.ENDPOINT))
                .thenReturn(List.of());

        SourceControlConnector mockConnector = new SourceControlConnector() {
            @Override public ConnectorProvider provider() { return ConnectorProvider.SAMPLE; }
            @Override public ConnectorAuthContext authenticateInstallation(InstallationConnectionContext c) {
                return new ConnectorAuthContext(ConnectorProvider.SAMPLE, 1L, "tok", Instant.now().plusSeconds(60));
            }
            @Override public void invalidateAuthentication(InstallationConnectionContext c) {}
            @Override public InstallationMetadata getInstallationMetadata(InstallationConnectionContext c) { return null; }
            @Override public List<RemoteRepositoryMetadata> listAccessibleRepositories(InstallationConnectionContext c) { return List.of(); }
            @Override public RemoteRepositoryMetadata getRepositoryMetadata(InstallationConnectionContext c, String o, String r) { return null; }
            @Override public List<RemoteBranchMetadata> listBranches(InstallationConnectionContext c, String o, String r) {
                return List.of(new RemoteBranchMetadata("main", "sha-1", true));
            }
            @Override public List<RemoteCommitMetadata> listCommits(InstallationConnectionContext c, String o, String r, String b, int l) { return List.of(); }
            @Override public RemoteCommitMetadata getCommitMetadata(InstallationConnectionContext c, String o, String r, String sha) {
                return new RemoteCommitMetadata(sha, "init", "a", "a@b", Instant.now(), null);
            }
            @Override public RemotePullRequestMetadata getPullRequestMetadata(InstallationConnectionContext c, String o, String r, int n) { return null; }
            @Override public List<RemoteChangedFile> listChangedFiles(InstallationConnectionContext c, String o, String r, String b, String h) { return List.of(); }
            @Override public RepositoryAccessCheck validateRepositoryAccess(InstallationConnectionContext c, String o, String r) { return null; }
            @Override public List<RemoteSourceFile> fetchSourceFiles(InstallationConnectionContext c, String o, String r, String sha, List<String> pf) {
                return List.of(new RemoteSourceFile("openapi/api.yaml", "b1", 60,
                        "openapi: 3.1.0\ninfo:\n  title: Pay\n  version: 1.0.0\npaths: {}\n", false));
            }
        };

        RegistrySyncClient failingSyncClient = mock(RegistrySyncClient.class);
        when(failingSyncClient.isSyncEnabled()).thenReturn(true);
        when(failingSyncClient.syncDiscoveredApi(any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("Registry rejected sync"));

        ScanExecutionService execService = new ScanExecutionService(
                txExec,
                scanRepo,
                repoRepo,
                installRepo,
                outboxRepo,
                new SourceControlConnectorRegistry(List.of(mockConnector)),
                hashRepo,
                new CodeExtractionCoordinator(
                        new JavaApiExtractor(new TreeSitterJavaScanner()),
                        new PolyglotWorkerClient(new ExtractionWorkerProperties(
                                "http", "http://127.0.0.1:1", "python", "workers/polyglot-parser-worker",
                                10, 1024, 2048, 5), new ObjectMapper()),
                        hashRepo,
                        symbolRepo),
                new OpenApiSpecBuilder(new ObjectMapper()),
                failingSyncClient,
                new ObjectMapper());

        RepositoryScanJobRecord result = execService.executeControlledPreparation(tenantId, scanId, "corr-1");
        assertThat(result.status()).isEqualTo(ScanJobStatus.FAILED);
        verify(scanRepo, never()).markCompletedWithStatus(any(), any(), eq(ScanJobStatus.COMPLETED), any(), any());
        verify(outboxRepo).append(eq(tenantId), eq("SCAN_JOB"), eq(scanId), eq("ExtractionFailed"), eq("corr-1"), any());
        verify(outboxRepo).append(eq(tenantId), eq("SCAN_JOB"), eq(scanId), eq("RepositoryScanFailed"), eq("corr-1"), any());
    }

    private static Path resolveWorkerDir() {
        for (Path c : new Path[]{
                Path.of("workers", "polyglot-parser-worker"),
                Path.of("..", "..", "workers", "polyglot-parser-worker")
        }) {
            if (Files.isDirectory(c)) {
                return c.toAbsolutePath().normalize();
            }
        }
        return Path.of("workers", "polyglot-parser-worker");
    }

    private static Path resolveFixturesRoot() {
        for (Path c : new Path[]{
                Path.of("tests", "fixtures"),
                Path.of("..", "..", "tests", "fixtures")
        }) {
            if (Files.isDirectory(c)) {
                return c.toAbsolutePath().normalize();
            }
        }
        throw new IllegalStateException("Unable to locate tests/fixtures");
    }
}
