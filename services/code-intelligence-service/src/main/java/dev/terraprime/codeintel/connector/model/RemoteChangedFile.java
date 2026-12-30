package dev.terraprime.codeintel.connector.model;

public record RemoteChangedFile(
        String path,
        String status,
        int additions,
        int deletions
) {
}