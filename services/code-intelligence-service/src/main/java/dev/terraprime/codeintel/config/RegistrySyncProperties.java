package dev.terraprime.codeintel.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.codeintel.registry")
public record RegistrySyncProperties(
        boolean syncEnabled,
        String baseUrl,
        String internalSyncToken
) {
    public RegistrySyncProperties {
        if (baseUrl == null || baseUrl.isBlank()) {
            baseUrl = "http://localhost:8082";
        }
        if (internalSyncToken == null || internalSyncToken.isBlank()) {
            internalSyncToken = "local-dev-internal-sync-token-placeholder";
        }
    }
}
