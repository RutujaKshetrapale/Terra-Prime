package dev.terraprime.registry.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.terraprime.registry.domain.ApiEndpointRecord;
import dev.terraprime.registry.domain.ApiVersionRecord;
import dev.terraprime.registry.domain.SpecFormat;
import dev.terraprime.registry.domain.ValidationStatus;
import dev.terraprime.registry.openapi.ExtractedEndpoint;
import dev.terraprime.registry.openapi.OpenApiIngestionResult;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Repository
public class ApiVersionRepository {

    private static final String VERSION_SELECT = """
            SELECT v.id, v.tenant_id, v.api_id, v.version_label,
                   v.source_openapi_version, v.canonical_openapi_version,
                   v.source_format, v.content_hash, v.validation_status,
                   v.validation_warnings::text AS validation_warnings_json,
                   v.endpoint_count, (a.latest_version_id = v.id) AS is_latest,
                   v.created_by, v.created_at
            FROM registry.api_versions v
            JOIN registry.apis a ON a.tenant_id = v.tenant_id AND a.id = v.api_id
            """;

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final RowMapper<ApiVersionRecord> versionMapper = this::mapVersion;
    private final RowMapper<ApiEndpointRecord> endpointMapper = this::mapEndpoint;

    public ApiVersionRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    public ApiVersionRecord insert(
            UUID tenantId,
            UUID apiId,
            String versionLabel,
            OpenApiIngestionResult ingestion,
            String createdBy) {
        UUID id = UUID.randomUUID();
        String warningsJson = toJson(ingestion.warnings());
        jdbcTemplate.update("""
                INSERT INTO registry.api_versions (
                    id, tenant_id, api_id, version_label, source_openapi_version, canonical_openapi_version,
                    source_format, source_spec, normalized_spec, content_hash, validation_status,
                    validation_warnings, endpoint_count, created_by
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?::jsonb, ?, ?)
                """,
                id,
                tenantId,
                apiId,
                versionLabel,
                ingestion.sourceOpenApiVersion(),
                ingestion.canonicalOpenApiVersion(),
                ingestion.sourceFormat().name(),
                ingestion.sourceSpec(),
                ingestion.canonicalJson(),
                ingestion.contentHash(),
                ingestion.validationStatus().name(),
                warningsJson,
                ingestion.endpoints().size(),
                createdBy);
        insertEndpoints(tenantId, apiId, id, ingestion.endpoints(), Map.of());
        return findById(tenantId, apiId, id).orElseThrow();
    }

    public ApiVersionRecord insertDiscovered(
            UUID tenantId,
            UUID apiId,
            String versionLabel,
            OpenApiIngestionResult ingestion,
            String gitCommitSha,
            String gitBranch,
            String specSource,
            List<Map<String, Object>> sourceEvidence,
            String createdBy) {
        UUID id = UUID.randomUUID();
        String warningsJson = toJson(ingestion.warnings());
        String evidenceJson = toJson(sourceEvidence != null ? sourceEvidence : List.of());
        jdbcTemplate.update("""
                INSERT INTO registry.api_versions (
                    id, tenant_id, api_id, version_label, source_openapi_version, canonical_openapi_version,
                    source_format, source_spec, normalized_spec, content_hash, validation_status,
                    validation_warnings, endpoint_count, git_commit_sha, git_branch,
                    spec_source, source_evidence, created_by
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?::jsonb, ?, ?, ?, ?, ?::jsonb, ?)
                """,
                id,
                tenantId,
                apiId,
                versionLabel,
                ingestion.sourceOpenApiVersion(),
                ingestion.canonicalOpenApiVersion(),
                ingestion.sourceFormat().name(),
                ingestion.sourceSpec(),
                ingestion.canonicalJson(),
                ingestion.contentHash(),
                ingestion.validationStatus().name(),
                warningsJson,
                ingestion.endpoints().size(),
                gitCommitSha,
                gitBranch,
                specSource,
                evidenceJson,
                createdBy);

        Map<String, Map<String, Object>> evidenceByMethodPath = new LinkedHashMap<>();
        if (sourceEvidence != null) {
            for (Map<String, Object> item : sourceEvidence) {
                String method = String.valueOf(item.getOrDefault("httpMethod", "")).toUpperCase();
                String path = String.valueOf(item.getOrDefault("path", ""));
                if (!method.isBlank() && !path.isBlank()) {
                    evidenceByMethodPath.putIfAbsent(method + " " + path, item);
                }
            }
        }
        insertEndpoints(tenantId, apiId, id, ingestion.endpoints(), evidenceByMethodPath);
        return findById(tenantId, apiId, id).orElseThrow();
    }

