package dev.terraprime.codeintel.domain;

import dev.terraprime.codeintel.extraction.model.FileParseStatus;
import dev.terraprime.codeintel.extraction.model.SourceLanguage;

import java.time.Instant;
import java.util.UUID;

public record ScanFileHashRecord(
        UUID id,
        UUID tenantId,
        UUID repositoryId,
        String filePath,
        SourceLanguage language,
        String contentSha256,
        String blobSha,
        String lastCommitSha,
        UUID lastScanJobId,
        FileParseStatus parseStatus,
        String extractedSummaryHash,
        Instant updatedAt
) {
}
