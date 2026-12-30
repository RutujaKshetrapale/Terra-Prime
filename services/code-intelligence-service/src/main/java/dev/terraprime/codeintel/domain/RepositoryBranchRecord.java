package dev.terraprime.codeintel.domain;

import java.time.Instant;
import java.util.UUID;

public record RepositoryBranchRecord(
        UUID id,
        UUID tenantId,
        UUID repositoryId,
        String name,
        String latestCommitSha,
        boolean isDefault,
        Instant updatedAt
) {
}