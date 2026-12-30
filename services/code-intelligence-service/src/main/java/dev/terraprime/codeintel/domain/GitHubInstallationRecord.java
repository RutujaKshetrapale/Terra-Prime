package dev.terraprime.codeintel.domain;

import dev.terraprime.codeintel.connector.ConnectorProvider;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record GitHubInstallationRecord(
        UUID id,
        UUID tenantId,
        ConnectorProvider provider,
        long externalInstallationId,
        String accountLogin,
        String accountType,
        String apiBaseUrl,
        String repositorySelection,
        Map<String, String> permissions,
        InstallationStatus installationStatus,
        String createdBy,
        Instant suspendedAt,
        Instant lastSyncedAt,
        long version,
        Instant createdAt,
        Instant updatedAt
) {
}