package dev.terraprime.codeintel.webhook;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.terraprime.codeintel.config.GitHubAppProperties;
import dev.terraprime.codeintel.connector.ConnectorProvider;
import dev.terraprime.codeintel.connector.github.GitHubAppAuthenticator;
import dev.terraprime.codeintel.connector.model.RemoteRepositoryMetadata;
import dev.terraprime.codeintel.domain.InstallationStatus;
import dev.terraprime.codeintel.domain.RepositoryConnectionStatus;
import dev.terraprime.codeintel.domain.RepositoryRecord;
import dev.terraprime.codeintel.domain.RepositoryScanJobRecord;
import dev.terraprime.codeintel.domain.RepositoryVisibility;
import dev.terraprime.codeintel.domain.ScanType;
import dev.terraprime.codeintel.domain.WebhookProcessingStatus;
import dev.terraprime.codeintel.repository.CodeIntelOutboxRepository;
import dev.terraprime.codeintel.repository.GitHubInstallationRepository;
import dev.terraprime.codeintel.repository.RepositoryCatalogRepository;
import dev.terraprime.codeintel.repository.RepositoryScanJobRepository;
import dev.terraprime.codeintel.repository.WebhookDeliveryRepository;
import dev.terraprime.codeintel.security.WebhookTenantExecutor;
import dev.terraprime.codeintel.web.dto.WebhookAckResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Verifies GitHub webhook HMAC-SHA256 signatures, enforces replay/duplicate protection via
 * {@code code_intel.webhook_deliveries}, resolves tenant ownership solely from persisted
 * installation mappings, and durably persists domain changes + scan jobs + outbox events
 * before acknowledging valid deliveries.
 */
@Service
public class GitHubWebhookService {

    private static final Logger log = LoggerFactory.getLogger(GitHubWebhookService.class);
    private static final String ZERO_SHA = "0000000000000000000000000000000000000000";
    private static final Set<String> SUPPORTED_EVENTS = Set.of(
            "ping",
            "installation",
            "installation_repositories",
            "repository",
            "push",
            "pull_request"
    );

    private final GitHubAppProperties properties;
    private final WebhookSignatureVerifier signatureVerifier;
    private final ObjectMapper objectMapper;
    private final WebhookTenantExecutor webhookTenantExecutor;
    private final WebhookDeliveryRepository deliveryRepository;
    private final GitHubInstallationRepository installationRepository;
    private final RepositoryCatalogRepository repositoryCatalogRepository;
    private final RepositoryScanJobRepository scanJobRepository;
    private final CodeIntelOutboxRepository outboxRepository;
    private final GitHubAppAuthenticator authenticator;

    public GitHubWebhookService(
            GitHubAppProperties properties,
            WebhookSignatureVerifier signatureVerifier,
            ObjectMapper objectMapper,
            WebhookTenantExecutor webhookTenantExecutor,
            WebhookDeliveryRepository deliveryRepository,
            GitHubInstallationRepository installationRepository,
            RepositoryCatalogRepository repositoryCatalogRepository,
            RepositoryScanJobRepository scanJobRepository,
            CodeIntelOutboxRepository outboxRepository,
            GitHubAppAuthenticator authenticator) {
        this.properties = properties;
        this.signatureVerifier = signatureVerifier;
        this.objectMapper = objectMapper;
        this.webhookTenantExecutor = webhookTenantExecutor;
        this.deliveryRepository = deliveryRepository;
        this.installationRepository = installationRepository;
        this.repositoryCatalogRepository = repositoryCatalogRepository;
        this.scanJobRepository = scanJobRepository;
        this.outboxRepository = outboxRepository;
        this.authenticator = authenticator;
    }

