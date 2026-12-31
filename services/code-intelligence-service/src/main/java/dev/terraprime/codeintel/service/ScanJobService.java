package dev.terraprime.codeintel.service;

import dev.terraprime.codeintel.connector.SourceControlConnector;
import dev.terraprime.codeintel.connector.SourceControlConnectorRegistry;
import dev.terraprime.codeintel.connector.exception.ConnectorNotFoundException;
import dev.terraprime.codeintel.connector.model.InstallationConnectionContext;
import dev.terraprime.codeintel.connector.model.RemoteBranchMetadata;
import dev.terraprime.codeintel.connector.model.RemoteChangedFile;
import dev.terraprime.codeintel.connector.model.RemoteCommitMetadata;
import dev.terraprime.codeintel.connector.model.RemotePullRequestMetadata;
import dev.terraprime.codeintel.domain.ExtractedSymbolRecord;
import dev.terraprime.codeintel.domain.GitHubInstallationRecord;
import dev.terraprime.codeintel.domain.RepositoryConnectionStatus;
import dev.terraprime.codeintel.domain.RepositoryRecord;
import dev.terraprime.codeintel.domain.RepositoryScanJobRecord;
import dev.terraprime.codeintel.domain.ScanFileHashRecord;
import dev.terraprime.codeintel.domain.ScanJobStatus;
import dev.terraprime.codeintel.domain.ScanType;
import dev.terraprime.codeintel.extraction.model.SourceLanguage;
import dev.terraprime.codeintel.extraction.model.SymbolKind;
import dev.terraprime.codeintel.repository.CodeIntelOutboxRepository;
import dev.terraprime.codeintel.repository.ExtractedSymbolRepository;
import dev.terraprime.codeintel.repository.GitHubInstallationRepository;
import dev.terraprime.codeintel.repository.RepositoryCatalogRepository;
import dev.terraprime.codeintel.repository.RepositoryScanJobRepository;
import dev.terraprime.codeintel.repository.ScanFileHashRepository;
import dev.terraprime.codeintel.security.CodeIntelAuthorizationService;
import dev.terraprime.codeintel.web.dto.CreateScanJobRequest;
import dev.terraprime.codeintel.web.dto.PagedResponse;
import dev.terraprime.codeintel.web.dto.ScanExtractionDetailsResponse;
import dev.terraprime.common.security.ActorPrincipal;
import dev.terraprime.common.tenant.TenantJdbcExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class ScanJobService {

    private static final int DEFAULT_MAX_ATTEMPTS = 3;

    private final TenantJdbcExecutor tenantJdbcExecutor;
    private final RepositoryScanJobRepository scanJobRepository;
    private final RepositoryCatalogRepository repositoryCatalogRepository;
    private final GitHubInstallationRepository installationRepository;
    private final CodeIntelOutboxRepository outboxRepository;
    private final CodeIntelAuthorizationService authorizationService;
    private final SourceControlConnectorRegistry connectorRegistry;
    private final ScanFileHashRepository fileHashRepository;
    private final ExtractedSymbolRepository symbolRepository;

    public ScanJobService(
            TenantJdbcExecutor tenantJdbcExecutor,
            RepositoryScanJobRepository scanJobRepository,
            RepositoryCatalogRepository repositoryCatalogRepository,
            GitHubInstallationRepository installationRepository,
            CodeIntelOutboxRepository outboxRepository,
            CodeIntelAuthorizationService authorizationService,
            SourceControlConnectorRegistry connectorRegistry,
            ScanFileHashRepository fileHashRepository,
            ExtractedSymbolRepository symbolRepository) {
        this.tenantJdbcExecutor = tenantJdbcExecutor;
        this.scanJobRepository = scanJobRepository;
        this.repositoryCatalogRepository = repositoryCatalogRepository;
        this.installationRepository = installationRepository;
        this.outboxRepository = outboxRepository;
        this.authorizationService = authorizationService;
        this.connectorRegistry = connectorRegistry;
        this.fileHashRepository = fileHashRepository;
        this.symbolRepository = symbolRepository;
    }

    public RepositoryScanJobRecord requestScan(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            UUID repositoryId,
            CreateScanJobRequest request,
            String idempotencyKey,
            String correlationId) {

        String action = request.scanType() == ScanType.FULL ? "scm:scan:full" : "scm:scan:incremental";

        RepoAndInstallation repoCtx = tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            RepositoryRecord repo = repositoryCatalogRepository.findById(tenantId, repositoryId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Repository not found"));
            GitHubInstallationRecord install = installationRepository.findById(tenantId, repo.installationId())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Installation not found"));
            return new RepoAndInstallation(repo, install);
        });

        Map<String, Object> resourceAttrs = buildRepoResourceAttrs(repoCtx.repo());
        authorizationService.authorize(actor, bearerToken, tenantId, action, resourceAttrs, correlationId);

        if (repoCtx.repo().connectionStatus() != RepositoryConnectionStatus.CONNECTED
                && repoCtx.repo().connectionStatus() != RepositoryConnectionStatus.SYNCING) {
            throw new IllegalStateException(
                    "Cannot start scan while repository status is " + repoCtx.repo().connectionStatus());
        }

        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            Optional<RepositoryScanJobRecord> existing = tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () ->
                    scanJobRepository.findByIdempotencyKey(tenantId, idempotencyKey.trim()));
            if (existing.isPresent()) {
                return existing.get();
            }
        }

        SourceControlConnector connector = connectorRegistry.requireConnector(repoCtx.repo().provider());
        InstallationConnectionContext connCtx = new InstallationConnectionContext(
                tenantId,
                repoCtx.install().id(),
                repoCtx.install().provider(),
                repoCtx.install().externalInstallationId(),
                repoCtx.install().apiBaseUrl());

        ResolvedScanInputs resolved = resolveAndValidateScanInputs(connector, connCtx, repoCtx.repo(), request);

        RepositoryScanJobRecord created = tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            Optional<RepositoryScanJobRecord> activeDuplicate = scanJobRepository.findActiveDuplicate(
                    tenantId,
                    repositoryId,
                    request.scanType(),
                    resolved.requestedCommitSha(),
                    resolved.baseCommitSha());
            if (activeDuplicate.isPresent()) {
                throw new IllegalStateException("A " + request.scanType() + " scan job is already queued or running for commit "
                        + resolved.requestedCommitSha());
            }

            RepositoryScanJobRecord saved = scanJobRepository.insert(
                    tenantId,
                    repositoryId,
                    request.scanType(),
                    actor.userId(),
                    resolved.requestedCommitSha(),
                    resolved.baseCommitSha(),
                    resolved.branch(),
                    resolved.prNumber(),
                    resolved.changedFiles(),
                    idempotencyKey != null && !idempotencyKey.isBlank() ? idempotencyKey.trim() : null,
                    null,
                    request.priority() != null ? request.priority() : 5,
                    DEFAULT_MAX_ATTEMPTS,
                    correlationId != null ? correlationId : UUID.randomUUID().toString());

            Map<String, Object> eventPayload = new LinkedHashMap<>();
            eventPayload.put("scanJobId", saved.id().toString());
            eventPayload.put("repositoryId", saved.repositoryId().toString());
            eventPayload.put("repositoryFullName", repoCtx.repo().fullName());
            eventPayload.put("provider", repoCtx.repo().provider().name());
            eventPayload.put("scanType", saved.scanType().name());
            eventPayload.put("branch", saved.branch());
            eventPayload.put("requestedCommitSha", saved.requestedCommitSha());
            if (saved.baseCommitSha() != null) {
                eventPayload.put("baseCommitSha", saved.baseCommitSha());
            }
            if (saved.prNumber() != null) {
                eventPayload.put("prNumber", saved.prNumber());
            }

            outboxRepository.append(
                    tenantId,
                    "SCAN_JOB",
                    saved.id(),
                    "RepositoryScanRequested",
                    correlationId,
                    eventPayload);
            return saved;
        });

        authorizationService.auditSuccess(
                tenantId, bearerToken, correlationId,
                "SCAN_JOB_REQUESTED", "SCAN_JOB", created.id().toString(),
                Map.of(
                        "repositoryId", repositoryId.toString(),
                        "scanType", created.scanType().name(),
                        "branch", created.branch(),
                        "commitSha", created.requestedCommitSha()
                ));
        return created;
    }

    public PagedResponse<RepositoryScanJobRecord> listRepositoryScans(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            UUID repositoryId,
            ScanJobStatus status,
            int page,
            int size,
            String correlationId) {

        RepositoryRecord repo = tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () ->
                repositoryCatalogRepository.findById(tenantId, repositoryId)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Repository not found")));

        authorizationService.authorize(actor, bearerToken, tenantId, "scm:scan:read",
                buildRepoResourceAttrs(repo), correlationId);

        return tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            List<RepositoryScanJobRecord> items = scanJobRepository.findByRepository(tenantId, repositoryId, status, page, size);
            long total = scanJobRepository.countByRepository(tenantId, repositoryId, status);
            return PagedResponse.of(items, page, size, total);
        });
    }

    public PagedResponse<RepositoryScanJobRecord> listTenantScans(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            ScanJobStatus status,
            int page,
            int size,
            String correlationId) {

        authorizationService.authorize(actor, bearerToken, tenantId, "scm:scan:read", Map.of(), correlationId);
        return tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            List<RepositoryScanJobRecord> items = scanJobRepository.findAll(tenantId, status, page, size);
            long total = scanJobRepository.countAll(tenantId, status);
            return PagedResponse.of(items, page, size, total);
        });
    }

    public RepositoryScanJobRecord getScan(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            UUID scanId,
            String correlationId) {

        ScanAndRepo pair = tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            RepositoryScanJobRecord scan = scanJobRepository.findById(tenantId, scanId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Scan job not found"));
            RepositoryRecord repo = repositoryCatalogRepository.findById(tenantId, scan.repositoryId())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Repository not found"));
            return new ScanAndRepo(scan, repo);
        });

        Map<String, Object> attrs = buildRepoResourceAttrs(pair.repo());
        attrs.put("resource_id", pair.scan().id().toString());
        authorizationService.authorize(actor, bearerToken, tenantId, "scm:scan:read", attrs, correlationId);
        return pair.scan();
    }

    public RepositoryScanJobRecord cancelScan(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            UUID scanId,
            String correlationId) {

        ScanAndRepo pair = tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            RepositoryScanJobRecord scan = scanJobRepository.findById(tenantId, scanId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Scan job not found"));
            RepositoryRecord repo = repositoryCatalogRepository.findById(tenantId, scan.repositoryId())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Repository not found"));
            return new ScanAndRepo(scan, repo);
        });

        Map<String, Object> attrs = buildRepoResourceAttrs(pair.repo());
        attrs.put("resource_id", pair.scan().id().toString());
        attrs.put("requested_by", pair.scan().requestedBy());
        authorizationService.authorize(actor, bearerToken, tenantId, "scm:scan:cancel", attrs, correlationId);

        if (pair.scan().status() != ScanJobStatus.QUEUED && pair.scan().status() != ScanJobStatus.RUNNING) {
            throw new IllegalStateException("Cannot cancel scan job in terminal status " + pair.scan().status());
        }

        RepositoryScanJobRecord cancelled = tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () ->
                scanJobRepository.markCancelled(tenantId, scanId, "Cancelled by user " + actor.userId())
                        .orElseThrow(() -> new IllegalStateException("Scan job could not be cancelled")));

        authorizationService.auditSuccess(
                tenantId, bearerToken, correlationId,
                "SCAN_JOB_CANCELLED", "SCAN_JOB", cancelled.id().toString(),
                Map.of("repositoryId", cancelled.repositoryId().toString()));
        return cancelled;
    }

    public RepositoryScanJobRecord retryScan(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            UUID scanId,
            String correlationId) {

        ScanAndRepo pair = tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            RepositoryScanJobRecord scan = scanJobRepository.findById(tenantId, scanId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Scan job not found"));
            RepositoryRecord repo = repositoryCatalogRepository.findById(tenantId, scan.repositoryId())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Repository not found"));
            return new ScanAndRepo(scan, repo);
        });

        String action = pair.scan().scanType() == ScanType.FULL ? "scm:scan:full" : "scm:scan:incremental";
        authorizationService.authorize(actor, bearerToken, tenantId, action, buildRepoResourceAttrs(pair.repo()), correlationId);

        if (pair.scan().status() != ScanJobStatus.FAILED
                && pair.scan().status() != ScanJobStatus.PARTIAL_FAILURE) {
            throw new IllegalStateException("Only FAILED or PARTIAL_FAILURE scan jobs can be retried.");
        }
        if (pair.scan().attemptCount() >= pair.scan().maxAttempts()) {
            throw new IllegalStateException("Scan job has exhausted maximum retry attempts (" + pair.scan().maxAttempts() + ").");
        }

        RepositoryScanJobRecord requeued = tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            RepositoryScanJobRecord saved = scanJobRepository.retryFailed(tenantId, scanId)
                    .orElseThrow(() -> new IllegalStateException("Scan job cannot be retried"));
            outboxRepository.append(
                    tenantId,
                    "SCAN_JOB",
                    saved.id(),
                    "RepositoryScanRequested",
                    correlationId,
                    Map.of(
                            "scanJobId", saved.id().toString(),
                            "repositoryId", saved.repositoryId().toString(),
                            "scanType", saved.scanType().name(),
                            "requestedCommitSha", saved.requestedCommitSha(),
                            "manualRetry", true
                    ));
            return saved;
        });

        authorizationService.auditSuccess(
                tenantId, bearerToken, correlationId,
                "SCAN_JOB_RETRIED", "SCAN_JOB", requeued.id().toString(),
                Map.of("attemptCount", requeued.attemptCount()));
        return requeued;
    }

    public ScanExtractionDetailsResponse getScanExtractionDetails(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            UUID scanId,
            String correlationId) {

        ScanAndRepo pair = tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            RepositoryScanJobRecord scan = scanJobRepository.findById(tenantId, scanId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Scan job not found"));
            RepositoryRecord repo = repositoryCatalogRepository.findById(tenantId, scan.repositoryId())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Repository not found"));
            return new ScanAndRepo(scan, repo);
        });

        Map<String, Object> attrs = buildRepoResourceAttrs(pair.repo());
        attrs.put("resource_id", pair.scan().id().toString());
        authorizationService.authorize(actor, bearerToken, tenantId, "scm:scan:read", attrs, correlationId);

        return tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            List<ScanFileHashRecord> hashes = fileHashRepository.findByRepository(tenantId, pair.repo().id());
            List<ExtractedSymbolRecord> symbols = symbolRepository.findByScanJob(tenantId, scanId);
            return new ScanExtractionDetailsResponse(pair.scan(), hashes, symbols);
        });
    }

    public PagedResponse<ExtractedSymbolRecord> listRepositorySymbols(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            UUID repositoryId,
            SymbolKind symbolKind,
            SourceLanguage language,
            UUID scanJobId,
            int page,
            int size,
            String correlationId) {

        RepositoryRecord repo = tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () ->
                repositoryCatalogRepository.findById(tenantId, repositoryId)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Repository not found")));

        authorizationService.authorize(actor, bearerToken, tenantId, "scm:repository:read",
                buildRepoResourceAttrs(repo), correlationId);

        return tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            List<ExtractedSymbolRecord> items = symbolRepository.findByRepository(
                    tenantId, repositoryId, symbolKind, language, scanJobId, page, size);
            long total = symbolRepository.countByRepository(
                    tenantId, repositoryId, symbolKind, language, scanJobId);
            return PagedResponse.of(items, page, size, total);
        });
    }

    private ResolvedScanInputs resolveAndValidateScanInputs(
            SourceControlConnector connector,
            InstallationConnectionContext connCtx,
            RepositoryRecord repo,
            CreateScanJobRequest request) {
        String branch = (request.branch() == null || request.branch().isBlank())
                ? repo.defaultBranch()
                : request.branch().trim();
        String requestedSha = request.requestedCommitSha() != null ? request.requestedCommitSha().trim() : "";
        String baseSha = request.baseCommitSha() != null && !request.baseCommitSha().isBlank()
                ? request.baseCommitSha().trim()
                : null;
        Integer prNumber = request.prNumber();
        List<Map<String, Object>> changedFiles = request.changedFilePaths() == null
                ? List.of()
                : request.changedFilePaths().stream()
                .filter(p -> p != null && !p.isBlank())
                .map(p -> Map.<String, Object>of("path", p.trim(), "status", "MODIFIED"))
                .toList();

        if (prNumber != null) {
            try {
                RemotePullRequestMetadata pr = connector.getPullRequestMetadata(
                        connCtx, repo.owner(), repo.name(), prNumber);
                if (requestedSha.isBlank()) {
                    requestedSha = pr.headCommitSha();
                }
                if (baseSha == null) {
                    baseSha = pr.baseCommitSha();
                }
                if (request.branch() == null || request.branch().isBlank()) {
                    branch = pr.headBranch();
                }
            } catch (ConnectorNotFoundException ex) {
                throw new IllegalArgumentException("Pull request #" + prNumber + " not found in repository " + repo.fullName());
            }
        }

        if (requestedSha.isBlank()) {
            List<RemoteBranchMetadata> branches = connector.listBranches(connCtx, repo.owner(), repo.name());
            final String targetBranch = branch;
            requestedSha = branches.stream()
                    .filter(b -> b.name().equals(targetBranch))
                    .map(RemoteBranchMetadata::latestCommitSha)
                    .findFirst()
                    .orElse("");
            if (requestedSha.isBlank()) {
                List<RemoteCommitMetadata> commits = connector.listCommits(connCtx, repo.owner(), repo.name(), branch, 1);
                if (!commits.isEmpty()) {
                    requestedSha = commits.getFirst().sha();
                }
            }
        }

        if (requestedSha.isBlank()) {
            throw new IllegalArgumentException("Unable to resolve requested commit SHA for branch " + branch);
        }

        try {
            connector.getCommitMetadata(connCtx, repo.owner(), repo.name(), requestedSha);
        } catch (ConnectorNotFoundException ex) {
            throw new IllegalArgumentException(
                    "Requested commit SHA '" + requestedSha + "' does not belong to repository " + repo.fullName());
        }

        if (request.scanType() == ScanType.INCREMENTAL) {
            if (baseSha != null) {
                if (baseSha.equals(requestedSha)) {
                    throw new IllegalArgumentException("Incremental scan baseCommitSha and requestedCommitSha must differ.");
                }
                try {
                    connector.getCommitMetadata(connCtx, repo.owner(), repo.name(), baseSha);
                    List<RemoteChangedFile> diffFiles = connector.listChangedFiles(
                            connCtx, repo.owner(), repo.name(), baseSha, requestedSha);
                    if (changedFiles.isEmpty()) {
                        changedFiles = diffFiles.stream()
                                .map(f -> Map.<String, Object>of(
                                        "path", f.path(),
                                        "status", f.status(),
                                        "additions", f.additions(),
                                        "deletions", f.deletions()))
                                .toList();
                    }
                } catch (ConnectorNotFoundException ex) {
                    throw new IllegalArgumentException(
                            "Invalid incremental commit range " + baseSha + ".." + requestedSha + " for " + repo.fullName());
                }
            } else if (changedFiles.isEmpty()) {
                throw new IllegalArgumentException(
                        "Incremental scan requires baseCommitSha, prNumber, or non-empty changedFilePaths.");
            }
        }

        return new ResolvedScanInputs(branch, requestedSha, baseSha, prNumber, changedFiles);
    }

    private static Map<String, Object> buildRepoResourceAttrs(RepositoryRecord repo) {
        Map<String, Object> attrs = new LinkedHashMap<>();
        attrs.put("resource_id", repo.id().toString());
        attrs.put("visibility", repo.visibility().name());
        attrs.put("owner_user_id", repo.ownerUserId());
        if (repo.ownerTeamId() != null) {
            attrs.put("owner_team_id", repo.ownerTeamId().toString());
        }
        return attrs;
    }

    private record RepoAndInstallation(RepositoryRecord repo, GitHubInstallationRecord install) {
    }

    private record ScanAndRepo(RepositoryScanJobRecord scan, RepositoryRecord repo) {
    }

    private record ResolvedScanInputs(
            String branch,
            String requestedCommitSha,
            String baseCommitSha,
            Integer prNumber,
            List<Map<String, Object>> changedFiles
    ) {
    }
}