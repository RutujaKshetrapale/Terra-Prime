package dev.terraprime.codeintel.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.terraprime.codeintel.connector.SourceControlConnector;
import dev.terraprime.codeintel.connector.SourceControlConnectorRegistry;
import dev.terraprime.codeintel.connector.exception.ConnectorAccessRevokedException;
import dev.terraprime.codeintel.connector.exception.ConnectorNotFoundException;
import dev.terraprime.codeintel.connector.exception.ConnectorTransientException;
import dev.terraprime.codeintel.connector.model.InstallationConnectionContext;
import dev.terraprime.codeintel.connector.model.RemoteBranchMetadata;
import dev.terraprime.codeintel.connector.model.RemoteChangedFile;
import dev.terraprime.codeintel.connector.model.RemoteCommitMetadata;
import dev.terraprime.codeintel.connector.model.RemoteSourceFile;
import dev.terraprime.codeintel.domain.ExtractedSymbolRecord;
import dev.terraprime.codeintel.domain.GitHubInstallationRecord;
import dev.terraprime.codeintel.domain.RepositoryConnectionStatus;
import dev.terraprime.codeintel.domain.RepositoryRecord;
import dev.terraprime.codeintel.domain.RepositoryScanJobRecord;
import dev.terraprime.codeintel.domain.ScanFileHashRecord;
import dev.terraprime.codeintel.domain.ScanJobStatus;
import dev.terraprime.codeintel.domain.ScanType;
import dev.terraprime.codeintel.extraction.CodeExtractionCoordinator;
import dev.terraprime.codeintel.extraction.OpenApiSpecBuilder;
import dev.terraprime.codeintel.extraction.RegistrySyncClient;
import dev.terraprime.codeintel.extraction.model.DtoProperty;
import dev.terraprime.codeintel.extraction.model.EndpointParameter;
import dev.terraprime.codeintel.extraction.model.ExtractedDtoSchema;
import dev.terraprime.codeintel.extraction.model.ExtractedEndpoint;
import dev.terraprime.codeintel.extraction.model.FileExtractionResult;
import dev.terraprime.codeintel.extraction.model.FileParseStatus;
import dev.terraprime.codeintel.extraction.model.SourceLanguage;
import dev.terraprime.codeintel.extraction.model.SymbolKind;
import dev.terraprime.codeintel.repository.CodeIntelOutboxRepository;
import dev.terraprime.codeintel.repository.GitHubInstallationRepository;
import dev.terraprime.codeintel.repository.RepositoryCatalogRepository;
import dev.terraprime.codeintel.repository.RepositoryScanJobRepository;
import dev.terraprime.codeintel.repository.ScanFileHashRepository;
import dev.terraprime.common.tenant.TenantJdbcExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Executes Stage 4/5 repository scan lifecycle:
 * <ol>
 *   <li>Repository Discovery &amp; Snapshot Acquisition</li>
 *   <li>Incremental Polyglot AST/CST Source Extraction (Java, Python LibCST, TS Compiler API)</li>
 *   <li>Deterministic API Registry Synchronization (Canonical OpenAPI 3.1 IR)</li>
 * </ol>
 */
@Service
public class ScanExecutionService {

    private static final Logger log = LoggerFactory.getLogger(ScanExecutionService.class);

    private final TenantJdbcExecutor tenantJdbcExecutor;
    private final RepositoryScanJobRepository scanJobRepository;
    private final RepositoryCatalogRepository repositoryCatalogRepository;
    private final GitHubInstallationRepository installationRepository;
    private final CodeIntelOutboxRepository outboxRepository;
    private final SourceControlConnectorRegistry connectorRegistry;
    private final ScanFileHashRepository fileHashRepository;
    private final CodeExtractionCoordinator extractionCoordinator;
    private final OpenApiSpecBuilder openApiSpecBuilder;
    private final RegistrySyncClient registrySyncClient;
    private final ObjectMapper objectMapper;