    public WebhookResult processWebhook(
            String eventType,
            String deliveryId,
            String signatureHeader,
            byte[] rawBody,
            String correlationId) {

        if (rawBody != null && rawBody.length > properties.maxWebhookBodyBytes()) {
            throw new WebhookException(HttpStatus.PAYLOAD_TOO_LARGE,
                    "Webhook payload exceeds maximum allowed size of " + properties.maxWebhookBodyBytes() + " bytes.");
        }
        if (signatureHeader == null || signatureHeader.isBlank()) {
            throw new WebhookException(HttpStatus.UNAUTHORIZED, "Missing X-Hub-Signature-256 header.");
        }
        if (!signatureVerifier.verifySignature(rawBody, signatureHeader)) {
            throw new WebhookException(HttpStatus.UNAUTHORIZED, "Invalid X-Hub-Signature-256 signature.");
        }
        if (eventType == null || eventType.isBlank() || eventType.length() > 80) {
            throw new WebhookException(HttpStatus.BAD_REQUEST, "Missing or invalid X-GitHub-Event header.");
        }
        if (deliveryId == null || deliveryId.isBlank() || deliveryId.length() > 128) {
            throw new WebhookException(HttpStatus.BAD_REQUEST, "Missing or invalid X-GitHub-Delivery header.");
        }
        if (rawBody == null || rawBody.length == 0) {
            throw new WebhookException(HttpStatus.BAD_REQUEST, "Webhook request body must not be empty.");
        }

        JsonNode payload;
        try {
            payload = objectMapper.readTree(rawBody);
            if (payload == null || !payload.isObject()) {
                throw new WebhookException(HttpStatus.BAD_REQUEST, "Webhook payload must be a JSON object.");
            }
        } catch (WebhookException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new WebhookException(HttpStatus.BAD_REQUEST, "Malformed JSON webhook payload.");
        }

        String normalizedEvent = eventType.trim().toLowerCase();
        String normalizedDeliveryId = deliveryId.trim();
        String action = textOrNull(payload.path("action"));
        Long externalInstallationId = payload.path("installation").hasNonNull("id")
                ? payload.path("installation").path("id").asLong()
                : null;
        String payloadSha256 = signatureVerifier.computePayloadSha256Hex(rawBody);

        // Atomic durable deduplication check
        boolean isNewDelivery = Boolean.TRUE.equals(webhookTenantExecutor.executeInWebhookIngestion(() ->
                deliveryRepository.tryRecordDelivery(
                        normalizedDeliveryId,
                        ConnectorProvider.GITHUB.name(),
                        normalizedEvent,
                        action,
                        externalInstallationId,
                        payloadSha256)));

        if (!isNewDelivery) {
            return new WebhookResult(
                    HttpStatus.OK,
                    new WebhookAckResponse(normalizedDeliveryId, normalizedEvent, "DUPLICATE_IGNORED",
                            "Delivery already processed; no duplicate action taken."));
        }

        if ("ping".equals(normalizedEvent)) {
            webhookTenantExecutor.executeInWebhookIngestion(() -> {
                deliveryRepository.updateDeliveryStatus(normalizedDeliveryId, null, WebhookProcessingStatus.PROCESSED, null);
                return null;
            });
            return new WebhookResult(
                    HttpStatus.OK,
                    new WebhookAckResponse(normalizedDeliveryId, normalizedEvent, "PROCESSED", "Ping acknowledged."));
        }

        if (!SUPPORTED_EVENTS.contains(normalizedEvent)) {
            webhookTenantExecutor.executeInWebhookIngestion(() -> {
                deliveryRepository.updateDeliveryStatus(
                        normalizedDeliveryId, null, WebhookProcessingStatus.IGNORED_UNSUPPORTED,
                        "Unsupported event type: " + normalizedEvent);
                return null;
            });
            return new WebhookResult(
                    HttpStatus.ACCEPTED,
                    new WebhookAckResponse(normalizedDeliveryId, normalizedEvent, "IGNORED_UNSUPPORTED",
                            "Event type recorded and safely ignored."));
        }

        if (externalInstallationId == null || externalInstallationId <= 0) {
            webhookTenantExecutor.executeInWebhookIngestion(() -> {
                deliveryRepository.updateDeliveryStatus(
                        normalizedDeliveryId, null, WebhookProcessingStatus.IGNORED_UNKNOWN_INSTALLATION,
                        "Missing installation.id in payload");
                return null;
            });
            return new WebhookResult(
                    HttpStatus.ACCEPTED,
                    new WebhookAckResponse(normalizedDeliveryId, normalizedEvent, "IGNORED_UNKNOWN_INSTALLATION",
                            "No installation identifier present."));
        }

        Optional<GitHubInstallationRepository.InstallationRouting> routingOpt = webhookTenantExecutor.executeInWebhookIngestion(() ->
                installationRepository.resolveRouting(ConnectorProvider.GITHUB, externalInstallationId));

        if (routingOpt.isEmpty()) {
            webhookTenantExecutor.executeInWebhookIngestion(() -> {
                deliveryRepository.updateDeliveryStatus(
                        normalizedDeliveryId, null, WebhookProcessingStatus.IGNORED_UNKNOWN_INSTALLATION,
                        "No tenant installation mapped for external installation " + externalInstallationId);
                return null;
            });
            return new WebhookResult(
                    HttpStatus.ACCEPTED,
                    new WebhookAckResponse(normalizedDeliveryId, normalizedEvent, "IGNORED_UNKNOWN_INSTALLATION",
                            "Installation not associated with any TERRA PRIME tenant."));
        }

        GitHubInstallationRepository.InstallationRouting routing = routingOpt.get();
        String resolvedCorrelation = (correlationId == null || correlationId.isBlank())
                ? normalizedDeliveryId
                : correlationId;

        try {
            String message = webhookTenantExecutor.executeInResolvedTenant(
                    routing.tenantId(),
                    "github-webhook",
                    () -> handleResolvedEvent(
                            routing,
                            normalizedEvent,
                            action,
                            normalizedDeliveryId,
                            payload,
                            resolvedCorrelation));
            return new WebhookResult(
                    HttpStatus.ACCEPTED,
                    new WebhookAckResponse(normalizedDeliveryId, normalizedEvent, "PROCESSED", message));
        } catch (Exception ex) {
            log.warn("Failed processing GitHub webhook delivery {} ({}): {}",
                    normalizedDeliveryId, normalizedEvent, ex.getMessage());
            webhookTenantExecutor.executeInWebhookIngestion(() -> {
                deliveryRepository.updateDeliveryStatus(
                        normalizedDeliveryId, routing.tenantId(), WebhookProcessingStatus.FAILED, ex.getMessage());
                return null;
            });
            throw new WebhookException(HttpStatus.INTERNAL_SERVER_ERROR,
                    "Failed to durably process webhook delivery.");
        }
    }

