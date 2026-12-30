package dev.terraprime.codeintel.connector.model;

import dev.terraprime.codeintel.domain.RepositoryVisibility;

public record RemoteRepositoryMetadata(
        long externalRepositoryId,
        String owner,
        String name,
        String fullName,
        String description,
        String defaultBranch,
        RepositoryVisibility visibility,
        boolean archived,
        String htmlUrl,
        boolean sample
) {
}