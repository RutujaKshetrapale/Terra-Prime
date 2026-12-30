package dev.terraprime.codeintel.connector.model;

import java.time.Instant;

public record RemoteCommitMetadata(
        String sha,
        String message,
        String authorName,
        String authorEmail,
        Instant committedAt,
        String parentSha
) {
}