    private String handleResolvedEvent(
            GitHubInstallationRepository.InstallationRouting routing,
            String eventType,
            String action,
            String deliveryId,
            JsonNode payload,
            String correlationId) {

        UUID tenantId = routing.tenantId();
        UUID installationId = routing.installationId();
        String message;

        switch (eventType) {
            case "installation" -> message = handleInstallationEvent(routing, action, payload, correlationId);
            case "installation_repositories" -> message = handleInstallationRepositoriesEvent(routing, action, payload, correlationId);
            case "repository" -> message = handleRepositoryEvent(routing, action, payload, correlationId);
            case "push" -> message = handlePushEvent(routing, deliveryId, payload, correlationId);
            case "pull_request" -> message = handlePullRequestEvent(routing, action, deliveryId, payload, correlationId);
            default -> message = "Event safely ignored";
        }

        deliveryRepository.updateDeliveryStatus(deliveryId, tenantId, WebhookProcessingStatus.PROCESSED, null);
        return message;
    }

    private String handleInstallationEvent(
            GitHubInstallationRepository.InstallationRouting routing,
            String action,
            JsonNode payload,
            String correlationId) {
        UUID tenantId = routing.tenantId();
        UUID installationId = routing.installationId();
        long externalId = payload.path("installation").path("id").asLong();

        if ("deleted".equals(action)) {
            authenticator.invalidateInstallationToken(routing.apiBaseUrl(), externalId);
            List<RepositoryRecord> repos = repositoryCatalogRepository.findByInstallationId(tenantId, installationId);
            repositoryCatalogRepository.updateStatusForInstallation(
                    tenantId, installationId, RepositoryConnectionStatus.DISCONNECTED,
                    "GitHub App installation deleted");
            for (RepositoryRecord repo : repos) {
                if (repo.connectionStatus() != RepositoryConnectionStatus.DISCONNECTED) {
                    outboxRepository.append(
                            tenantId,
                            "REPOSITORY",
                            repo.id(),
                            "RepositoryDisconnected",
                            correlationId,
                            Map.of("repositoryId", repo.id().toString(), "fullName", repo.fullName(),
                                    "reason", "GITHUB_INSTALLATION_DELETED"));
                }
            }
            installationRepository.updateStatus(tenantId, installationId, InstallationStatus.DELETED);
            outboxRepository.append(
                    tenantId,
                    "INSTALLATION",
                    installationId,
                    "GitHubInstallationDisconnected",
                    correlationId,
                    Map.of("installationId", installationId.toString(), "externalInstallationId", externalId,
                            "reason", "deleted"));
            return "Installation deleted and connected repositories disconnected.";
        }

        if ("suspend".equals(action)) {
            authenticator.invalidateInstallationToken(routing.apiBaseUrl(), externalId);
            installationRepository.updateStatus(tenantId, installationId, InstallationStatus.SUSPENDED);
            repositoryCatalogRepository.updateStatusForInstallation(
                    tenantId, installationId, RepositoryConnectionStatus.ACCESS_REVOKED,
                    "GitHub App installation suspended");
            return "Installation suspended and repository access marked revoked.";
        }

        if ("unsuspend".equals(action)) {
            installationRepository.updateStatus(tenantId, installationId, InstallationStatus.ACTIVE);
            List<RepositoryRecord> repos = repositoryCatalogRepository.findByInstallationId(tenantId, installationId);
            for (RepositoryRecord repo : repos) {
                if (repo.connectionStatus() == RepositoryConnectionStatus.ACCESS_REVOKED) {
                    repositoryCatalogRepository.updateStatus(
                            tenantId, repo.id(), RepositoryConnectionStatus.CONNECTED, null);
                }
            }
            return "Installation unsuspended and repositories restored.";
        }

        if ("new_permissions_accepted".equals(action) || "created".equals(action)) {
            JsonNode installNode = payload.path("installation");
            String selection = installNode.path("repository_selection").asText("selected").toUpperCase();
            Map<String, String> perms = new LinkedHashMap<>();
            JsonNode permsNode = installNode.path("permissions");
            if (permsNode.isObject()) {
                permsNode.fields().forEachRemaining(e -> perms.put(e.getKey(), e.getValue().asText("")));
            }
            installationRepository.updatePermissionsAndSelection(
                    tenantId, installationId, "ALL".equals(selection) ? "ALL" : "SELECTED", perms);
            return "Installation permissions updated.";
        }

        return "Installation event (" + action + ") acknowledged.";
    }