    public ScanExecutionService(
            TenantJdbcExecutor tenantJdbcExecutor,
            RepositoryScanJobRepository scanJobRepository,
            RepositoryCatalogRepository repositoryCatalogRepository,
            GitHubInstallationRepository installationRepository,
            CodeIntelOutboxRepository outboxRepository,
            SourceControlConnectorRegistry connectorRegistry,
            ScanFileHashRepository fileHashRepository,
            CodeExtractionCoordinator extractionCoordinator,
            OpenApiSpecBuilder openApiSpecBuilder,
            RegistrySyncClient registrySyncClient,
            ObjectMapper objectMapper) {
        this.tenantJdbcExecutor = tenantJdbcExecutor;
        this.scanJobRepository = scanJobRepository;
        this.repositoryCatalogRepository = repositoryCatalogRepository;
        this.installationRepository = installationRepository;
        this.outboxRepository = outboxRepository;
        this.connectorRegistry = connectorRegistry;
        this.fileHashRepository = fileHashRepository;
        this.extractionCoordinator = extractionCoordinator;
        this.openApiSpecBuilder = openApiSpecBuilder;
        this.registrySyncClient = registrySyncClient;
        this.objectMapper = objectMapper;
    }

    public RepositoryScanJobRecord executeControlledPreparation(
            UUID tenantId,
            UUID scanJobId,
            String correlationId) {

        RepositoryScanJobRecord started = tenantJdbcExecutor.executeInTenant(tenantId, "scan-worker", () -> {
            RepositoryScanJobRecord current = scanJobRepository.findById(tenantId, scanJobId).orElse(null);
            if (current == null || current.status() != ScanJobStatus.QUEUED) {
                return current;
            }
            RepositoryScanJobRecord running = scanJobRepository.transitionToRunning(tenantId, scanJobId).orElse(null);
            if (running != null) {
                outboxRepository.append(
                        tenantId,
                        "SCAN_JOB",
                        running.id(),
                        "RepositoryScanStarted",
                        correlationId,
                        Map.of(
                                "scanJobId", running.id().toString(),
                                "repositoryId", running.repositoryId().toString(),
                                "scanType", running.scanType().name(),
                                "attemptCount", running.attemptCount(),
                                "requestedCommitSha", running.requestedCommitSha()
                        ));
            }
            return running;
        });

        if (started == null || started.status() != ScanJobStatus.RUNNING) {
            return started;
        }

        boolean extractionStartedEmitted = false;
        try {
            PreparationContext prepCtx = tenantJdbcExecutor.executeInTenant(tenantId, "scan-worker", () -> {
                RepositoryRecord repo = repositoryCatalogRepository.findById(tenantId, started.repositoryId())
                        .orElseThrow(() -> new ConnectorNotFoundException("Repository not found: " + started.repositoryId()));
                GitHubInstallationRecord install = installationRepository.findById(tenantId, repo.installationId())
                        .orElseThrow(() -> new ConnectorAccessRevokedException("Installation missing for repository"));
                return new PreparationContext(repo, install);
            });

            SourceControlConnector connector = connectorRegistry.requireConnector(prepCtx.repo().provider());
            InstallationConnectionContext connCtx = new InstallationConnectionContext(
                    tenantId,
                    prepCtx.install().id(),
                    prepCtx.install().provider(),
                    prepCtx.install().externalInstallationId(),
                    prepCtx.install().apiBaseUrl());

            connector.authenticateInstallation(connCtx);
            RemoteCommitMetadata commit = connector.getCommitMetadata(
                    connCtx,
                    prepCtx.repo().owner(),
                    prepCtx.repo().name(),
                    started.requestedCommitSha());
            List<RemoteBranchMetadata> branches = connector.listBranches(
                    connCtx,
                    prepCtx.repo().owner(),
                    prepCtx.repo().name());

            List<RemoteChangedFile> diffFiles = List.of();
            if (started.scanType() == ScanType.INCREMENTAL
                    && started.baseCommitSha() != null
                    && !started.baseCommitSha().isBlank()) {
                diffFiles = connector.listChangedFiles(
                        connCtx,
                        prepCtx.repo().owner(),
                        prepCtx.repo().name(),
                        started.baseCommitSha(),
                        started.requestedCommitSha());
            }

            List<RemoteSourceFile> snapshotFiles = acquireSnapshotFiles(
                    connector, connCtx, prepCtx.repo(), started, diffFiles);

            int changedFileCount = started.changedFiles() != null ? started.changedFiles().size() : 0;
            changedFileCount = Math.max(changedFileCount, diffFiles.size());

            // Stage 2: Source Extraction
            tenantJdbcExecutor.executeInTenant(tenantId, "scan-worker", () -> {
                outboxRepository.append(
                        tenantId,
                        "SCAN_JOB",
                        started.id(),
                        "ExtractionStarted",
                        correlationId,
                        Map.of(
                                "scanJobId", started.id().toString(),
                                "repositoryId", started.repositoryId().toString(),
                                "commitSha", commit.sha(),
                                "candidateFiles", snapshotFiles.size()
                        ));
                return null;
            });
            extractionStartedEmitted = true;

            Map<String, ScanFileHashRecord> existingHashes = tenantJdbcExecutor.executeInTenant(
                    tenantId, "scan-worker", () ->
                            fileHashRepository.findMapByRepository(tenantId, started.repositoryId()));

            CodeExtractionCoordinator.PreparedExtraction prepared = extractionCoordinator.prepareExtraction(
                    started, snapshotFiles, existingHashes);

            PersistedExtractionSnapshot persisted = tenantJdbcExecutor.executeInTenant(tenantId, "scan-worker", () -> {
                extractionCoordinator.persistExtraction(tenantId, started, prepared);

                List<ExtractedSymbolRecord> allEndpoints = extractionCoordinator.loadRepositorySymbols(
                        tenantId, started.repositoryId(), SymbolKind.ENDPOINT);
                List<ExtractedSymbolRecord> allDtos = extractionCoordinator.loadRepositorySymbols(
                        tenantId, started.repositoryId(), SymbolKind.DTO_SCHEMA);
                List<ExtractedSymbolRecord> allCallSites = extractionCoordinator.loadRepositorySymbols(
                        tenantId, started.repositoryId(), SymbolKind.CONSUMER_CALL_SITE);
                List<ExtractedSymbolRecord> allWarnings = extractionCoordinator.loadRepositorySymbols(
                        tenantId, started.repositoryId(), SymbolKind.WARNING);

                outboxRepository.append(
                        tenantId,
                        "SCAN_JOB",
                        started.id(),
                        "ExtractionCompleted",
                        correlationId,
                        Map.of(
                                "scanJobId", started.id().toString(),
                                "repositoryId", started.repositoryId().toString(),
                                "commitSha", commit.sha(),
                                "filesScanned", prepared.result().filesScanned(),
                                "filesSkipped", prepared.result().filesSkipped(),
                                "filesDeleted", prepared.result().filesDeleted(),
                                "filesFailed", prepared.result().filesFailed(),
                                "endpointsDiscovered", allEndpoints.size(),
                                "dtosDiscovered", allDtos.size(),
                                "callSitesDiscovered", allCallSites.size()
                        ));
                return new PersistedExtractionSnapshot(allEndpoints, allDtos, allCallSites, allWarnings);
            });

            if (prepared.result().filesFailed() > 0
                    && prepared.result().filesScanned() == 0
                    && prepared.result().filesSkipped() == 0) {
                throw new IllegalStateException(
                        "All source files failed parsing (" + prepared.result().filesFailed() + " failed)");
            }

            // Stage 3: API Registry Synchronization
            Map<String, Object> registrySummary = performRegistrySync(
                    tenantId,
                    correlationId,
                    prepCtx.repo(),
                    started,
                    commit.sha(),
                    prepared,
                    persisted);

            boolean partialFailure = prepared.result().filesFailed() > 0;
            ScanJobStatus finalStatus = partialFailure ? ScanJobStatus.PARTIAL_FAILURE : ScanJobStatus.COMPLETED;
            String partialReason = partialFailure
                    ? prepared.result().filesFailed() + " file(s) had syntax/extraction errors; valid APIs were extracted."
                    : null;

            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("stage", "stage-5-extraction");
            summary.put("astParsingImplemented", true);
            summary.put("apiExtractionImplemented", true);
            summary.put("readyForStage5Parsing", true);
            summary.put("repositoryFullName", prepCtx.repo().fullName());
            summary.put("provider", prepCtx.repo().provider().name());
            summary.put("isSample", prepCtx.repo().sample());
            summary.put("verifiedCommitSha", commit.sha());
            summary.put("branchCount", branches.size());
            summary.put("preparedChangedFilesCount", changedFileCount);
            summary.put("filesEvaluated", prepared.result().filesEvaluated());
            summary.put("filesScanned", prepared.result().filesScanned());
            summary.put("filesSkipped", prepared.result().filesSkipped());
            summary.put("filesDeleted", prepared.result().filesDeleted());
            summary.put("filesUnsupported", prepared.result().filesUnsupported());
            summary.put("filesFailed", prepared.result().filesFailed());
            summary.put("endpointsDiscovered", persisted.endpoints().size());
            summary.put("dtosDiscovered", persisted.dtos().size());
            summary.put("callSitesDiscovered", persisted.callSites().size());
            summary.put("warningCount", persisted.warnings().size());
            summary.put("registrySync", registrySummary);
            summary.put("stages", Map.of(
                    "discovery", "COMPLETED",
                    "extraction", partialFailure ? "PARTIAL_FAILURE" : "COMPLETED",
                    "registrySync", registrySummary.getOrDefault("status", "SKIPPED")
            ));

            return tenantJdbcExecutor.executeInTenant(tenantId, "scan-worker", () -> {
                RepositoryScanJobRecord completed = scanJobRepository
                        .markCompletedWithStatus(tenantId, scanJobId, finalStatus, summary, partialReason)
                        .orElseThrow();
                outboxRepository.append(
                        tenantId,
                        "SCAN_JOB",
                        completed.id(),
                        "RepositoryScanCompleted",
                        correlationId,
                        Map.of(
                                "scanJobId", completed.id().toString(),
                                "repositoryId", completed.repositoryId().toString(),
                                "scanType", completed.scanType().name(),
                                "status", completed.status().name(),
                                "preparationOnly", false,
                                "astParsingImplemented", true,
                                "endpointsDiscovered", persisted.endpoints().size(),
                                "callSitesDiscovered", persisted.callSites().size(),
                                "requestedCommitSha", completed.requestedCommitSha()
                        ));
                return completed;
            });
        } catch (ConnectorTransientException ex) {
            return handleFailure(tenantId, started, correlationId, ex.getMessage(), true, false, extractionStartedEmitted);
        } catch (ConnectorAccessRevokedException ex) {
            return handleFailure(tenantId, started, correlationId, ex.getMessage(), false, true, extractionStartedEmitted);
        } catch (Exception ex) {
            log.warn("Scan execution failed for job {}: {}", scanJobId, ex.getMessage());
            return handleFailure(tenantId, started, correlationId, ex.getMessage(), false, false, extractionStartedEmitted);
        }
    }

