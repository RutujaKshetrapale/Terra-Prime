package dev.terraprime.codeintel.web;

import dev.terraprime.codeintel.config.GitHubAppProperties;
import dev.terraprime.codeintel.connector.ConnectorProvider;
import dev.terraprime.codeintel.connector.model.RemoteCommitMetadata;
import dev.terraprime.codeintel.connector.model.RemoteRepositoryMetadata;
import dev.terraprime.codeintel.domain.GitHubInstallationRecord;
import dev.terraprime.codeintel.domain.RepositoryBranchRecord;
import dev.terraprime.codeintel.domain.RepositoryConnectionStatus;
import dev.terraprime.codeintel.domain.RepositoryRecord;
import dev.terraprime.codeintel.service.SourceControlService;
import dev.terraprime.codeintel.web.dto.ConnectInstallationRequest;
import dev.terraprime.codeintel.web.dto.ConnectRepositoriesRequest;
import dev.terraprime.codeintel.web.dto.CreateGitHubInstallSessionRequest;
import dev.terraprime.codeintel.web.dto.GitHubCallbackRequest;
import dev.terraprime.codeintel.web.dto.GitHubInstallSessionResponse;
import dev.terraprime.codeintel.web.dto.PagedResponse;
import dev.terraprime.codeintel.web.dto.RepositoryDetailResponse;
import dev.terraprime.common.security.KeycloakJwtAuthenticationConverter;
import dev.terraprime.common.web.CorrelationIdFilter;
import jakarta.validation.Valid;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.HashSet;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/repositories")
public class RepositoryController {

    private final SourceControlService sourceControlService;
    private final GitHubAppProperties gitHubProperties;

    public RepositoryController(
            SourceControlService sourceControlService,
            GitHubAppProperties gitHubProperties) {
        this.sourceControlService = sourceControlService;
        this.gitHubProperties = gitHubProperties;
    }

    @PostMapping("/connections/github/install-session")
    @ResponseStatus(HttpStatus.CREATED)
    public GitHubInstallSessionResponse createGitHubInstallSession(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @RequestBody(required = false) CreateGitHubInstallSessionRequest request) {
        return sourceControlService.createGitHubInstallSession(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                request,
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @GetMapping("/connections/github/callback")
    public ResponseEntity<Void> redirectGitHubCallback(
            @RequestParam(value = "installation_id", required = false) Long installationId,
            @RequestParam(value = "setup_action", required = false) String setupAction,
            @RequestParam(value = "state", required = false) String state) {
        UriComponentsBuilder uri = UriComponentsBuilder.fromUriString(gitHubProperties.callbackUrl());
        if (installationId != null) {
            uri.queryParam("installation_id", installationId);
        }
        if (setupAction != null && !setupAction.isBlank()) {
            uri.queryParam("setup_action", setupAction);
        }
        if (state != null && !state.isBlank()) {
            uri.queryParam("state", state);
        }
        return ResponseEntity.status(HttpStatus.FOUND)
                .header(HttpHeaders.LOCATION, uri.build(true).toUriString())
                .build();
    }

    @PostMapping("/connections/github/callback")
    @ResponseStatus(HttpStatus.CREATED)
    public GitHubInstallationRecord completeGitHubCallback(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @Valid @RequestBody GitHubCallbackRequest request) {
        return sourceControlService.completeGitHubCallback(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                request,
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @PostMapping("/connections/github")
    @ResponseStatus(HttpStatus.CREATED)
    public GitHubInstallationRecord connectInstallation(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @Valid @RequestBody ConnectInstallationRequest request) {
        return sourceControlService.connectInstallation(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                request,
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @GetMapping("/connections")
    public PagedResponse<GitHubInstallationRecord> listConnections(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return sourceControlService.listInstallations(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                TenantHeaderResolver.clampPage(page),
                TenantHeaderResolver.clampSize(size),
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @DeleteMapping("/connections/{connectionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void disconnectInstallation(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @PathVariable UUID connectionId) {
        sourceControlService.disconnectInstallation(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                connectionId,
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @GetMapping("/connections/{connectionId}/remote-repositories")
    public List<RemoteRepositoryMetadata> discoverRemoteRepositories(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @PathVariable UUID connectionId) {
        return sourceControlService.discoverRemoteRepositories(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                connectionId,
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @PostMapping("/connections/{connectionId}/repositories")
    @ResponseStatus(HttpStatus.CREATED)
    public List<RepositoryRecord> connectRepositories(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @PathVariable UUID connectionId,
            @Valid @RequestBody ConnectRepositoriesRequest request) {
        return sourceControlService.connectSelectedRepositories(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                connectionId,
                new HashSet<>(request.externalRepositoryIds()),
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @GetMapping
    public PagedResponse<RepositoryRecord> listRepositories(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) ConnectorProvider provider,
            @RequestParam(required = false) RepositoryConnectionStatus status,
            @RequestParam(required = false) Boolean sample,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return sourceControlService.listRepositories(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                search,
                provider,
                status,
                sample,
                TenantHeaderResolver.clampPage(page),
                TenantHeaderResolver.clampSize(size),
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @GetMapping("/{repositoryId}")
    public RepositoryDetailResponse getRepository(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @PathVariable UUID repositoryId) {
        return sourceControlService.getRepositoryDetail(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                repositoryId,
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @GetMapping("/{repositoryId}/branches")
    public List<RepositoryBranchRecord> listBranches(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @PathVariable UUID repositoryId) {
        return sourceControlService.listBranches(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                repositoryId,
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @GetMapping("/{repositoryId}/commits")
    public List<RemoteCommitMetadata> listCommits(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @PathVariable UUID repositoryId,
            @RequestParam(required = false) String branch,
            @RequestParam(defaultValue = "15") int limit) {
        return sourceControlService.listCommits(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                repositoryId,
                branch,
                limit,
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @PostMapping("/{repositoryId}/sync")
    public RepositoryRecord syncRepository(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @PathVariable UUID repositoryId) {
        return sourceControlService.syncRepository(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                repositoryId,
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }

    @DeleteMapping("/{repositoryId}/connection")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void disconnectRepository(
            Authentication authentication,
            @RequestHeader(value = "X-Tenant-Id", required = false) UUID headerTenantId,
            @RequestParam(value = "tenantId", required = false) UUID queryTenantId,
            @PathVariable UUID repositoryId) {
        sourceControlService.disconnectRepository(
                KeycloakJwtAuthenticationConverter.fromAuthentication(authentication),
                KeycloakJwtAuthenticationConverter.bearerTokenValue(authentication),
                TenantHeaderResolver.resolve(headerTenantId, queryTenantId),
                repositoryId,
                MDC.get(CorrelationIdFilter.MDC_CORRELATION_KEY));
    }
}