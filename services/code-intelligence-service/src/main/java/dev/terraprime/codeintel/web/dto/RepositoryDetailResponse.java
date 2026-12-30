package dev.terraprime.codeintel.web.dto;

import dev.terraprime.codeintel.connector.model.RemoteCommitMetadata;
import dev.terraprime.codeintel.domain.RepositoryBranchRecord;
import dev.terraprime.codeintel.domain.RepositoryRecord;

import java.util.List;

public record RepositoryDetailResponse(
        RepositoryRecord repository,
        List<RepositoryBranchRecord> branches,
        List<RemoteCommitMetadata> recentCommits
) {
}