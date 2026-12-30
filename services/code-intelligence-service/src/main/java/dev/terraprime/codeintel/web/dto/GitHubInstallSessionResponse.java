package dev.terraprime.codeintel.web.dto;

import java.time.Instant;
import java.util.Map;

public record GitHubInstallSessionResponse(
        String installUrl,
        String state,
        Instant expiresAt,
        String callbackUrl,
        String appSlug,
        Map<String, String> requiredPermissions
) {
}