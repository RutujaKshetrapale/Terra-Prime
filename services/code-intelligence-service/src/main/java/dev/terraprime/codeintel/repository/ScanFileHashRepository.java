package dev.terraprime.codeintel.repository;

import dev.terraprime.codeintel.domain.ScanFileHashRecord;
import dev.terraprime.codeintel.extraction.model.FileParseStatus;
import dev.terraprime.codeintel.extraction.model.SourceLanguage;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Repository
public class ScanFileHashRepository {

    private final JdbcTemplate jdbcTemplate;
    private final RowMapper<ScanFileHashRecord> rowMapper = this::mapRow;

    public ScanFileHashRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<ScanFileHashRecord> findByRepository(UUID tenantId, UUID repositoryId) {
        return jdbcTemplate.query("""
                SELECT id, tenant_id, repository_id, file_path, language, content_sha256,
                       blob_sha, last_commit_sha, last_scan_job_id, parse_status,
                       extracted_summary_hash, updated_at
                FROM code_intel.scan_file_hashes
                WHERE tenant_id = ? AND repository_id = ?
                ORDER BY file_path ASC
                """, rowMapper, tenantId, repositoryId);
    }

    public Map<String, ScanFileHashRecord> findMapByRepository(UUID tenantId, UUID repositoryId) {
        Map<String, ScanFileHashRecord> map = new LinkedHashMap<>();
        for (ScanFileHashRecord rec : findByRepository(tenantId, repositoryId)) {
            map.put(rec.filePath(), rec);
        }
        return map;
    }

    public void upsert(
            UUID tenantId,
            UUID repositoryId,
            String filePath,
            SourceLanguage language,
            String contentSha256,
            String blobSha,
            String commitSha,
            UUID scanJobId,
            FileParseStatus parseStatus,
            String extractedSummaryHash) {
        jdbcTemplate.update("""
                INSERT INTO code_intel.scan_file_hashes (
                    id, tenant_id, repository_id, file_path, language, content_sha256,
                    blob_sha, last_commit_sha, last_scan_job_id, parse_status,
                    extracted_summary_hash, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now())
                ON CONFLICT (tenant_id, repository_id, file_path) DO UPDATE SET
                    language = EXCLUDED.language,
                    content_sha256 = EXCLUDED.content_sha256,
                    blob_sha = EXCLUDED.blob_sha,
                    last_commit_sha = EXCLUDED.last_commit_sha,
                    last_scan_job_id = EXCLUDED.last_scan_job_id,
                    parse_status = EXCLUDED.parse_status,
                    extracted_summary_hash = EXCLUDED.extracted_summary_hash,
                    updated_at = now()
                """,
                UUID.randomUUID(),
                tenantId,
                repositoryId,
                filePath,
                language.name(),
                contentSha256,
                blobSha,
                commitSha,
                scanJobId,
                parseStatus.name(),
                extractedSummaryHash);
    }

    public int deleteByFilePaths(UUID tenantId, UUID repositoryId, Collection<String> filePaths) {
        if (filePaths == null || filePaths.isEmpty()) {
            return 0;
        }
        int deleted = 0;
        for (String path : filePaths) {
            deleted += jdbcTemplate.update(
                    "DELETE FROM code_intel.scan_file_hashes WHERE tenant_id = ? AND repository_id = ? AND file_path = ?",
                    tenantId, repositoryId, path);
        }
        return deleted;
    }

    private ScanFileHashRecord mapRow(ResultSet rs, int rowNum) throws SQLException {
        Timestamp updated = rs.getTimestamp("updated_at");
        String scanIdRaw = rs.getString("last_scan_job_id");
        return new ScanFileHashRecord(
                UUID.fromString(rs.getString("id")),
                UUID.fromString(rs.getString("tenant_id")),
                UUID.fromString(rs.getString("repository_id")),
                rs.getString("file_path"),
                SourceLanguage.valueOf(rs.getString("language")),
                rs.getString("content_sha256").trim(),
                rs.getString("blob_sha"),
                rs.getString("last_commit_sha"),
                scanIdRaw != null ? UUID.fromString(scanIdRaw) : null,
                FileParseStatus.valueOf(rs.getString("parse_status")),
                rs.getString("extracted_summary_hash").trim(),
                updated != null ? updated.toInstant() : null);
    }
}