    private String handleInstallationRepositoriesEvent(
            GitHubInstallationRepository.InstallationRouting routing,
            String action,
            JsonNode payload,
            String correlationId) {
        UUID tenantId = routing.tenantId();
        UUID installationId = routing.installationId();
        if (routing.installationStatus() == InstallationStatus.DELETED) {
            return "Ignored repository access change for deleted installation.";
        }

        if ("added".equals(action)) {
            JsonNode added = payload.path("repositories_added");
            int count = 0;
            if (added.isArray()) {
                for (JsonNode repoNode : added) {
                    RemoteRepositoryMetadata meta = parseWebhookRepoNode(repoNode);
                    RepositoryRecord saved = repositoryCatalogRepository.upsert(
                            tenantId, installationId, ConnectorProvider.GITHUB, meta,
                            RepositoryConnectionStatus.CONNECTED, "github-webhook", null);
                    outboxRepository.append(
                            tenantId,
                            "REPOSITORY",
                            saved.id(),
                            "RepositoryConnected",
                            correlationId,
                            Map.of(
                                    "repositoryId", saved.id().toString(),
                                    "installationId", installationId.toString(),
                                    "provider", ConnectorProvider.GITHUB.name(),
                                    "fullName", saved.fullName(),
                                    "defaultBranch", saved.defaultBranch()
                            ));
                    count++;
                }
            }
            return "Added " + count + " repositories from installation event.";
        }

        if ("removed".equals(action)) {
            JsonNode removed = payload.path("repositories_removed");
            int count = 0;
            if (removed.isArray()) {
                for (JsonNode repoNode : removed) {
                    long extRepoId = repoNode.path("id").asLong();
                    Optional<RepositoryRecord> repoOpt = repositoryCatalogRepository.findByExternalId(
                            tenantId, ConnectorProvider.GITHUB, extRepoId);
                    if (repoOpt.isPresent()) {
                        RepositoryRecord repo = repoOpt.get();
                        repositoryCatalogRepository.updateStatus(
                                tenantId, repo.id(), RepositoryConnectionStatus.ACCESS_REVOKED,
                                "Repository removed from GitHub App installation");
                        outboxRepository.append(
                                tenantId,
                                "REPOSITORY",
                                repo.id(),
                                "RepositoryDisconnected",
                                correlationId,
                                Map.of("repositoryId", repo.id().toString(), "fullName", repo.fullName(),
                                        "reason", "REMOVED_FROM_INSTALLATION"));
                        count++;
                    }
                }
            }
            return "Revoked access for " + count + " removed repositories.";
        }
        return "Installation repositories action (" + action + ") acknowledged.";
    }