    public Optional<ApiVersionRecord> findLatestByApi(UUID tenantId, UUID apiId) {
        List<ApiVersionRecord> rows = jdbcTemplate.query(
                VERSION_SELECT + " WHERE v.tenant_id = ? AND v.api_id = ? ORDER BY v.created_at DESC LIMIT 1",
                versionMapper,
                tenantId,
                apiId);
        return rows.stream().findFirst();
    }

    public List<String> findDuplicateEndpointCandidates(
            UUID tenantId,
            UUID excludeApiId,
            List<ExtractedEndpoint> endpoints) {
        if (endpoints == null || endpoints.isEmpty()) {
            return List.of();
        }
        List<String> duplicates = new ArrayList<>();
        for (ExtractedEndpoint ep : endpoints) {
            List<String> matches = jdbcTemplate.queryForList("""
                    SELECT DISTINCT a.slug
                    FROM registry.api_endpoints e
                    JOIN registry.apis a ON a.tenant_id = e.tenant_id AND a.id = e.api_id
                    WHERE e.tenant_id = ?
                      AND e.api_id <> ?
                      AND e.http_method = ?
                      AND e.path = ?
                      AND a.latest_version_id = e.api_version_id
                    """, String.class, tenantId, excludeApiId, ep.httpMethod(), ep.path());
            for (String otherSlug : matches) {
                duplicates.add(ep.httpMethod() + " " + ep.path() + " already registered in API '" + otherSlug + "'");
            }
        }
        return duplicates;
    }

