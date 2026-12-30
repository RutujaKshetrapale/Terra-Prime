package dev.terraprime.codeintel.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.codeintel.github")
public record GitHubAppProperties(
        long appId,
        String appSlug,
        String privateKeyPem,
        String privateKeySecretRef,
        String webhookSecret,
        String webhookSecretRef,
        String apiBaseUrl,
        String webBaseUrl,
        String callbackUrl,
        long tokenRefreshMarginSeconds,
        long maxWebhookBodyBytes,
        long installStateTtlSeconds
) {
    public GitHubAppProperties {
        if (appSlug == null || appSlug.isBlank()) {
            appSlug = "terra-prime-local";
        }
        if (apiBaseUrl == null || apiBaseUrl.isBlank()) {
            apiBaseUrl = "https://api.github.com";
        }
        if (webBaseUrl == null || webBaseUrl.isBlank()) {
            webBaseUrl = "https://github.com";
        }
        if (callbackUrl == null || callbackUrl.isBlank()) {
            callbackUrl = "http://localhost:5173/source-control/github/callback";
        }
        if (tokenRefreshMarginSeconds <= 0) {
            tokenRefreshMarginSeconds = 60;
        }
        if (maxWebhookBodyBytes <= 0) {
            maxWebhookBodyBytes = 5L * 1024 * 1024;
        }
        if (installStateTtlSeconds <= 0) {
            installStateTtlSeconds = 600;
        }
    }
}