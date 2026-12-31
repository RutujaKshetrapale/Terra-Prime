package dev.terraprime.codeintel.extraction.model;

import java.util.List;
import java.util.UUID;

public record RepositoryExtractionResult(
        UUID repositoryId,
        String commitSha,
        int filesEvaluated,
        int filesScanned,
        int filesSkipped,
        int filesDeleted,
        int filesUnsupported,
        int filesFailed,
        List<FileExtractionResult> fileResults,
        List<ExtractionWarning> warnings
) {
}
