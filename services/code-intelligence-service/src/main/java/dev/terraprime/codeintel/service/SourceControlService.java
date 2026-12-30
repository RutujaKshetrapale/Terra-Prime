package dev.terraprime.codeintel.service;

import dev.terraprime.codeintel.config.GitHubAppProperties;
import dev.terraprime.codeintel.config.SampleConnectorProperties;
import dev.terraprime.codeintel.connector.ConnectorProvider;
import dev.terraprime.codeintel.connector.SourceControlConnector;
import dev.terraprime.codeintel.connector.SourceControlConnectorRegistry;
import dev.terraprime.codeintel.connector.exception.ConnectorAccessRevokedException;
import dev.terraprime.codeintel.connector.exception.ConnectorNotFoundException;
import dev.terraprime.codeintel.connector.github.GitHubInstallationService;
import dev.terraprime.codeintel.connector.model.InstallationConnectionContext;
import dev.terraprime.codeintel.connector.model.InstallationMetadata;
import dev.terraprime.codeintel.connector.model.RemoteBranchMetadata;
import dev.terraprime.codeintel.connector.model.RemoteCommitMetadata;
import dev.terraprime.codeintel.connector.model.RemoteRepositoryMetadata;
import dev.terraprime.codeintel.domain.GitHubInstallationRecord;
import dev.terraprime.codeintel.domain.InstallationStatus;
import dev.terraprime.codeintel.domain.RepositoryBranchRecord;
import dev.terraprime.codeintel.domain.RepositoryConnectionStatus;
import dev.terraprime.codeintel.domain.RepositoryRecord;
import dev.terraprime.codeintel.domain.RepositoryScanJobRecord;
import dev.terraprime.codeintel.domain.ScanJobStatus;
import dev.terraprime.codeintel.repository.CodeIntelOutboxRepository;
import dev.terraprime.codeintel.repository.GitHubInstallationRepository;
import dev.terraprime.codeintel.repository.RepositoryCatalogRepository;
import dev.terraprime.codeintel.repository.RepositoryScanJobRepository;
import dev.terraprime.codeintel.security.CodeIntelAuthorizationService;
import dev.terraprime.codeintel.web.dto.ConnectInstallationRequest;
import dev.terraprime.codeintel.web.dto.CreateGitHubInstallSessionRequest;
import dev.terraprime.codeintel.web.dto.GitHubCallbackRequest;
import dev.terraprime.codeintel.web.dto.GitHubInstallSessionResponse;
import dev.terraprime.codeintel.web.dto.PagedResponse;
import dev.terraprime.codeintel.web.dto.RepositoryDetailResponse;
import dev.terraprime.codeintel.web.dto.SourceControlOverviewResponse;
import dev.terraprime.common.security.ActorPrincipal;
import dev.terraprime.common.tenant.TenantJdbcExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class SourceControlService {

    private final TenantJdbcExecutor tenantJdbcExecutor;
    private final GitHubInstallationRepository installationRepository;
    private final RepositoryCatalogRepository repositoryCatalogRepository;
    private final RepositoryScanJobRepository scanJobRepository;
    private final CodeIntelOutboxRepository outboxRepository;
    private final CodeIntelAuthorizationService authorizationService;
    private final SourceControlConnectorRegistry connectorRegistry;
    private final GitHubInstallationService gitHubInstallationService;
    private final GitHubAppProperties gitHubProperties;
    private final SampleConnectorProperties sampleProperties;

    public SourceControlService(
            TenantJdbcExecutor tenantJdbcExecutor,
            GitHubInstallationRepository installationRepository,
            RepositoryCatalogRepository repositoryCatalogRepository,
            RepositoryScanJobRepository scanJobRepository,
            CodeIntelOutboxRepository outboxRepository,
            CodeIntelAuthorizationService authorizationService,
            SourceControlConnectorRegistry connectorRegistry,
            GitHubInstallationService gitHubInstallationService,
            GitHubAppProperties gitHubProperties,
            SampleConnectorProperties sampleProperties) {
        this.tenantJdbcExecutor = tenantJdbcExecutor;
        this.installationRepository = installationRepository;
        this.repositoryCatalogRepository = repositoryCatalogRepository;
        this.scanJobRepository = scanJobRepository;
        this.outboxRepository = outboxRepository;
        this.authorizationService = authorizationService;
        this.connectorRegistry = connectorRegistry;
        this.gitHubInstallationService = gitHubInstallationService;
        this.gitHubProperties = gitHubProperties;
        this.sampleProperties = sampleProperties;
    }

    public SourceControlOverviewResponse getOverview(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            String correlationId) {
        authorizationService.authorize(actor, bearerToken, tenantId, "scm:repository:read", Map.of(), correlationId);

        return tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            List<GitHubInstallationRecord> installations = installationRepository.findAll(tenantId, 0, 20);
            long totalInstallations = installationRepository.countAll(tenantId);
            long activeInstallations = installationRepository.countActive(tenantId);
            long totalRepos = repositoryCatalogRepository.countAll(tenantId, null, null, null, null);
            long connectedRepos = repositoryCatalogRepository.countAll(
                    tenantId, null, null, RepositoryConnectionStatus.CONNECTED, null);
            long sampleRepos = repositoryCatalogRepository.countAll(tenantId, null, null, null, true);
            long activeScans = scanJobRepository.countAll(tenantId, ScanJobStatus.QUEUED)
                    + scanJobRepository.countAll(tenantId, ScanJobStatus.RUNNING);
            List<RepositoryRecord> recentSyncs = repositoryCatalogRepository.findAll(
                    tenantId, null, null, null, null, 0, 8);
            List<RepositoryScanJobRecord> recentScans = scanJobRepository.findAll(tenantId, null, 0, 8);

            return new SourceControlOverviewResponse(
                    totalInstallations,
                    activeInstallations,
                    totalRepos,
                    connectedRepos,
                    sampleRepos,
                    activeScans,
                    sampleProperties.enabled(),
                    installations,
                    recentSyncs,
                    recentScans);
        });
    }

    public GitHubInstallSessionResponse createGitHubInstallSession(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            CreateGitHubInstallSessionRequest request,
            String correlationId) {
        authorizationService.authorize(actor, bearerToken, tenantId, "scm:installation:connect", Map.of(), correlationId);
        return tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () ->
                gitHubInstallationService.createInstallSession(
                        tenantId,
                        actor.userId(),
                        request != null ? request.apiBaseUrl() : null,
                        request != null ? request.webBaseUrl() : null));
    }

    public GitHubInstallationRecord completeGitHubCallback(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            GitHubCallbackRequest request,
            String correlationId) {
        authorizationService.authorize(actor, bearerToken, tenantId, "scm:installation:connect", Map.of(), correlationId);

        GitHubInstallationRepository.InstallStateRecord state = tenantJdbcExecutor.executeInTenant(
                tenantId, actor.userId(), () ->
                        gitHubInstallationService.verifyAndConsumeState(tenantId, request.state(), actor.userId()));

        boolean autoConnect = request.autoConnectRepositories() == null || request.autoConnectRepositories();
        return connectAndDiscoverInstallation(
                actor,
                bearerToken,
                tenantId,
                ConnectorProvider.GITHUB,
                request.installationId(),
                state.apiBaseUrl(),
                autoConnect,
                correlationId);
    }

    public GitHubInstallationRecord connectInstallation(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            ConnectInstallationRequest request,
            String correlationId) {
        authorizationService.authorize(actor, bearerToken, tenantId, "scm:installation:connect", Map.of(), correlationId);

        if (request.provider() == ConnectorProvider.SAMPLE && !sampleProperties.enabled()) {
            throw new IllegalStateException("Sample repository connector is disabled in this environment.");
        }
        long externalId = request.provider() == ConnectorProvider.SAMPLE
                ? (request.externalInstallationId() != null ? request.externalInstallationId() : 990001L)
                : requirePositiveInstallationId(request.externalInstallationId());
        String apiBaseUrl = request.provider() == ConnectorProvider.SAMPLE
                ? "sample://local-fixtures"
                : resolveApiBaseUrl(request.apiBaseUrl());
        boolean autoConnect = request.autoConnectRepositories() == null || request.autoConnectRepositories();

        return connectAndDiscoverInstallation(
                actor,
                bearerToken,
                tenantId,
                request.provider(),
                externalId,
                apiBaseUrl,
                autoConnect,
                correlationId);
    }

    public PagedResponse<GitHubInstallationRecord> listInstallations(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            int page,
            int size,
            String correlationId) {
        authorizationService.authorize(actor, bearerToken, tenantId, "scm:installation:read", Map.of(), correlationId);
        return tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            List<GitHubInstallationRecord> items = installationRepository.findAll(tenantId, page, size);
            long total = installationRepository.countAll(tenantId);
            return PagedResponse.of(items, page, size, total);
        });
    }

    public List<RemoteRepositoryMetadata> discoverRemoteRepositories(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            UUID connectionId,
            String correlationId) {
        authorizationService.authorize(actor, bearerToken, tenantId, "scm:installation:read",
                Map.of("resource_id", connectionId.toString()), correlationId);

        GitHubInstallationRecord install = tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () ->
                installationRepository.findById(tenantId, connectionId)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Installation not found")));
        if (install.installationStatus() != InstallationStatus.ACTIVE) {
            throw new IllegalStateException("Installation is not ACTIVE (status: " + install.installationStatus() + ")");
        }

        SourceControlConnector connector = connectorRegistry.requireConnector(install.provider());
        InstallationConnectionContext connCtx = toConnectionContext(install);
        return connector.listAccessibleRepositories(connCtx);
    }

    public List<RepositoryRecord> connectSelectedRepositories(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            UUID connectionId,
            Set<Long> externalRepositoryIds,
            String correlationId) {
        authorizationService.authorize(actor, bearerToken, tenantId, "scm:repository:connect",
                Map.of("resource_id", connectionId.toString()), correlationId);

        GitHubInstallationRecord install = tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () ->
                installationRepository.findById(tenantId, connectionId)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Installation not found")));
        if (install.installationStatus() != InstallationStatus.ACTIVE) {
            throw new IllegalStateException("Cannot connect repositories for installation in status " + install.installationStatus());
        }

        SourceControlConnector connector = connectorRegistry.requireConnector(install.provider());
        InstallationConnectionContext connCtx = toConnectionContext(install);
        List<RemoteRepositoryMetadata> remoteRepos = connector.listAccessibleRepositories(connCtx).stream()
                .filter(r -> externalRepositoryIds.contains(r.externalRepositoryId()))
                .toList();

        if (remoteRepos.isEmpty()) {
            throw new IllegalArgumentException("None of the selected repositories are accessible under this installation.");
        }

        List<RepositoryRecord> connected = new ArrayList<>();
        for (RemoteRepositoryMetadata remote : remoteRepos) {
            List<RemoteBranchMetadata> branches = connector.listBranches(connCtx, remote.owner(), remote.name());
            RepositoryRecord saved = tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
                RepositoryRecord repo = repositoryCatalogRepository.upsert(
                        tenantId, install.id(), install.provider(), remote,
                        RepositoryConnectionStatus.CONNECTED, actor.userId(), null);
                repositoryCatalogRepository.replaceBranches(tenantId, repo.id(), branches);
                outboxRepository.append(
                        tenantId,
                        "REPOSITORY",
                        repo.id(),
                        "RepositoryConnected",
                        correlationId,
                        Map.of(
                                "repositoryId", repo.id().toString(),
                                "installationId", install.id().toString(),
                                "provider", repo.provider().name(),
                                "fullName", repo.fullName(),
                                "defaultBranch", repo.defaultBranch(),
                                "isSample", repo.sample()
                        ));
                return repo;
            });
            connected.add(saved);
        }

        authorizationService.auditSuccess(
                tenantId, bearerToken, correlationId,
                "REPOSITORIES_CONNECTED", "INSTALLATION", install.id().toString(),
                Map.of("count", connected.size(), "provider", install.provider().name()));
        return connected;
    }

    public void disconnectInstallation(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            UUID connectionId,
            String correlationId) {
        authorizationService.authorize(actor, bearerToken, tenantId, "scm:installation:disconnect",
                Map.of("resource_id", connectionId.toString()), correlationId);

        GitHubInstallationRecord install = tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () ->
                installationRepository.findById(tenantId, connectionId)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Installation not found")));

        if (connectorRegistry.isSupported(install.provider())) {
            connectorRegistry.requireConnector(install.provider()).invalidateAuthentication(toConnectionContext(install));
        }

        tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            List<RepositoryRecord> repos = repositoryCatalogRepository.findByInstallationId(tenantId, connectionId);
            repositoryCatalogRepository.updateStatusForInstallation(
                    tenantId, connectionId, RepositoryConnectionStatus.DISCONNECTED,
                    "Installation disconnected by " + actor.userId());
            for (RepositoryRecord repo : repos) {
                if (repo.connectionStatus() != RepositoryConnectionStatus.DISCONNECTED) {
                    outboxRepository.append(
                            tenantId,
                            "REPOSITORY",
                            repo.id(),
                            "RepositoryDisconnected",
                            correlationId,
                            Map.of(
                                    "repositoryId", repo.id().toString(),
                                    "fullName", repo.fullName(),
                                    "reason", "INSTALLATION_DISCONNECTED"
                            ));
                }
            }
            installationRepository.updateStatus(tenantId, connectionId, InstallationStatus.DELETED);
            outboxRepository.append(
                    tenantId,
                    "INSTALLATION",
                    install.id(),
                    "GitHubInstallationDisconnected",
                    correlationId,
                    Map.of(
                            "installationId", install.id().toString(),
                            "provider", install.provider().name(),
                            "externalInstallationId", install.externalInstallationId(),
                            "accountLogin", install.accountLogin()
                    ));
            return null;
        });

        authorizationService.auditSuccess(
                tenantId, bearerToken, correlationId,
                "SCM_INSTALLATION_DISCONNECTED", "INSTALLATION", connectionId.toString(),
                Map.of("provider", install.provider().name(), "accountLogin", install.accountLogin()));
    }

    public PagedResponse<RepositoryRecord> listRepositories(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            String search,
            ConnectorProvider provider,
            RepositoryConnectionStatus status,
            Boolean sample,
            int page,
            int size,
            String correlationId) {
        authorizationService.authorize(actor, bearerToken, tenantId, "scm:repository:read", Map.of(), correlationId);

        return tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            List<RepositoryRecord> items = repositoryCatalogRepository.findAll(
                    tenantId, search, provider, status, sample, page, size);
            long total = repositoryCatalogRepository.countAll(tenantId, search, provider, status, sample);
            return PagedResponse.of(items, page, size, total);
        });
    }

    public RepositoryDetailResponse getRepositoryDetail(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            UUID repositoryId,
            String correlationId) {
        RepositoryAndInstall pair = loadRepoAndInstall(tenantId, actor.userId(), repositoryId);
        authorizationService.authorize(actor, bearerToken, tenantId, "scm:repository:read",
                buildRepoResourceAttrs(pair.repo()), correlationId);

        List<RepositoryBranchRecord> branches = tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () ->
                repositoryCatalogRepository.findBranches(tenantId, repositoryId));

        List<RemoteCommitMetadata> recentCommits = List.of();
        if (pair.repo().connectionStatus() == RepositoryConnectionStatus.CONNECTED
                && pair.install().installationStatus() == InstallationStatus.ACTIVE) {
            try {
                SourceControlConnector connector = connectorRegistry.requireConnector(pair.repo().provider());
                recentCommits = connector.listCommits(
                        toConnectionContext(pair.install()),
                        pair.repo().owner(),
                        pair.repo().name(),
                        pair.repo().defaultBranch(),
                        10);
            } catch (Exception ignored) {
                // Keep detail view functional if remote provider is temporarily unreachable
            }
        }
        return new RepositoryDetailResponse(pair.repo(), branches, recentCommits);
    }

    public List<RepositoryBranchRecord> listBranches(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            UUID repositoryId,
            String correlationId) {
        RepositoryAndInstall pair = loadRepoAndInstall(tenantId, actor.userId(), repositoryId);
        authorizationService.authorize(actor, bearerToken, tenantId, "scm:repository:read",
                buildRepoResourceAttrs(pair.repo()), correlationId);
        return tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () ->
                repositoryCatalogRepository.findBranches(tenantId, repositoryId));
    }

    public List<RemoteCommitMetadata> listCommits(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            UUID repositoryId,
            String branch,
            int limit,
            String correlationId) {
        RepositoryAndInstall pair = loadRepoAndInstall(tenantId, actor.userId(), repositoryId);
        authorizationService.authorize(actor, bearerToken, tenantId, "scm:repository:read",
                buildRepoResourceAttrs(pair.repo()), correlationId);

        if (pair.install().installationStatus() != InstallationStatus.ACTIVE) {
            throw new IllegalStateException("Installation is not ACTIVE; commits cannot be fetched.");
        }
        SourceControlConnector connector = connectorRegistry.requireConnector(pair.repo().provider());
        return connector.listCommits(
                toConnectionContext(pair.install()),
                pair.repo().owner(),
                pair.repo().name(),
                branch != null && !branch.isBlank() ? branch : pair.repo().defaultBranch(),
                limit);
    }

    public RepositoryRecord syncRepository(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            UUID repositoryId,
            String correlationId) {
        RepositoryAndInstall pair = loadRepoAndInstall(tenantId, actor.userId(), repositoryId);
        authorizationService.authorize(actor, bearerToken, tenantId, "scm:repository:sync",
                buildRepoResourceAttrs(pair.repo()), correlationId);

        if (!pair.repo().connectionStatus().canTransitionTo(RepositoryConnectionStatus.SYNCING)) {
            throw new IllegalStateException(
                    "Cannot synchronize repository in status " + pair.repo().connectionStatus());
        }
        if (pair.install().installationStatus() != InstallationStatus.ACTIVE) {
            throw new IllegalStateException(
                    "Cannot synchronize repository while installation is " + pair.install().installationStatus());
        }

        tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            repositoryCatalogRepository.updateStatus(tenantId, repositoryId, RepositoryConnectionStatus.SYNCING, null);
            return null;
        });

        SourceControlConnector connector = connectorRegistry.requireConnector(pair.repo().provider());
        InstallationConnectionContext connCtx = toConnectionContext(pair.install());
        try {
            RemoteRepositoryMetadata remote = connector.getRepositoryMetadata(
                    connCtx, pair.repo().owner(), pair.repo().name());
            List<RemoteBranchMetadata> branches = connector.listBranches(
                    connCtx, pair.repo().owner(), pair.repo().name());

            RepositoryRecord synced = tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
                RepositoryRecord updated = repositoryCatalogRepository.updateAfterSync(tenantId, repositoryId, remote)
                        .orElseThrow();
                repositoryCatalogRepository.replaceBranches(tenantId, repositoryId, branches);
                outboxRepository.append(
                        tenantId,
                        "REPOSITORY",
                        updated.id(),
                        "RepositoryUpdated",
                        correlationId,
                        Map.of(
                                "repositoryId", updated.id().toString(),
                                "fullName", updated.fullName(),
                                "defaultBranch", updated.defaultBranch(),
                                "branchCount", branches.size(),
                                "syncTrigger", "MANUAL"
                        ));
                return updated;
            });

            authorizationService.auditSuccess(
                    tenantId, bearerToken, correlationId,
                    "REPOSITORY_SYNCHRONIZED", "REPOSITORY", synced.id().toString(),
                    Map.of("fullName", synced.fullName(), "branchCount", branches.size()));
            return synced;
        } catch (ConnectorAccessRevokedException | ConnectorNotFoundException ex) {
            tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
                repositoryCatalogRepository.updateStatus(
                        tenantId, repositoryId, RepositoryConnectionStatus.ACCESS_REVOKED, ex.getMessage());
                return null;
            });
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Repository access revoked or removed at source-control provider: " + ex.getMessage(), ex);
        } catch (Exception ex) {
            tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
                repositoryCatalogRepository.updateStatus(
                        tenantId, repositoryId, RepositoryConnectionStatus.ERROR, ex.getMessage());
                return null;
            });
            throw ex;
        }
    }

    public void disconnectRepository(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            UUID repositoryId,
            String correlationId) {
        RepositoryAndInstall pair = loadRepoAndInstall(tenantId, actor.userId(), repositoryId);
        authorizationService.authorize(actor, bearerToken, tenantId, "scm:repository:disconnect",
                buildRepoResourceAttrs(pair.repo()), correlationId);

        if (!pair.repo().connectionStatus().canTransitionTo(RepositoryConnectionStatus.DISCONNECTED)) {
            throw new IllegalStateException(
                    "Illegal transition from " + pair.repo().connectionStatus() + " to DISCONNECTED");
        }

        tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            repositoryCatalogRepository.updateStatus(
                    tenantId, repositoryId, RepositoryConnectionStatus.DISCONNECTED,
                    "Disconnected by " + actor.userId());
            outboxRepository.append(
                    tenantId,
                    "REPOSITORY",
                    repositoryId,
                    "RepositoryDisconnected",
                    correlationId,
                    Map.of(
                            "repositoryId", repositoryId.toString(),
                            "fullName", pair.repo().fullName(),
                            "reason", "USER_DISCONNECTED"
                    ));
            return null;
        });

        authorizationService.auditSuccess(
                tenantId, bearerToken, correlationId,
                "REPOSITORY_DISCONNECTED", "REPOSITORY", repositoryId.toString(),
                Map.of("fullName", pair.repo().fullName()));
    }

    private GitHubInstallationRecord connectAndDiscoverInstallation(
            ActorPrincipal actor,
            String bearerToken,
            UUID tenantId,
            ConnectorProvider provider,
            long externalInstallationId,
            String apiBaseUrl,
            boolean autoConnectRepositories,
            String correlationId) {

        Boolean claimedByOther = tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () ->
                installationRepository.isClaimedByOtherTenant(provider, externalInstallationId, tenantId));
        if (Boolean.TRUE.equals(claimedByOther)) {
            throw new IllegalStateException(
                    "External installation " + externalInstallationId + " is already connected to another tenant.");
        }

        SourceControlConnector connector = connectorRegistry.requireConnector(provider);
        InstallationConnectionContext tempCtx = new InstallationConnectionContext(
                tenantId, null, provider, externalInstallationId, apiBaseUrl);

        connector.authenticateInstallation(tempCtx);
        InstallationMetadata metadata = connector.getInstallationMetadata(tempCtx);
        List<RemoteRepositoryMetadata> remoteRepos = autoConnectRepositories
                ? connector.listAccessibleRepositories(tempCtx)
                : List.of();

        InstallationStatus status = metadata.suspended() ? InstallationStatus.SUSPENDED : InstallationStatus.ACTIVE;

        GitHubInstallationRecord saved = tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
            GitHubInstallationRecord install = installationRepository.upsert(
                    tenantId,
                    provider,
                    metadata.externalInstallationId(),
                    metadata.accountLogin(),
                    metadata.accountType(),
                    apiBaseUrl,
                    metadata.repositorySelection(),
                    metadata.permissions(),
                    status,
                    actor.userId());

            outboxRepository.append(
                    tenantId,
                    "INSTALLATION",
                    install.id(),
                    "GitHubInstallationConnected",
                    correlationId,
                    Map.of(
                            "installationId", install.id().toString(),
                            "provider", install.provider().name(),
                            "externalInstallationId", install.externalInstallationId(),
                            "accountLogin", install.accountLogin(),
                            "status", install.installationStatus().name()
                    ));
            return install;
        });

        if (autoConnectRepositories && !remoteRepos.isEmpty() && status == InstallationStatus.ACTIVE) {
            InstallationConnectionContext installCtx = toConnectionContext(saved);
            for (RemoteRepositoryMetadata remote : remoteRepos) {
                List<RemoteBranchMetadata> branches = connector.listBranches(installCtx, remote.owner(), remote.name());
                tenantJdbcExecutor.executeInTenant(tenantId, actor.userId(), () -> {
                    RepositoryRecord repo = repositoryCatalogRepository.upsert(
                            tenantId, saved.id(), provider, remote,
                            RepositoryConnectionStatus.CONNECTED, actor.userId(), null);
                    repositoryCatalogRepository.replaceBranches(tenantId, repo.id(), branches);
                    outboxRepository.append(
                            tenantId,
                            "REPOSITORY",
                            repo.id(),
                            "RepositoryConnected",
                            correlationId,
                            Map.of(
                                    "repositoryId", repo.id().toString(),
                                    "installationId", saved.id().toString(),
                                    "provider", repo.provider().name(),
                                    "fullName", repo.fullName(),
                                    "defaultBranch", repo.defaultBranch(),
                                    "isSample", repo.sample()
                            ));
                    return null;
                });
            }
        }

        authorizationService.auditSuccess(
                tenantId, bearerToken, correlationId,
                "SCM_INSTALLATION_CONNECTED", "INSTALLATION", saved.id().toString(),
                Map.of(
                        "provider", saved.provider().name(),
                        "externalInstallationId", saved.externalInstallationId(),
                        "accountLogin", saved.accountLogin(),
                        "autoConnectedRepos", remoteRepos.size()
                ));
        return saved;
    }

    private RepositoryAndInstall loadRepoAndInstall(UUID tenantId, String userId, UUID repositoryId) {
        return tenantJdbcExecutor.executeInTenant(tenantId, userId, () -> {
            RepositoryRecord repo = repositoryCatalogRepository.findById(tenantId, repositoryId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Repository not found"));
            GitHubInstallationRecord install = installationRepository.findById(tenantId, repo.installationId())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Installation not found"));
            return new RepositoryAndInstall(repo, install);
        });
    }

    private InstallationConnectionContext toConnectionContext(GitHubInstallationRecord install) {
        return new InstallationConnectionContext(
                install.tenantId(),
                install.id(),
                install.provider(),
                install.externalInstallationId(),
                install.apiBaseUrl());
    }

    private long requirePositiveInstallationId(Long externalInstallationId) {
        if (externalInstallationId == null || externalInstallationId <= 0) {
            throw new IllegalArgumentException("externalInstallationId must be a positive integer for GitHub connections.");
        }
        return externalInstallationId;
    }

    private String resolveApiBaseUrl(String requested) {
        String resolved = (requested == null || requested.isBlank())
                ? gitHubProperties.apiBaseUrl()
                : requested.trim();
        if (!resolved.startsWith("https://") && !resolved.startsWith("http://localhost")
                && !resolved.startsWith("http://127.0.0.1")) {
            throw new IllegalArgumentException("GitHub API base URL must use HTTPS (or localhost for local/test use).");
        }
        return resolved.endsWith("/") ? resolved.substring(0, resolved.length() - 1) : resolved;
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

    private record RepositoryAndInstall(RepositoryRecord repo, GitHubInstallationRecord install) {
    }
}