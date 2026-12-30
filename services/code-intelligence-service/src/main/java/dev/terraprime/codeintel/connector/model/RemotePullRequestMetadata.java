package dev.terraprime.codeintel.connector.model;

public record RemotePullRequestMetadata(
        int number,
        String title,
        String state,
        String baseBranch,
        String headBranch,
        String baseCommitSha,
        String headCommitSha,
        String authorLogin
) {
}