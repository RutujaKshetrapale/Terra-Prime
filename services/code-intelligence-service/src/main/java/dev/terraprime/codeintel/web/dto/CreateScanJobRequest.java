package dev.terraprime.codeintel.web.dto;

import dev.terraprime.codeintel.domain.ScanType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.util.List;

public record CreateScanJobRequest(
        @NotNull ScanType scanType,
        String branch,
        String requestedCommitSha,
        String baseCommitSha,
        Integer prNumber,
        List<String> changedFilePaths,
        @Min(1) @Max(10) Integer priority
) {
}