    private String handleRepositoryEvent(
            GitHubInstallationRepository.InstallationRouting routing,
            String action,
            JsonNode payload,
            String correlationId) {
        UUID tenantId = routing.tenantId();
        JsonNode repoNode = payload.path("repository");
        long extRepoId = repoNode.path("id").asLong();
        Optional<RepositoryRecord> existingOpt = repositoryCatalogRepository.findByExternalId(
                tenantId, ConnectorProvider.GITHUB, extRepoId);
        if (existingOpt.isEmpty()) {
            return "Repository not connected in tenant; event ignored.";
        }
        RepositoryRecord existing = existingOpt.get();

        if ("deleted".equals(action)) {
            repositoryCatalogRepository.updateStatus(
                    tenantId, existing.id(), RepositoryConnectionStatus.ACCESS_REVOKED,
                    "Repository deleted on GitHub");
            outboxRepository.append(
                    tenantId,
                    "REPOSITORY",
                    existing.id(),
                    "RepositoryDisconnected",
                    correlationId,
                    Map.of("repositoryId", existing.id().toString(), "fullName", existing.fullName(),
                            "reason", "GITHUB_REPOSITORY_DELETED"));
            return "Repository marked ACCESS_REVOKED after GitHub deletion.";
        }

        RemoteRepositoryMetadata updatedMeta = parseWebhookRepoNode(repoNode);
        RepositoryRecord updated = repositoryCatalogRepository.updateAfterSync(tenantId, existing.id(), updatedMeta)
                .orElse(existing);
        outboxRepository.append(
                tenantId,
                "REPOSITORY",
                updated.id(),
                "RepositoryUpdated",
                correlationId,
                Map.of("repositoryId", updated.id().toString(), "fullName", updated.fullName(),
                        "archived", updated.archived(), "visibility", updated.visibility().name(),
                        "action", action != null ? action : "updated"));
        return "Repository metadata updated for action " + action + ".";
    }