    private List<RemoteSourceFile> acquireSnapshotFiles(
            SourceControlConnector connector,
            InstallationConnectionContext connCtx,
            RepositoryRecord repo,
            RepositoryScanJobRecord job,
            List<RemoteChangedFile> diffFiles) {
        if (job.scanType() != ScanType.INCREMENTAL) {
            return connector.fetchSourceFiles(
                    connCtx, repo.owner(), repo.name(), job.requestedCommitSha(), List.of());
        }

        Set<String> fetchPaths = new LinkedHashSet<>();
        List<RemoteSourceFile> deletedFiles = new ArrayList<>();

        if (job.changedFiles() != null) {
            for (Map<String, Object> cf : job.changedFiles()) {
                String p = cf.get("path") != null ? String.valueOf(cf.get("path")) : "";
                String status = cf.get("status") != null ? String.valueOf(cf.get("status")) : "MODIFIED";
                if (p.isBlank()) {
                    continue;
                }
                if ("REMOVED".equalsIgnoreCase(status) || "DELETED".equalsIgnoreCase(status)) {
                    deletedFiles.add(new RemoteSourceFile(p, "", 0L, "", true));
                } else {
                    fetchPaths.add(p);
                }
            }
        }
        for (RemoteChangedFile cf : diffFiles) {
            if ("REMOVED".equalsIgnoreCase(cf.status()) || "DELETED".equalsIgnoreCase(cf.status())) {
                deletedFiles.add(new RemoteSourceFile(cf.path(), "", 0L, "", true));
            } else {
                fetchPaths.add(cf.path());
            }
        }

        List<RemoteSourceFile> fetched = connector.fetchSourceFiles(
                connCtx,
                repo.owner(),
                repo.name(),
                job.requestedCommitSha(),
                fetchPaths.isEmpty() ? List.of() : List.copyOf(fetchPaths));

        if (deletedFiles.isEmpty()) {
            return fetched;
        }
        List<RemoteSourceFile> combined = new ArrayList<>(fetched);
        combined.addAll(deletedFiles);
        return combined;
    }

