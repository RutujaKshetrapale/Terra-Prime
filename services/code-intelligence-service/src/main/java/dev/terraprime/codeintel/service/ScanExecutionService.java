package dev.terraprime.codeintel.service;

import dev.terraprime.codeintel.connector.SourceControlConnector;
import dev.terraprime.codeintel.connector.SourceControlConnectorRegistry;
import dev.terraprime.codeintel.connector.exception.ConnectorAccessRevokedException;
import dev.terraprime.codeintel.connector.exception.ConnectorNotFoundException;
import dev.terraprime.codeintel.connector.exception.ConnectorTransientException;
import dev.terraprime.codeintel.connector.model.InstallationConnectionContext;
import dev.terraprime.codeintel.connector.model.RemoteBranchMetadata;
import dev.terraprime.codeintel.connector.model.RemoteChangedFile;
import dev.terraprime.codeintel.connector.model.RemoteCommitMetadata;
import dev.terraprime.codeintel.domain.GitHubInstallationRecord;
import dev.terraprime.codeintel.domain.RepositoryConnectionStatus;
import dev.terraprime.codeintel.domain.RepositoryRecord;
import dev.terraprime.codeintel.domain.RepositoryScanJobRecord;
import dev.terraprime.codeintel.domain.ScanJobStatus;
import dev.terraprime.codeintel.domain.ScanType;
import dev.terraprime.codeintel.repository.CodeIntelOutboxRepository;
import dev.terraprime.codeintel.repository.GitHubInstallationRepository;
import dev.terraprime.codeintel.repository.RepositoryCatalogRepository;
import dev.terraprime.codeintel.repository.RepositoryScanJobRepository;
import dev.terraprime.common.tenant.TenantJdbcExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Executes controlled Stage 4 repository discovery and scan preparation tasks.
 * Explicitly stops before AST parsing or API extraction (which belong to Stage 5).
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

    public ScanExecutionService(
            TenantJdbcExecutor tenantJdbcExecutor,
            RepositoryScanJobRepository scanJobRepository,
            RepositoryCatalogRepository repositoryCatalogRepository,
            GitHubInstallationRepository installationRepository,
            CodeIntelOutboxRepository outboxRepository,
            SourceControlConnectorRegistry connectorRegistry) {
        this.tenantJdbcExecutor = tenantJdbcExecutor;
        this.scanJobRepository = scanJobRepository;
        this.repositoryCatalogRepository = repositoryCatalogRepository;
        this.installationRepository = installationRepository;
        this.outboxRepository = outboxRepository;
        this.connectorRegistry = connectorRegistry;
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
            int changedFileCount = started.changedFiles() != null ? started.changedFiles().size() : 0;
            if (started.scanType() == ScanType.INCREMENTAL
                    && started.baseCommitSha() != null
                    && !started.baseCommitSha().isBlank()) {
                List<RemoteChangedFile> diffFiles = connector.listChangedFiles(
                        connCtx,
                        prepCtx.repo().owner(),
                        prepCtx.repo().name(),
                        started.baseCommitSha(),
                        started.requestedCommitSha());
                changedFileCount = Math.max(changedFileCount, diffFiles.size());
            }

            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("stage", "stage-4-preparation-only");
            summary.put("astParsingImplemented", false);
            summary.put("apiExtractionImplemented", false);
            summary.put("repositoryFullName", prepCtx.repo().fullName());
            summary.put("provider", prepCtx.repo().provider().name());
            summary.put("isSample", prepCtx.repo().sample());
            summary.put("verifiedCommitSha", commit.sha());
            summary.put("branchCount", branches.size());
            summary.put("preparedChangedFilesCount", changedFileCount);
            summary.put("readyForStage5Parsing", true);

            return tenantJdbcExecutor.executeInTenant(tenantId, "scan-worker", () -> {
                RepositoryScanJobRecord completed = scanJobRepository.markCompleted(tenantId, scanJobId, summary)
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
                                "preparationOnly", true,
                                "astParsingImplemented", false,
                                "requestedCommitSha", completed.requestedCommitSha()
                        ));
                return completed;
            });
        } catch (ConnectorTransientException ex) {
            return handleFailure(tenantId, started, correlationId, ex.getMessage(), true, false);
        } catch (ConnectorAccessRevokedException ex) {
            return handleFailure(tenantId, started, correlationId, ex.getMessage(), false, true);
        } catch (Exception ex) {
            log.warn("Scan preparation failed for job {}: {}", scanJobId, ex.getMessage());
            return handleFailure(tenantId, started, correlationId, ex.getMessage(), false, false);
        }
    }

    private RepositoryScanJobRecord handleFailure(
            UUID tenantId,
            RepositoryScanJobRecord job,
            String correlationId,
            String reason,
            boolean transientError,
            boolean accessRevoked) {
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
                                "failureReason", reason != null ? reason : "Scan preparation failed"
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
}