package dev.terraprime.codeintel.repository;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.terraprime.codeintel.domain.ExtractedSymbolRecord;
import dev.terraprime.codeintel.extraction.SourceSanitizer;
import dev.terraprime.codeintel.extraction.model.ExtractionConfidence;
import dev.terraprime.codeintel.extraction.model.SourceLanguage;
import dev.terraprime.codeintel.extraction.model.SymbolKind;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Repository
public class ExtractedSymbolRepository {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final RowMapper<ExtractedSymbolRecord> rowMapper = this::mapRow;

    public ExtractedSymbolRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    public void replaceSymbolsForFile(
            UUID tenantId,
            UUID repositoryId,
            UUID scanJobId,
            String commitSha,
            String filePath,
            List<SymbolWriteItem> items) {
        jdbcTemplate.update(
                "DELETE FROM code_intel.extracted_symbols WHERE tenant_id = ? AND repository_id = ? AND file_path = ?",
                tenantId, repositoryId, filePath);

        if (items == null || items.isEmpty()) {
            return;
        }
        for (SymbolWriteItem item : items) {
            String metadataJson;
            try {
                metadataJson = objectMapper.writeValueAsString(item.metadata() != null ? item.metadata() : Map.of());
            } catch (Exception ex) {
                throw new IllegalStateException("Failed to serialize extracted symbol metadata", ex);
            }
            String fingerprint = SourceSanitizer.sha256Hex(
                    repositoryId + "|" + filePath + "|" + item.symbolKind().name() + "|"
                            + item.symbolName() + "|" + nullSafe(item.httpMethod()) + "|"
                            + nullSafe(item.routeTemplate()) + "|" + item.lineNumber());

            jdbcTemplate.update("""
                    INSERT INTO code_intel.extracted_symbols (
                        id, tenant_id, repository_id, scan_job_id, commit_sha,
                        file_path, language, symbol_kind, symbol_name,
                        http_method, route_template, controller_or_router, line_number,
                        confidence, confidence_score, parser_name, parser_version,
                        metadata, symbol_fingerprint
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?)
                    ON CONFLICT (tenant_id, repository_id, file_path, symbol_fingerprint) DO UPDATE SET
                        scan_job_id = EXCLUDED.scan_job_id,
                        commit_sha = EXCLUDED.commit_sha,
                        language = EXCLUDED.language,
                        symbol_name = EXCLUDED.symbol_name,
                        http_method = EXCLUDED.http_method,
                        route_template = EXCLUDED.route_template,
                        controller_or_router = EXCLUDED.controller_or_router,
                        line_number = EXCLUDED.line_number,
                        confidence = EXCLUDED.confidence,
                        confidence_score = EXCLUDED.confidence_score,
                        parser_name = EXCLUDED.parser_name,
                        parser_version = EXCLUDED.parser_version,
                        metadata = EXCLUDED.metadata,
                        updated_at = now()
                    """,
                    UUID.randomUUID(),
                    tenantId,
                    repositoryId,
                    scanJobId,
                    commitSha,
                    filePath,
                    item.language().name(),
                    item.symbolKind().name(),
                    SourceSanitizer.sanitizeText(item.symbolName(), 280),
                    item.httpMethod(),
                    item.routeTemplate(),
                    item.controllerOrRouter(),
                    Math.max(item.lineNumber(), 1),
                    item.confidence().name(),
                    item.confidenceScore(),
                    item.parserName(),
                    item.parserVersion(),
                    metadataJson,
                    fingerprint);
        }
    }

    public int deleteByFilePaths(UUID tenantId, UUID repositoryId, Collection<String> filePaths) {
        if (filePaths == null || filePaths.isEmpty()) {
            return 0;
        }
        int deleted = 0;
        for (String path : filePaths) {
            deleted += jdbcTemplate.update(
                    "DELETE FROM code_intel.extracted_symbols WHERE tenant_id = ? AND repository_id = ? AND file_path = ?",
                    tenantId, repositoryId, path);
        }
        return deleted;
    }

    public List<ExtractedSymbolRecord> findByRepository(
            UUID tenantId,
            UUID repositoryId,
            SymbolKind symbolKind,
            SourceLanguage language,
            UUID scanJobId,
            int page,
            int size) {
        StringBuilder sql = new StringBuilder("""
                SELECT id, tenant_id, repository_id, scan_job_id, commit_sha,
                       file_path, language, symbol_kind, symbol_name,
                       http_method, route_template, controller_or_router, line_number,
                       confidence, confidence_score, parser_name, parser_version,
                       metadata::text, symbol_fingerprint, created_at, updated_at
                FROM code_intel.extracted_symbols
                WHERE tenant_id = ? AND repository_id = ?
                """);
        List<Object> params = new ArrayList<>();
        params.add(tenantId);
        params.add(repositoryId);
        appendFilters(sql, params, symbolKind, language, scanJobId);
        sql.append(" ORDER BY symbol_kind ASC, file_path ASC, line_number ASC LIMIT ? OFFSET ?");
        params.add(size);
        params.add(page * size);
        return jdbcTemplate.query(sql.toString(), rowMapper, params.toArray());
    }

