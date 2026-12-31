package dev.terraprime.registry.repository;

import dev.terraprime.registry.domain.ApiLifecycleStatus;
import dev.terraprime.registry.domain.ApiRecord;
import dev.terraprime.registry.domain.ApiType;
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
public class ApiRepository {

    private static final String BASE_SELECT = """
            SELECT a.id, a.tenant_id, a.service_id, s.name AS service_name, s.slug AS service_slug,
                   a.name, a.slug, a.description, a.api_type, a.lifecycle_status,
                   a.owner_team_id, a.owner_user_id, a.owner_contact,
                   a.latest_version_id, a.latest_version_label, a.version, a.created_by,
                   a.created_at, a.updated_at
            FROM registry.apis a
            JOIN registry.services s ON s.tenant_id = a.tenant_id AND s.id = a.service_id
            """;

    private static final Map<String, String> SORT_COLUMNS = Map.of(
            "updatedAt", "a.updated_at",
            "createdAt", "a.created_at",
            "name", "a.name",
            "lifecycleStatus", "a.lifecycle_status"
    );

    private final JdbcTemplate jdbcTemplate;
    private final RowMapper<ApiRecord> rowMapper = this::mapRow;

    public ApiRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public ApiRecord insert(
            UUID tenantId,
            UUID serviceId,
            String name,
            String slug,
            String description,
            ApiType apiType,
            ApiLifecycleStatus lifecycleStatus,
            UUID ownerTeamId,
            String ownerUserId,
            String ownerContact,
            String createdBy) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO registry.apis (
                    id, tenant_id, service_id, name, slug, description, api_type,
                    lifecycle_status, owner_team_id, owner_user_id, owner_contact, created_by
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                id,
                tenantId,
                serviceId,
                name,
                slug,
                description,
                apiType.name(),
                lifecycleStatus.name(),
                ownerTeamId,
                ownerUserId,
                ownerContact,
                createdBy);
        return findById(tenantId, id).orElseThrow();
    }

    public ApiRecord insertDiscovered(
            UUID tenantId,
            UUID serviceId,
            UUID sourceRepositoryId,
            String name,
            String slug,
            String description,
            String ownerUserId,
            String createdBy) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO registry.apis (
                    id, tenant_id, service_id, name, slug, description, api_type,
                    lifecycle_status, owner_team_id, owner_user_id, owner_contact,
                    discovery_source, source_repository_id, created_by
                ) VALUES (?, ?, ?, ?, ?, ?, 'REST', 'ACTIVE', NULL, ?, NULL, 'CODE_INTELLIGENCE', ?, ?)
                """,
                id,
                tenantId,
                serviceId,
                name,
                slug,
                description,
                ownerUserId,
                sourceRepositoryId,
                createdBy);
        return findById(tenantId, id).orElseThrow();
    }

    public Optional<ApiRecord> findBySlug(UUID tenantId, String slug) {
        List<ApiRecord> rows = jdbcTemplate.query(
                BASE_SELECT + " WHERE a.tenant_id = ? AND a.slug = ?",
                rowMapper,
                tenantId,
                slug);
        return rows.stream().findFirst();
    }

    public Optional<ApiRecord> findById(UUID tenantId, UUID apiId) {
        List<ApiRecord> rows = jdbcTemplate.query(
                BASE_SELECT + " WHERE a.tenant_id = ? AND a.id = ?",
                rowMapper,
                tenantId,
                apiId);
        return rows.stream().findFirst();
    }

    public List<ApiRecord> findAll(
            UUID tenantId,
            UUID serviceId,
            String search,
            ApiLifecycleStatus status,
            ApiType apiType,
            String sortBy,
            String sortDir,
            int page,
            int size) {
        StringBuilder sql = new StringBuilder(BASE_SELECT + " WHERE a.tenant_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(tenantId);
        appendFilters(sql, params, serviceId, search, status, apiType);

        String column = SORT_COLUMNS.getOrDefault(sortBy != null ? sortBy : "updatedAt", "a.updated_at");
        String direction = "asc".equalsIgnoreCase(sortDir) ? "ASC" : "DESC";
        sql.append(" ORDER BY ").append(column).append(" ").append(direction)
                .append(", a.name ASC LIMIT ? OFFSET ?");
        params.add(size);
        params.add(page * size);
        return jdbcTemplate.query(sql.toString(), rowMapper, params.toArray());
    }

    public long countAll(
            UUID tenantId,
            UUID serviceId,
            String search,
            ApiLifecycleStatus status,
            ApiType apiType) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM registry.apis a WHERE a.tenant_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(tenantId);
        appendFilters(sql, params, serviceId, search, status, apiType);
        Long total = jdbcTemplate.queryForObject(sql.toString(), Long.class, params.toArray());
        return total != null ? total : 0L;
    }

    public List<ApiRecord> findRecent(UUID tenantId, int limit) {
        return jdbcTemplate.query(
                BASE_SELECT + " WHERE a.tenant_id = ? ORDER BY a.updated_at DESC LIMIT ?",
                rowMapper,
                tenantId,
                limit);
    }

    public Map<String, Long> lifecycleCounts(UUID tenantId) {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (ApiLifecycleStatus status : ApiLifecycleStatus.values()) {
            counts.put(status.name(), 0L);
        }
        jdbcTemplate.query(
                "SELECT lifecycle_status, COUNT(*) AS cnt FROM registry.apis WHERE tenant_id = ? GROUP BY lifecycle_status",
                rs -> {
                    counts.put(rs.getString("lifecycle_status"), rs.getLong("cnt"));
                },
                tenantId);
        return counts;
    }

    public boolean existsBySlug(UUID tenantId, String slug) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM registry.apis WHERE tenant_id = ? AND slug = ?",
                Integer.class,
                tenantId,
                slug);
        return count != null && count > 0;
    }

    public ApiRecord updateMetadataWithOptimisticLock(
            UUID tenantId,
            UUID apiId,
            long expectedVersion,
            String name,
            String description,
            UUID ownerTeamId,
            String ownerContact) {
        int rows = jdbcTemplate.update("""
                UPDATE registry.apis
                SET name = COALESCE(?, name),
                    description = COALESCE(?, description),
                    owner_team_id = COALESCE(?, owner_team_id),
                    owner_contact = COALESCE(?, owner_contact),
                    version = version + 1,
                    updated_at = now()
                WHERE tenant_id = ? AND id = ? AND version = ?
                """,
                name,
                description,
                ownerTeamId,
                ownerContact,
                tenantId,
                apiId,
                expectedVersion);
        if (rows == 0) {
            throw new IllegalStateException("Concurrent modification detected or API not found for id " + apiId);
        }
        return findById(tenantId, apiId).orElseThrow();
    }

    public ApiRecord updateLifecycleWithOptimisticLock(
            UUID tenantId,
            UUID apiId,
            long expectedVersion,
            ApiLifecycleStatus targetStatus) {
        int rows = jdbcTemplate.update("""
                UPDATE registry.apis
                SET lifecycle_status = ?,
                    version = version + 1,
                    updated_at = now()
                WHERE tenant_id = ? AND id = ? AND version = ?
                """,
                targetStatus.name(),
                tenantId,
                apiId,
                expectedVersion);
        if (rows == 0) {
            throw new IllegalStateException("Concurrent modification detected or API not found for id " + apiId);
        }
        return findById(tenantId, apiId).orElseThrow();
    }

    public void updateLatestVersionPointer(UUID tenantId, UUID apiId, UUID versionId, String versionLabel) {
        jdbcTemplate.update("""
                UPDATE registry.apis
                SET latest_version_id = ?,
                    latest_version_label = ?,
                    version = version + 1,
                    updated_at = now()
                WHERE tenant_id = ? AND id = ?
                """, versionId, versionLabel, tenantId, apiId);
    }

    public long countVersionsForApi(UUID tenantId, UUID apiId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM registry.api_versions WHERE tenant_id = ? AND api_id = ?",
                Long.class,
                tenantId,
                apiId);
        return count != null ? count : 0L;
    }

    public void deleteById(UUID tenantId, UUID apiId, long expectedVersion) {
        int rows = jdbcTemplate.update(
                "DELETE FROM registry.apis WHERE tenant_id = ? AND id = ? AND version = ?",
                tenantId, apiId, expectedVersion);
        if (rows == 0) {
            throw new IllegalStateException("Concurrent modification detected or API not found for id " + apiId);
        }
    }

    private void appendFilters(
            StringBuilder sql,
            List<Object> params,
            UUID serviceId,
            String search,
            ApiLifecycleStatus status,
            ApiType apiType) {
        if (serviceId != null) {
            sql.append(" AND a.service_id = ?");
            params.add(serviceId);
        }
        if (search != null && !search.isBlank()) {
            sql.append(" AND (LOWER(a.name) LIKE ? OR LOWER(a.slug) LIKE ? OR LOWER(COALESCE(a.description, '')) LIKE ?)");
            String pattern = "%" + search.trim().toLowerCase() + "%";
            params.add(pattern);
            params.add(pattern);
            params.add(pattern);
        }
        if (status != null) {
            sql.append(" AND a.lifecycle_status = ?");
            params.add(status.name());
        }
        if (apiType != null) {
            sql.append(" AND a.api_type = ?");
            params.add(apiType.name());
        }
    }

    private ApiRecord mapRow(ResultSet rs, int rowNum) throws SQLException {
        String ownerTeamRaw = rs.getString("owner_team_id");
        String latestVerRaw = rs.getString("latest_version_id");
        return new ApiRecord(
                UUID.fromString(rs.getString("id")),
                UUID.fromString(rs.getString("tenant_id")),
                UUID.fromString(rs.getString("service_id")),
                rs.getString("service_name"),
                rs.getString("service_slug"),
                rs.getString("name"),
                rs.getString("slug"),
                rs.getString("description"),
                ApiType.valueOf(rs.getString("api_type")),
                ApiLifecycleStatus.valueOf(rs.getString("lifecycle_status")),
                ownerTeamRaw != null ? UUID.fromString(ownerTeamRaw) : null,
                rs.getString("owner_user_id"),
                rs.getString("owner_contact"),
                latestVerRaw != null ? UUID.fromString(latestVerRaw) : null,
                rs.getString("latest_version_label"),
                rs.getLong("version"),
                rs.getString("created_by"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant()
        );
    }
}
