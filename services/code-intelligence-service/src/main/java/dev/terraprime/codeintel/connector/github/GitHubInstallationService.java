package dev.terraprime.codeintel.connector.github;

import dev.terraprime.codeintel.config.GitHubAppProperties;
import dev.terraprime.codeintel.connector.ConnectorProvider;
import dev.terraprime.codeintel.repository.GitHubInstallationRepository;
import dev.terraprime.codeintel.web.dto.GitHubInstallSessionResponse;
import org.springframework.stereotype.Service;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Manages GitHub App installation session state nonces and least-privilege install URLs.
 */
@Service
public class GitHubInstallationService {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final GitHubAppProperties properties;
    private final GitHubInstallationRepository installationRepository;

    public GitHubInstallationService(
            GitHubAppProperties properties,
            GitHubInstallationRepository installationRepository) {
        this.properties = properties;
        this.installationRepository = installationRepository;
    }

    public GitHubInstallSessionResponse createInstallSession(
            UUID tenantId,
            String userId,
            String requestedApiBaseUrl,
            String requestedWebBaseUrl) {
        byte[] nonceBytes = new byte[24];
        SECURE_RANDOM.nextBytes(nonceBytes);
        String state = Base64.getUrlEncoder().withoutPadding().encodeToString(nonceBytes);
        Instant expiresAt = Instant.now().plusSeconds(properties.installStateTtlSeconds());

        String apiBaseUrl = normalizeUrl(requestedApiBaseUrl, properties.apiBaseUrl());
        String webBaseUrl = normalizeUrl(requestedWebBaseUrl, properties.webBaseUrl());

        installationRepository.createInstallState(
                state,
                tenantId,
                userId,
                ConnectorProvider.GITHUB,
                apiBaseUrl,
                expiresAt);

        String installUrl = webBaseUrl + "/apps/" + URLEncoder.encode(properties.appSlug(), StandardCharsets.UTF_8)
                + "/installations/new?state=" + URLEncoder.encode(state, StandardCharsets.UTF_8);

        Map<String, String> permissions = new LinkedHashMap<>();
        permissions.put("contents", "read");
        permissions.put("metadata", "read");
        permissions.put("pull_requests", "write");
        permissions.put("checks", "write");

        return new GitHubInstallSessionResponse(
                installUrl,
                state,
                expiresAt,
                properties.callbackUrl(),
                properties.appSlug(),
                permissions);
    }

    public GitHubInstallationRepository.InstallStateRecord verifyAndConsumeState(
            UUID tenantId,
            String state,
            String userId) {
        if (state == null || state.isBlank()) {
            throw new IllegalArgumentException("GitHub installation callback state parameter is required.");
        }
        return installationRepository.consumeInstallState(tenantId, state.trim(), userId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Invalid, expired, or already consumed GitHub installation state for this tenant and user."));
    }

    private static String normalizeUrl(String candidate, String fallback) {
        String resolved = (candidate == null || candidate.isBlank()) ? fallback : candidate.trim();
        if (!resolved.startsWith("https://") && !resolved.startsWith("http://localhost")
                && !resolved.startsWith("http://127.0.0.1")) {
            throw new IllegalArgumentException("Base URL must use HTTPS (or localhost for local development): " + resolved);
        }
        return resolved.endsWith("/") ? resolved.substring(0, resolved.length() - 1) : resolved;
    }
}