    private String handlePushEvent(
            GitHubInstallationRepository.InstallationRouting routing,
            String deliveryId,
            JsonNode payload,
            String correlationId) {
        if (routing.installationStatus() != InstallationStatus.ACTIVE) {
            return "Push ignored because installation status is " + routing.installationStatus();
        }
        String ref = payload.path("ref").asText("");
        if (!ref.startsWith("refs/heads/")) {
            return "Non-branch push ref ignored: " + ref;
        }
        String branch = ref.substring("refs/heads/".length());
        String afterSha = payload.path("after").asText("");
        String beforeSha = payload.path("before").asText("");
        if (afterSha.isBlank() || ZERO_SHA.equals(afterSha)) {
            return "Branch deletion push ignored.";
        }

        long extRepoId = payload.path("repository").path("id").asLong();
        Optional<RepositoryRecord> repoOpt = repositoryCatalogRepository.findByExternalId(
                routing.tenantId(), ConnectorProvider.GITHUB, extRepoId);
        if (repoOpt.isEmpty()) {
            return "Push ignored because repository is not connected.";
        }
        RepositoryRecord repo = repoOpt.get();
        if (repo.connectionStatus() != RepositoryConnectionStatus.CONNECTED
                && repo.connectionStatus() != RepositoryConnectionStatus.SYNCING) {
            return "Push ignored because repository status is " + repo.connectionStatus();
        }

        Set<String> changedPaths = new LinkedHashSet<>();
        JsonNode commits = payload.path("commits");
        if (commits.isArray()) {
            for (JsonNode commit : commits) {
                collectPaths(commit.path("added"), changedPaths);
                collectPaths(commit.path("modified"), changedPaths);
                collectPaths(commit.path("removed"), changedPaths);
            }
        }
        List<Map<String, Object>> changedFiles = changedPaths.stream()
                .map(p -> Map.<String, Object>of("path", p, "status", "MODIFIED"))
                .toList();

        String effectiveBase = (beforeSha.isBlank() || ZERO_SHA.equals(beforeSha)) ? null : beforeSha;
        return queueWebhookScanJob(
                routing.tenantId(),
                repo,
                ScanType.INCREMENTAL,
                afterSha,
                effectiveBase,
                branch,
                null,
                changedFiles,
                deliveryId,
                correlationId);
    }

    private String handlePullRequestEvent(
            GitHubInstallationRepository.InstallationRouting routing,
            String action,
            String deliveryId,
            JsonNode payload,
            String correlationId) {
        if (routing.installationStatus() != InstallationStatus.ACTIVE) {
            return "Pull request ignored because installation status is " + routing.installationStatus();
        }
        if (!Set.of("opened", "synchronize", "reopened").contains(action)) {
            return "Pull request action '" + action + "' does not trigger a scan.";
        }

        long extRepoId = payload.path("repository").path("id").asLong();
        Optional<RepositoryRecord> repoOpt = repositoryCatalogRepository.findByExternalId(
                routing.tenantId(), ConnectorProvider.GITHUB, extRepoId);
        if (repoOpt.isEmpty()) {
            return "Pull request ignored because repository is not connected.";
        }
        RepositoryRecord repo = repoOpt.get();
        if (repo.connectionStatus() != RepositoryConnectionStatus.CONNECTED
                && repo.connectionStatus() != RepositoryConnectionStatus.SYNCING) {
            return "Pull request ignored because repository status is " + repo.connectionStatus();
        }

        JsonNode prNode = payload.path("pull_request");
        int prNumber = payload.path("number").asInt(prNode.path("number").asInt(0));
        String headSha = prNode.path("head").path("sha").asText("");
        String baseSha = prNode.path("base").path("sha").asText("");
        String headBranch = prNode.path("head").path("ref").asText(repo.defaultBranch());
        if (headSha.isBlank()) {
            return "Pull request missing head commit SHA.";
        }

        return queueWebhookScanJob(
                routing.tenantId(),
                repo,
                ScanType.INCREMENTAL,
                headSha,
                baseSha.isBlank() ? null : baseSha,
                headBranch,
                prNumber > 0 ? prNumber : null,
                List.of(),
                deliveryId,
                correlationId);
    }

