package dev.terraprime.codeintel.connector.model;

import dev.terraprime.codeintel.connector.ConnectorProvider;

import java.util.UUID;

public record InstallationConnectionContext(
        UUID tenantId,
        UUID installationId,
        ConnectorProvider provider,
        long externalInstallationId,
        String apiBaseUrl
) {
}