    public boolean existsByApiAndLabel(UUID tenantId, UUID apiId, String versionLabel) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM registry.api_versions WHERE tenant_id = ? AND api_id = ? AND version_label = ?",
                Integer.class,
                tenantId,
                apiId,
                versionLabel);
        return count != null && count > 0;
    }

    public Optional<ApiVersionRecord> findById(UUID tenantId, UUID apiId, UUID versionId) {
        List<ApiVersionRecord> rows = jdbcTemplate.query(
                VERSION_SELECT + " WHERE v.tenant_id = ? AND v.api_id = ? AND v.id = ?",
                versionMapper,
                tenantId,
                apiId,
                versionId);
        return rows.stream().findFirst();
    }

    public List<ApiVersionRecord> findByApi(UUID tenantId, UUID apiId, int page, int size) {
        return jdbcTemplate.query(
                VERSION_SELECT + " WHERE v.tenant_id = ? AND v.api_id = ? ORDER BY v.created_at DESC LIMIT ? OFFSET ?",
                versionMapper,
                tenantId,
                apiId,
                size,
                page * size);
    }

    public long countByApi(UUID tenantId, UUID apiId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM registry.api_versions WHERE tenant_id = ? AND api_id = ?",
                Long.class,
                tenantId,
                apiId);
        return count != null ? count : 0L;
    }

    public List<ApiVersionRecord> findRecentUploads(UUID tenantId, int limit) {
        return jdbcTemplate.query(
                VERSION_SELECT + " WHERE v.tenant_id = ? ORDER BY v.created_at DESC LIMIT ?",
                versionMapper,
                tenantId,
                limit);
    }

    public Optional<String> findSpecification(UUID tenantId, UUID apiId, UUID versionId, boolean rawSource) {
        String sql = rawSource
                ? "SELECT source_spec FROM registry.api_versions WHERE tenant_id = ? AND api_id = ? AND id = ?"
                : "SELECT normalized_spec::text FROM registry.api_versions WHERE tenant_id = ? AND api_id = ? AND id = ?";
        List<String> rows = jdbcTemplate.queryForList(sql, String.class, tenantId, apiId, versionId);
        return rows.stream().findFirst();
    }

    public List<ApiEndpointRecord> findEndpoints(
            UUID tenantId,
            UUID apiId,
            UUID versionId,
            String search,
            String httpMethod,
            Boolean deprecated,
            int page,
            int size) {
        StringBuilder sql = new StringBuilder("""
                SELECT id, tenant_id, api_id, api_version_id, path, http_method,
                       operation_id, summary, description, tags::text AS tags_json,
                       deprecated, created_at
                FROM registry.api_endpoints
                WHERE tenant_id = ? AND api_id = ? AND api_version_id = ?
                """);
        List<Object> params = new ArrayList<>();
        params.add(tenantId);
        params.add(apiId);
        params.add(versionId);
        appendEndpointFilters(sql, params, search, httpMethod, deprecated);
        sql.append(" ORDER BY path ASC, http_method ASC LIMIT ? OFFSET ?");
        params.add(size);
        params.add(page * size);
        return jdbcTemplate.query(sql.toString(), endpointMapper, params.toArray());
    }

    public long countEndpoints(
            UUID tenantId,
            UUID apiId,
            UUID versionId,
            String search,
            String httpMethod,
            Boolean deprecated) {
        StringBuilder sql = new StringBuilder("""
                SELECT COUNT(*)
                FROM registry.api_endpoints
                WHERE tenant_id = ? AND api_id = ? AND api_version_id = ?
                """);
        List<Object> params = new ArrayList<>();
        params.add(tenantId);
        params.add(apiId);
        params.add(versionId);
        appendEndpointFilters(sql, params, search, httpMethod, deprecated);
        Long total = jdbcTemplate.queryForObject(sql.toString(), Long.class, params.toArray());
        return total != null ? total : 0L;
    }

    private void insertEndpoints(
            UUID tenantId,
            UUID apiId,
            UUID versionId,
            List<ExtractedEndpoint> endpoints,
            Map<String, Map<String, Object>> evidenceByMethodPath) {
        for (ExtractedEndpoint ep : endpoints) {
            Map<String, Object> ev = evidenceByMethodPath.get(ep.httpMethod().toUpperCase() + " " + ep.path());
            String sourceFile = ev != null && ev.get("filePath") != null ? String.valueOf(ev.get("filePath")) : null;
            Integer sourceLine = ev != null && ev.get("line") instanceof Number n ? n.intValue() : null;
            String confidence = ev != null && ev.get("confidence") != null ? String.valueOf(ev.get("confidence")) : null;

            jdbcTemplate.update("""
                    INSERT INTO registry.api_endpoints (
                        id, tenant_id, api_id, api_version_id, path, http_method,
                        operation_id, summary, description, tags, deprecated,
                        source_file, source_line, extraction_confidence
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?)
                    """,
                    UUID.randomUUID(),
                    tenantId,
                    apiId,
                    versionId,
                    ep.path(),
                    ep.httpMethod(),
                    ep.operationId(),
                    ep.summary(),
                    ep.description(),
                    toJson(ep.tags()),
                    ep.deprecated(),
                    sourceFile,
                    sourceLine,
                    confidence);
        }
    }

    private void appendEndpointFilters(
            StringBuilder sql,
            List<Object> params,
            String search,
            String httpMethod,
            Boolean deprecated) {
        if (search != null && !search.isBlank()) {
            sql.append(" AND (LOWER(path) LIKE ? OR LOWER(COALESCE(operation_id, '')) LIKE ? OR LOWER(COALESCE(summary, '')) LIKE ?)");
            String pattern = "%" + search.trim().toLowerCase() + "%";
            params.add(pattern);
            params.add(pattern);
            params.add(pattern);
        }
        if (httpMethod != null && !httpMethod.isBlank()) {
            sql.append(" AND UPPER(http_method) = ?");
            params.add(httpMethod.trim().toUpperCase());
        }
        if (deprecated != null) {
            sql.append(" AND deprecated = ?");
            params.add(deprecated);
        }
    }

    private ApiVersionRecord mapVersion(ResultSet rs, int rowNum) throws SQLException {
        return new ApiVersionRecord(
                UUID.fromString(rs.getString("id")),
                UUID.fromString(rs.getString("tenant_id")),
                UUID.fromString(rs.getString("api_id")),
                rs.getString("version_label"),
                rs.getString("source_openapi_version"),
                rs.getString("canonical_openapi_version"),
                SpecFormat.valueOf(rs.getString("source_format")),
                rs.getString("content_hash"),
                ValidationStatus.valueOf(rs.getString("validation_status")),
                readStringList(rs.getString("validation_warnings_json")),
                rs.getInt("endpoint_count"),
                rs.getBoolean("is_latest"),
                rs.getString("created_by"),
                rs.getTimestamp("created_at").toInstant()
        );
    }

    private ApiEndpointRecord mapEndpoint(ResultSet rs, int rowNum) throws SQLException {
        return new ApiEndpointRecord(
                UUID.fromString(rs.getString("id")),
                UUID.fromString(rs.getString("tenant_id")),
                UUID.fromString(rs.getString("api_id")),
                UUID.fromString(rs.getString("api_version_id")),
                rs.getString("path"),
                rs.getString("http_method"),
                rs.getString("operation_id"),
                rs.getString("summary"),
                rs.getString("description"),
                readStringList(rs.getString("tags_json")),
                rs.getBoolean("deprecated"),
                rs.getTimestamp("created_at").toInstant()
        );
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize JSON column", ex);
        }
    }

    private List<String> readStringList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (JsonProcessingException ex) {
            return List.of();
        }
    }
}