    private String queueWebhookScanJob(
            UUID tenantId,
            RepositoryRecord repo,
            ScanType scanType,
            String requestedCommitSha,
            String baseCommitSha,
            String branch,
            Integer prNumber,
            List<Map<String, Object>> changedFiles,
            String deliveryId,
            String correlationId) {

        Optional<RepositoryScanJobRecord> existing = scanJobRepository.findActiveDuplicate(
                tenantId, repo.id(), scanType, requestedCommitSha, baseCommitSha);
        if (existing.isPresent()) {
            return "Active scan job " + existing.get().id() + " already queued for commit " + requestedCommitSha;
        }

        RepositoryScanJobRecord saved = scanJobRepository.insert(
                tenantId,
                repo.id(),
                scanType,
                "github-webhook",
                requestedCommitSha,
                baseCommitSha,
                branch,
                prNumber,
                changedFiles,
                "webhook:" + deliveryId,
                deliveryId,
                prNumber != null ? 3 : 5,
                3,
                correlationId);

        Map<String, Object> eventPayload = new LinkedHashMap<>();
        eventPayload.put("scanJobId", saved.id().toString());
        eventPayload.put("repositoryId", repo.id().toString());
        eventPayload.put("repositoryFullName", repo.fullName());
        eventPayload.put("provider", repo.provider().name());
        eventPayload.put("scanType", saved.scanType().name());
        eventPayload.put("branch", saved.branch());
        eventPayload.put("requestedCommitSha", saved.requestedCommitSha());
        if (saved.baseCommitSha() != null) {
            eventPayload.put("baseCommitSha", saved.baseCommitSha());
        }
        if (saved.prNumber() != null) {
            eventPayload.put("prNumber", saved.prNumber());
        }
        eventPayload.put("deliveryId", deliveryId);

        outboxRepository.append(
                tenantId,
                "SCAN_JOB",
                saved.id(),
                "RepositoryScanRequested",
                correlationId,
                eventPayload);

        return "Queued incremental scan job " + saved.id() + " for " + repo.fullName();
    }

    private static void collectPaths(JsonNode arrayNode, Set<String> sink) {
        if (arrayNode.isArray()) {
            for (JsonNode entry : arrayNode) {
                String path = entry.asText("");
                if (!path.isBlank()) {
                    sink.add(path);
                }
            }
        }
    }

    private static RemoteRepositoryMetadata parseWebhookRepoNode(JsonNode repoNode) {
        String fullName = repoNode.path("full_name").asText("");
        String name = repoNode.path("name").asText("");
        if (name.isBlank() && fullName.contains("/")) {
            name = fullName.substring(fullName.indexOf('/') + 1);
        }
        String owner = repoNode.path("owner").path("login").asText("");
        if (owner.isBlank() && fullName.contains("/")) {
            owner = fullName.substring(0, fullName.indexOf('/'));
        }
        boolean isPrivate = repoNode.path("private").asBoolean(true);
        String visibilityRaw = repoNode.path("visibility").asText(isPrivate ? "private" : "public");
        return new RemoteRepositoryMetadata(
                repoNode.path("id").asLong(),
                owner,
                name,
                fullName,
                repoNode.path("description").isNull() ? null : repoNode.path("description").asText(null),
                repoNode.path("default_branch").asText("main"),
                RepositoryVisibility.fromRemote(visibilityRaw, isPrivate),
                repoNode.path("archived").asBoolean(false),
                repoNode.path("html_url").asText(""),
                false);
    }

    private static String textOrNull(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        String val = node.asText("");
        return val.isBlank() ? null : val;
    }

    public record WebhookResult(HttpStatus status, WebhookAckResponse body) {
    }
}