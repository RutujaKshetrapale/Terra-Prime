package dev.terraprime.codeintel.connector.model;

public record RemoteBranchMetadata(
        String name,
        String latestCommitSha,
        boolean isDefault
) {
}