package dev.terraprime.codeintel.repository;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.terraprime.codeintel.domain.RepositoryScanJobRecord;
import dev.terraprime.codeintel.domain.ScanJobStatus;
import dev.terraprime.codeintel.domain.ScanType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Repository
public class RepositoryScanJobRepository {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final RowMapper<RepositoryScanJobRecord> rowMapper = this::mapRow;

    public RepositoryScanJobRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    public RepositoryScanJobRecord insert(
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
            int priority,
            int maxAttempts,
            String correlationId) {
        UUID id = UUID.randomUUID();
        String changedFilesJson;
        try {
            changedFilesJson = objectMapper.writeValueAsString(changedFiles != null ? changedFiles : List.of());
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize changedFiles", ex);
        }

        List<RepositoryScanJobRecord> rows = jdbcTemplate.query("""
                INSERT INTO code_intel.repository_scan_jobs (
                    id, tenant_id, repository_id, scan_type, requested_by,
                    requested_commit_sha, base_commit_sha, branch, pr_number,
                    changed_files, idempotency_key, delivery_id, status,
                    priority, attempt_count, max_attempts, correlation_id
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, 'QUEUED', ?, 0, ?, ?)
                RETURNING id, tenant_id, repository_id, scan_type, requested_by,
                          requested_commit_sha, base_commit_sha, branch, pr_number,
                          changed_files::text, idempotency_key, delivery_id, status,
                          priority, attempt_count, max_attempts, correlation_id,
                          preparation_summary::text, failure_reason, version,
                          created_at, started_at, completed_at, updated_at
                """,
                rowMapper,
                id,
                tenantId,
                repositoryId,
                scanType.name(),
                requestedBy,
                requestedCommitSha,
                baseCommitSha,
                branch,
                prNumber,
                changedFilesJson,
                idempotencyKey,
                deliveryId,
                priority,
                maxAttempts,
                correlationId);
        return rows.getFirst();
    }

    public Optional<RepositoryScanJobRecord> findById(UUID tenantId, UUID scanId) {
        List<RepositoryScanJobRecord> rows = jdbcTemplate.query("""
                SELECT id, tenant_id, repository_id, scan_type, requested_by,
                       requested_commit_sha, base_commit_sha, branch, pr_number,
                       changed_files::text, idempotency_key, delivery_id, status,
                       priority, attempt_count, max_attempts, correlation_id,
                       preparation_summary::text, failure_reason, version,
                       created_at, started_at, completed_at, updated_at
                FROM code_intel.repository_scan_jobs
                WHERE tenant_id = ? AND id = ?
                """, rowMapper, tenantId, scanId);
        return rows.stream().findFirst();
    }

