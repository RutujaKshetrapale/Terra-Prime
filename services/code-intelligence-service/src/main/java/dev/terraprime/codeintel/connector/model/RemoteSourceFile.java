package dev.terraprime.codeintel.connector.model;

/**
 * Sanitized source file snapshot retrieved from a {@link dev.terraprime.codeintel.connector.SourceControlConnector}.
 */
public record RemoteSourceFile(
        String path,
        String blobSha,
        long sizeBytes,
        String content,
        boolean deleted
) {
}
