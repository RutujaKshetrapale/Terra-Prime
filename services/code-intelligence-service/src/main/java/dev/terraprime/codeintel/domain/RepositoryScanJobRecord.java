package dev.terraprime.codeintel.domain;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record RepositoryScanJobRecord(
        UUID id,
        UUID tenantId,
        UUID repositoryId,
        ScanType scanType,
        String requestedBy,
        String requestedCommitSha,
        String baseCommitSha,
        String branch,
        Integer prNumber,
        List<Map<String, Object>> changedFiles,
        String idempotencyKey,
        String deliveryId,
        ScanJobStatus status,
        int priority,
        int attemptCount,
        int maxAttempts,
        String correlationId,
        Map<String, Object> preparationSummary,
        String failureReason,
        long version,
        Instant createdAt,
        Instant startedAt,
        Instant completedAt,
        Instant updatedAt
) {
}