    private Map<String, Object> performRegistrySync(
            UUID tenantId,
            String correlationId,
            RepositoryRecord repo,
            RepositoryScanJobRecord job,
            String commitSha,
            CodeExtractionCoordinator.PreparedExtraction prepared,
            PersistedExtractionSnapshot persisted) {
        if (!registrySyncClient.isSyncEnabled()) {
            return Map.of("synced", false, "status", "DISABLED");
        }

        String openApiSpecFromRepo = prepared.result().fileResults().stream()
                .filter(f -> f.language() == SourceLanguage.OPENAPI
                        && f.status() == FileParseStatus.PARSED
                        && f.openApiSpecContent() != null)
                .map(FileExtractionResult::openApiSpecContent)
                .findFirst()
                .orElse(null);

        if (persisted.endpoints().isEmpty() && openApiSpecFromRepo == null) {
            return Map.of("synced", false, "status", "SKIPPED_NO_APIS");
        }

        String specToSync;
        String specSource;
        List<Map<String, Object>> evidence = new ArrayList<>();

        if (!persisted.endpoints().isEmpty()) {
            List<ExtractedEndpoint> endpoints = persisted.endpoints().stream().map(this::toExtractedEndpoint).toList();
            List<ExtractedDtoSchema> dtos = persisted.dtos().stream().map(this::toExtractedDto).toList();
            specToSync = openApiSpecBuilder.buildCanonicalSpecJson(
                    repo.name(),
                    commitSha.substring(0, Math.min(12, commitSha.length())),
                    endpoints,
                    dtos);
            specSource = "EXTRACTED_AST";
            for (ExtractedSymbolRecord ep : persisted.endpoints()) {
                evidence.add(Map.of(
                        "filePath", ep.filePath(),
                        "line", ep.lineNumber(),
                        "httpMethod", ep.httpMethod() != null ? ep.httpMethod() : "",
                        "path", ep.routeTemplate() != null ? ep.routeTemplate() : "",
                        "confidence", ep.confidence().name()
                ));
            }
        } else {
            specToSync = openApiSpecFromRepo;
            specSource = "REPO_OPENAPI";
        }

        String primaryLanguage = persisted.endpoints().isEmpty()
                ? "OPENAPI"
                : persisted.endpoints().getFirst().language().name();

        RegistrySyncClient.RegistrySyncResult syncResult = registrySyncClient.syncDiscoveredApi(
                tenantId,
                correlationId,
                repo,
                commitSha,
                job.branch(),
                primaryLanguage,
                specSource,
                specToSync,
                evidence);

        Map<String, Object> summary = new LinkedHashMap<>(syncResult.toSummaryMap());
        summary.put("status", "SYNCED");
        summary.put("specSource", specSource);
        return summary;
    }