    public long countByRepository(
            UUID tenantId,
            UUID repositoryId,
            SymbolKind symbolKind,
            SourceLanguage language,
            UUID scanJobId) {
        StringBuilder sql = new StringBuilder(
                "SELECT COUNT(*) FROM code_intel.extracted_symbols WHERE tenant_id = ? AND repository_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(tenantId);
        params.add(repositoryId);
        appendFilters(sql, params, symbolKind, language, scanJobId);
        Long count = jdbcTemplate.queryForObject(sql.toString(), Long.class, params.toArray());
        return count != null ? count : 0L;
    }

    public List<ExtractedSymbolRecord> findAllByRepositoryAndKind(
            UUID tenantId,
            UUID repositoryId,
            SymbolKind symbolKind) {
        return jdbcTemplate.query("""
                SELECT id, tenant_id, repository_id, scan_job_id, commit_sha,
                       file_path, language, symbol_kind, symbol_name,
                       http_method, route_template, controller_or_router, line_number,
                       confidence, confidence_score, parser_name, parser_version,
                       metadata::text, symbol_fingerprint, created_at, updated_at
                FROM code_intel.extracted_symbols
                WHERE tenant_id = ? AND repository_id = ? AND symbol_kind = ?
                ORDER BY file_path ASC, line_number ASC
                """, rowMapper, tenantId, repositoryId, symbolKind.name());
    }

    public List<ExtractedSymbolRecord> findByScanJob(UUID tenantId, UUID scanJobId) {
        return jdbcTemplate.query("""
                SELECT id, tenant_id, repository_id, scan_job_id, commit_sha,
                       file_path, language, symbol_kind, symbol_name,
                       http_method, route_template, controller_or_router, line_number,
                       confidence, confidence_score, parser_name, parser_version,
                       metadata::text, symbol_fingerprint, created_at, updated_at
                FROM code_intel.extracted_symbols
                WHERE tenant_id = ? AND scan_job_id = ?
                ORDER BY symbol_kind ASC, file_path ASC, line_number ASC
                """, rowMapper, tenantId, scanJobId);
    }

    private static void appendFilters(
            StringBuilder sql,
            List<Object> params,
            SymbolKind symbolKind,
            SourceLanguage language,
            UUID scanJobId) {
        if (symbolKind != null) {
            sql.append(" AND symbol_kind = ?");
            params.add(symbolKind.name());
        }
        if (language != null) {
            sql.append(" AND language = ?");
            params.add(language.name());
        }
        if (scanJobId != null) {
            sql.append(" AND scan_job_id = ?");
            params.add(scanJobId);
        }
    }

    private ExtractedSymbolRecord mapRow(ResultSet rs, int rowNum) throws SQLException {
        Map<String, Object> metadata;
        try {
            String raw = rs.getString("metadata");
            metadata = raw != null
                    ? objectMapper.readValue(raw, new TypeReference<>() {})
                    : Map.of();
        } catch (Exception ex) {
            metadata = Map.of();
        }
        Timestamp created = rs.getTimestamp("created_at");
        Timestamp updated = rs.getTimestamp("updated_at");
        return new ExtractedSymbolRecord(
                UUID.fromString(rs.getString("id")),
                UUID.fromString(rs.getString("tenant_id")),
                UUID.fromString(rs.getString("repository_id")),
                UUID.fromString(rs.getString("scan_job_id")),
                rs.getString("commit_sha"),
                rs.getString("file_path"),
                SourceLanguage.valueOf(rs.getString("language")),
                SymbolKind.valueOf(rs.getString("symbol_kind")),
                rs.getString("symbol_name"),
                rs.getString("http_method"),
                rs.getString("route_template"),
                rs.getString("controller_or_router"),
                rs.getInt("line_number"),
                ExtractionConfidence.valueOf(rs.getString("confidence")),
                rs.getBigDecimal("confidence_score"),
                rs.getString("parser_name"),
                rs.getString("parser_version"),
                metadata,
                rs.getString("symbol_fingerprint").trim(),
                created != null ? created.toInstant() : null,
                updated != null ? updated.toInstant() : null);
    }

    private static String nullSafe(String s) {
        return s == null ? "" : s;
    }

    public record SymbolWriteItem(
            SourceLanguage language,
            SymbolKind symbolKind,
            String symbolName,
            String httpMethod,
            String routeTemplate,
            String controllerOrRouter,
            int lineNumber,
            ExtractionConfidence confidence,
            BigDecimal confidenceScore,
            String parserName,
            String parserVersion,
            Map<String, Object> metadata
    ) {
    }
}