    public Optional<RepositoryScanJobRecord> findByIdempotencyKey(UUID tenantId, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return Optional.empty();
        }
        List<RepositoryScanJobRecord> rows = jdbcTemplate.query("""
                SELECT id, tenant_id, repository_id, scan_type, requested_by,
                       requested_commit_sha, base_commit_sha, branch, pr_number,
                       changed_files::text, idempotency_key, delivery_id, status,
                       priority, attempt_count, max_attempts, correlation_id,
                       preparation_summary::text, failure_reason, version,
                       created_at, started_at, completed_at, updated_at
                FROM code_intel.repository_scan_jobs
                WHERE tenant_id = ? AND idempotency_key = ?
                """, rowMapper, tenantId, idempotencyKey);
        return rows.stream().findFirst();
    }

    public Optional<RepositoryScanJobRecord> findActiveDuplicate(
            UUID tenantId,
            UUID repositoryId,
            ScanType scanType,
            String requestedCommitSha,
            String baseCommitSha) {
        List<RepositoryScanJobRecord> rows = jdbcTemplate.query("""
                SELECT id, tenant_id, repository_id, scan_type, requested_by,
                       requested_commit_sha, base_commit_sha, branch, pr_number,
                       changed_files::text, idempotency_key, delivery_id, status,
                       priority, attempt_count, max_attempts, correlation_id,
                       preparation_summary::text, failure_reason, version,
                       created_at, started_at, completed_at, updated_at
                FROM code_intel.repository_scan_jobs
                WHERE tenant_id = ?
                  AND repository_id = ?
                  AND scan_type = ?
                  AND requested_commit_sha = ?
                  AND COALESCE(base_commit_sha, '') = COALESCE(?, '')
                  AND status IN ('QUEUED', 'RUNNING')
                LIMIT 1
                """, rowMapper, tenantId, repositoryId, scanType.name(), requestedCommitSha, baseCommitSha);
        return rows.stream().findFirst();
    }

    public List<RepositoryScanJobRecord> findByRepository(
            UUID tenantId,
            UUID repositoryId,
            ScanJobStatus status,
            int page,
            int size) {
        StringBuilder sql = new StringBuilder("""
                SELECT id, tenant_id, repository_id, scan_type, requested_by,
                       requested_commit_sha, base_commit_sha, branch, pr_number,
                       changed_files::text, idempotency_key, delivery_id, status,
                       priority, attempt_count, max_attempts, correlation_id,
                       preparation_summary::text, failure_reason, version,
                       created_at, started_at, completed_at, updated_at
                FROM code_intel.repository_scan_jobs
                WHERE tenant_id = ? AND repository_id = ?
                """);
        List<Object> params = new ArrayList<>();
        params.add(tenantId);
        params.add(repositoryId);
        if (status != null) {
            sql.append(" AND status = ?");
            params.add(status.name());
        }
        sql.append(" ORDER BY created_at DESC LIMIT ? OFFSET ?");
        params.add(size);
        params.add(page * size);
        return jdbcTemplate.query(sql.toString(), rowMapper, params.toArray());
    }

    public long countByRepository(UUID tenantId, UUID repositoryId, ScanJobStatus status) {
        StringBuilder sql = new StringBuilder(
                "SELECT COUNT(*) FROM code_intel.repository_scan_jobs WHERE tenant_id = ? AND repository_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(tenantId);
        params.add(repositoryId);
        if (status != null) {
            sql.append(" AND status = ?");
            params.add(status.name());
        }
        Long count = jdbcTemplate.queryForObject(sql.toString(), Long.class, params.toArray());
        return count != null ? count : 0L;
    }

    public List<RepositoryScanJobRecord> findAll(UUID tenantId, ScanJobStatus status, int page, int size) {
        StringBuilder sql = new StringBuilder("""
                SELECT id, tenant_id, repository_id, scan_type, requested_by,
                       requested_commit_sha, base_commit_sha, branch, pr_number,
                       changed_files::text, idempotency_key, delivery_id, status,
                       priority, attempt_count, max_attempts, correlation_id,
                       preparation_summary::text, failure_reason, version,
                       created_at, started_at, completed_at, updated_at
                FROM code_intel.repository_scan_jobs
                WHERE tenant_id = ?
                """);
        List<Object> params = new ArrayList<>();
        params.add(tenantId);
        if (status != null) {
            sql.append(" AND status = ?");
            params.add(status.name());
        }
        sql.append(" ORDER BY created_at DESC LIMIT ? OFFSET ?");
        params.add(size);
        params.add(page * size);
        return jdbcTemplate.query(sql.toString(), rowMapper, params.toArray());
    }

    public long countAll(UUID tenantId, ScanJobStatus status) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM code_intel.repository_scan_jobs WHERE tenant_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(tenantId);
        if (status != null) {
            sql.append(" AND status = ?");
            params.add(status.name());
        }
        Long count = jdbcTemplate.queryForObject(sql.toString(), Long.class, params.toArray());
        return count != null ? count : 0L;
    }

    public Optional<RepositoryScanJobRecord> transitionToRunning(UUID tenantId, UUID scanId) {
        List<RepositoryScanJobRecord> rows = jdbcTemplate.query("""
                UPDATE code_intel.repository_scan_jobs
                SET status = 'RUNNING',
                    attempt_count = attempt_count + 1,
                    started_at = COALESCE(started_at, now()),
                    failure_reason = NULL,
                    version = version + 1,
                    updated_at = now()
                WHERE tenant_id = ? AND id = ? AND status = 'QUEUED'
                RETURNING id, tenant_id, repository_id, scan_type, requested_by,
                          requested_commit_sha, base_commit_sha, branch, pr_number,
                          changed_files::text, idempotency_key, delivery_id, status,
                          priority, attempt_count, max_attempts, correlation_id,
                          preparation_summary::text, failure_reason, version,
                          created_at, started_at, completed_at, updated_at
                """, rowMapper, tenantId, scanId);
        return rows.stream().findFirst();
    }

    public Optional<RepositoryScanJobRecord> markCompleted(
            UUID tenantId,
            UUID scanId,
            Map<String, Object> summary) {
        return markCompletedWithStatus(tenantId, scanId, ScanJobStatus.COMPLETED, summary, null);
    }

    public Optional<RepositoryScanJobRecord> markCompletedWithStatus(
            UUID tenantId,
            UUID scanId,
            ScanJobStatus finalStatus,
            Map<String, Object> summary,
            String failureReason) {
        if (finalStatus != ScanJobStatus.COMPLETED && finalStatus != ScanJobStatus.PARTIAL_FAILURE) {
            throw new IllegalArgumentException("Expected COMPLETED or PARTIAL_FAILURE, got " + finalStatus);
        }
        String summaryJson;
        try {
            summaryJson = objectMapper.writeValueAsString(summary != null ? summary : Map.of());
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize preparation summary", ex);
        }
        List<RepositoryScanJobRecord> rows = jdbcTemplate.query("""
                UPDATE code_intel.repository_scan_jobs
                SET status = ?,
                    preparation_summary = ?::jsonb,
                    failure_reason = ?,
                    completed_at = now(),
                    version = version + 1,
                    updated_at = now()
                WHERE tenant_id = ? AND id = ? AND status = 'RUNNING'
                RETURNING id, tenant_id, repository_id, scan_type, requested_by,
                          requested_commit_sha, base_commit_sha, branch, pr_number,
                          changed_files::text, idempotency_key, delivery_id, status,
                          priority, attempt_count, max_attempts, correlation_id,
                          preparation_summary::text, failure_reason, version,
                          created_at, started_at, completed_at, updated_at
                """, rowMapper, finalStatus.name(), summaryJson, failureReason, tenantId, scanId);
        return rows.stream().findFirst();
    }

    public Optional<RepositoryScanJobRecord> markFailedOrRequeue(
            UUID tenantId,
            UUID scanId,
            String failureReason,
            boolean requeue) {
        String targetStatus = requeue ? "QUEUED" : "FAILED";
        List<RepositoryScanJobRecord> rows = jdbcTemplate.query("""
                UPDATE code_intel.repository_scan_jobs
                SET status = ?,
                    failure_reason = ?,
                    completed_at = CASE WHEN ? = 'FAILED' THEN now() ELSE NULL END,
                    version = version + 1,
                    updated_at = now()
                WHERE tenant_id = ? AND id = ? AND status IN ('QUEUED', 'RUNNING')
                RETURNING id, tenant_id, repository_id, scan_type, requested_by,
                          requested_commit_sha, base_commit_sha, branch, pr_number,
                          changed_files::text, idempotency_key, delivery_id, status,
                          priority, attempt_count, max_attempts, correlation_id,
                          preparation_summary::text, failure_reason, version,
                          created_at, started_at, completed_at, updated_at
                """, rowMapper, targetStatus, failureReason, targetStatus, tenantId, scanId);
        return rows.stream().findFirst();
    }

    public Optional<RepositoryScanJobRecord> retryFailed(UUID tenantId, UUID scanId) {
        List<RepositoryScanJobRecord> rows = jdbcTemplate.query("""
                UPDATE code_intel.repository_scan_jobs
                SET status = 'QUEUED',
                    failure_reason = NULL,
                    completed_at = NULL,
                    version = version + 1,
                    updated_at = now()
                WHERE tenant_id = ? AND id = ? AND status IN ('FAILED', 'PARTIAL_FAILURE') AND attempt_count < max_attempts
                RETURNING id, tenant_id, repository_id, scan_type, requested_by,
                          requested_commit_sha, base_commit_sha, branch, pr_number,
                          changed_files::text, idempotency_key, delivery_id, status,
                          priority, attempt_count, max_attempts, correlation_id,
                          preparation_summary::text, failure_reason, version,
                          created_at, started_at, completed_at, updated_at
                """, rowMapper, tenantId, scanId);
        return rows.stream().findFirst();
    }

    public Optional<RepositoryScanJobRecord> markCancelled(UUID tenantId, UUID scanId, String reason) {
        List<RepositoryScanJobRecord> rows = jdbcTemplate.query("""
                UPDATE code_intel.repository_scan_jobs
                SET status = 'CANCELLED',
                    failure_reason = ?,
                    completed_at = now(),
                    version = version + 1,
                    updated_at = now()
                WHERE tenant_id = ? AND id = ? AND status IN ('QUEUED', 'RUNNING')
                RETURNING id, tenant_id, repository_id, scan_type, requested_by,
                          requested_commit_sha, base_commit_sha, branch, pr_number,
                          changed_files::text, idempotency_key, delivery_id, status,
                          priority, attempt_count, max_attempts, correlation_id,
                          preparation_summary::text, failure_reason, version,
                          created_at, started_at, completed_at, updated_at
                """, rowMapper, reason, tenantId, scanId);
        return rows.stream().findFirst();
    }

    private RepositoryScanJobRecord mapRow(ResultSet rs, int rowNum) throws SQLException {
        List<Map<String, Object>> changedFiles = List.of();
        String filesRaw = rs.getString("changed_files");
        if (filesRaw != null && !filesRaw.isBlank()) {
            try {
                changedFiles = objectMapper.readValue(filesRaw, new TypeReference<>() {});
            } catch (Exception ignored) {
                changedFiles = List.of();
            }
        }
        Map<String, Object> summary = Map.of();
        String summaryRaw = rs.getString("preparation_summary");
        if (summaryRaw != null && !summaryRaw.isBlank()) {
            try {
                summary = objectMapper.readValue(summaryRaw, new TypeReference<>() {});
            } catch (Exception ignored) {
                summary = Map.of();
            }
        }
        Timestamp started = rs.getTimestamp("started_at");
        Timestamp completed = rs.getTimestamp("completed_at");
        int prRaw = rs.getInt("pr_number");
        Integer prNumber = rs.wasNull() ? null : prRaw;

        return new RepositoryScanJobRecord(
                UUID.fromString(rs.getString("id")),
                UUID.fromString(rs.getString("tenant_id")),
                UUID.fromString(rs.getString("repository_id")),
                ScanType.valueOf(rs.getString("scan_type")),
                rs.getString("requested_by"),
                rs.getString("requested_commit_sha"),
                rs.getString("base_commit_sha"),
                rs.getString("branch"),
                prNumber,
                changedFiles,
                rs.getString("idempotency_key"),
                rs.getString("delivery_id"),
                ScanJobStatus.valueOf(rs.getString("status")),
                rs.getInt("priority"),
                rs.getInt("attempt_count"),
                rs.getInt("max_attempts"),
                rs.getString("correlation_id"),
                summary,
                rs.getString("failure_reason"),
                rs.getLong("version"),
                rs.getTimestamp("created_at").toInstant(),
                started != null ? started.toInstant() : null,
                completed != null ? completed.toInstant() : null,
                rs.getTimestamp("updated_at").toInstant());
    }
}