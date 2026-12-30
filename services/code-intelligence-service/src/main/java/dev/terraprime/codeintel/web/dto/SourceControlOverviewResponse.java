package dev.terraprime.codeintel.web.dto;

import dev.terraprime.codeintel.domain.GitHubInstallationRecord;
import dev.terraprime.codeintel.domain.RepositoryRecord;
import dev.terraprime.codeintel.domain.RepositoryScanJobRecord;

import java.util.List;

public record SourceControlOverviewResponse(
        long totalInstallations,
        long activeInstallations,
        long totalRepositories,
        long connectedRepositories,
        long sampleRepositories,
        long activeScanJobs,
        boolean sampleConnectorEnabled,
        List<GitHubInstallationRecord> installations,
        List<RepositoryRecord> recentSynchronizations,
        List<RepositoryScanJobRecord> recentScanJobs
) {
}