    private ExtractedEndpoint toExtractedEndpoint(ExtractedSymbolRecord rec) {
        Map<String, Object> meta = rec.metadata() != null ? rec.metadata() : Map.of();
        String reqDto = meta.get("requestDto") != null ? String.valueOf(meta.get("requestDto")) : null;
        String respDto = meta.get("responseDto") != null ? String.valueOf(meta.get("responseDto")) : null;
        List<EndpointParameter> params = meta.get("parameters") != null
                ? objectMapper.convertValue(meta.get("parameters"), new TypeReference<>() {})
                : List.of();
        int endLine = meta.get("endLine") instanceof Number n ? n.intValue() : rec.lineNumber();
        return new ExtractedEndpoint(
                rec.filePath(),
                rec.lineNumber(),
                endLine,
                rec.language(),
                rec.controllerOrRouter() != null ? rec.controllerOrRouter() : "",
                rec.symbolName(),
                rec.httpMethod() != null ? rec.httpMethod() : "GET",
                rec.routeTemplate() != null ? rec.routeTemplate() : "/",
                reqDto,
                respDto,
                params,
                rec.confidence(),
                rec.confidenceScore(),
                rec.parserName(),
                rec.parserVersion(),
                List.of());
    }

    private ExtractedDtoSchema toExtractedDto(ExtractedSymbolRecord rec) {
        Map<String, Object> meta = rec.metadata() != null ? rec.metadata() : Map.of();
        List<DtoProperty> props = meta.get("properties") != null
                ? objectMapper.convertValue(meta.get("properties"), new TypeReference<>() {})
                : List.of();
        return new ExtractedDtoSchema(
                rec.symbolName(),
                rec.filePath(),
                rec.lineNumber(),
                rec.language(),
                props);
    }

