package dev.terraprime.registry.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.registry")
public record RegistryInternalSyncProperties(
        String internalSyncToken
) {
    public RegistryInternalSyncProperties {
        if (internalSyncToken == null || internalSyncToken.isBlank()) {
            internalSyncToken = "local-dev-internal-sync-token-placeholder";
        }
    }
}
