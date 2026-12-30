package dev.terraprime.codeintel.domain;

import dev.terraprime.codeintel.connector.ConnectorProvider;

import java.time.Instant;
import java.util.UUID;

public record RepositoryRecord(
        UUID id,
        UUID tenantId,
        UUID installationId,
        ConnectorProvider provider,
        long externalRepositoryId,
        String owner,
        String name,
        String fullName,
        String description,
        String defaultBranch,
        RepositoryVisibility visibility,
        boolean archived,
        String htmlUrl,
        boolean sample,
        Instant lastSyncedAt,
        RepositoryConnectionStatus connectionStatus,
        String lastError,
        String ownerUserId,
        UUID ownerTeamId,
        long version,
        Instant createdAt,
        Instant updatedAt
) {
}