    private RepositoryScanJobRecord handleFailure(
            UUID tenantId,
            RepositoryScanJobRecord job,
            String correlationId,
            String reason,
            boolean transientError,
            boolean accessRevoked,
            boolean extractionStartedEmitted) {
        boolean shouldRequeue = transientError && job.attemptCount() < job.maxAttempts();
        return tenantJdbcExecutor.executeInTenant(tenantId, "scan-worker", () -> {
            if (accessRevoked) {
                repositoryCatalogRepository.updateStatus(
                        tenantId, job.repositoryId(), RepositoryConnectionStatus.ACCESS_REVOKED, reason);
            }
            RepositoryScanJobRecord updated = scanJobRepository
                    .markFailedOrRequeue(tenantId, job.id(), reason, shouldRequeue)
                    .orElse(job);
            if (!shouldRequeue) {
                if (extractionStartedEmitted) {
                    outboxRepository.append(
                            tenantId,
                            "SCAN_JOB",
                            updated.id(),
                            "ExtractionFailed",
                            correlationId,
                            Map.of(
                                    "scanJobId", updated.id().toString(),
                                    "repositoryId", updated.repositoryId().toString(),
                                    "failureReason", reason != null ? reason : "Extraction or registry sync failed"
                            ));
                }
                outboxRepository.append(
                        tenantId,
                        "SCAN_JOB",
                        updated.id(),
                        "RepositoryScanFailed",
                        correlationId,
                        Map.of(
                                "scanJobId", updated.id().toString(),
                                "repositoryId", updated.repositoryId().toString(),
                                "scanType", updated.scanType().name(),
                                "attemptCount", updated.attemptCount(),
                                "failureReason", reason != null ? reason : "Scan execution failed"
                        ));
            } else {
                outboxRepository.append(
                        tenantId,
                        "SCAN_JOB",
                        updated.id(),
                        "RepositoryScanRequested",
                        correlationId,
                        Map.of(
                                "scanJobId", updated.id().toString(),
                                "repositoryId", updated.repositoryId().toString(),
                                "scanType", updated.scanType().name(),
                                "retryAttempt", updated.attemptCount() + 1
                        ));
            }
            return updated;
        });
    }

    private record PreparationContext(RepositoryRecord repo, GitHubInstallationRecord install) {
    }

    private record PersistedExtractionSnapshot(
            List<ExtractedSymbolRecord> endpoints,
            List<ExtractedSymbolRecord> dtos,
            List<ExtractedSymbolRecord> callSites,
            List<ExtractedSymbolRecord> warnings
    ) {
    }
}
