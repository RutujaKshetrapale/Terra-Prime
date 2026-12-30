package dev.terraprime.codeintel.connector.model;

public record RepositoryAccessCheck(
        boolean accessible,
        boolean accessRevoked,
        String reason,
        RemoteRepositoryMetadata repositoryMetadata
) {
}