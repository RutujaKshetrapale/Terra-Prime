package dev.terraprime.codeintel.connector.model;

import java.util.Map;

public record InstallationMetadata(
        long externalInstallationId,
        String accountLogin,
        String accountType,
        String repositorySelection,
        Map<String, String> permissions,
        boolean suspended
) {
}