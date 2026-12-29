package dev.terraprime.platform.repository;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.terraprime.platform.domain.TenantRecord;
import dev.terraprime.platform.domain.TenantStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Repository
public class TenantRepository {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final RowMapper<TenantRecord> rowMapper = this::mapRow;

    public TenantRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    public TenantRecord insert(
            UUID id,
            String slug,
            String name,
            TenantStatus status,
            String planTier,
            Map<String, Object> config,
            String createdBy) {
        String configJson = writeJson(config != null ? config : Map.of());
        jdbcTemplate.update("""
                INSERT INTO platform.tenants (id, slug, name, status, plan_tier, config, created_by)
                VALUES (?, ?, ?, ?, ?, ?::jsonb, ?)
                """, id, slug, name, status.name(), planTier, configJson, createdBy);
        return findById(id).orElseThrow();
    }

    public Optional<TenantRecord> findById(UUID tenantId) {
        List<TenantRecord> rows = jdbcTemplate.query("""
                SELECT id, slug, name, status, plan_tier, config::text AS config_json, created_by, version, created_at, updated_at
                FROM platform.tenants
                WHERE id = ?
                """, rowMapper, tenantId);
        return rows.stream().findFirst();
    }

    public List<TenantRecord> findMyTenants(String userId, int page, int size) {
        return jdbcTemplate.query("""
                SELECT t.id, t.slug, t.name, t.status, t.plan_tier, t.config::text AS config_json,
                       t.created_by, t.version, t.created_at, t.updated_at
                FROM platform.tenants t
                JOIN platform.tenant_members m ON m.tenant_id = t.id
                WHERE m.user_id = ? AND m.status = 'ACTIVE'
                ORDER BY t.created_at DESC
                LIMIT ? OFFSET ?
                """, rowMapper, userId, size, page * size);
    }

    public long countMyTenants(String userId) {
        Long count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*)
                FROM platform.tenants t
                JOIN platform.tenant_members m ON m.tenant_id = t.id
                WHERE m.user_id = ? AND m.status = 'ACTIVE'
                """, Long.class, userId);
        return count != null ? count : 0L;
    }

    public boolean existsBySlug(String slug) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM platform.tenants WHERE slug = ?",
                Integer.class,
                slug);
        return count != null && count > 0;
    }

    public TenantRecord update(UUID tenantId, String name, String planTier, Map<String, Object> config) {
        TenantRecord existing = findById(tenantId).orElseThrow();
        String newName = (name != null && !name.isBlank()) ? name.trim() : existing.name();
        String newTier = (planTier != null && !planTier.isBlank()) ? planTier.trim() : existing.planTier();
        Map<String, Object> newConfig = config != null ? config : existing.config();
        jdbcTemplate.update("""
                UPDATE platform.tenants
                SET name = ?, plan_tier = ?, config = ?::jsonb, version = version + 1, updated_at = now()
                WHERE id = ?
                """, newName, newTier, writeJson(newConfig), tenantId);
        return findById(tenantId).orElseThrow();
    }

    public TenantRecord updateStatus(UUID tenantId, TenantStatus status) {
        jdbcTemplate.update("""
                UPDATE platform.tenants
                SET status = ?, version = version + 1, updated_at = now()
                WHERE id = ?
                """, status.name(), tenantId);
        return findById(tenantId).orElseThrow();
    }

    private TenantRecord mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new TenantRecord(
                UUID.fromString(rs.getString("id")),
                rs.getString("slug"),
                rs.getString("name"),
                TenantStatus.valueOf(rs.getString("status")),
                rs.getString("plan_tier"),
                readJson(rs.getString("config_json")),
                rs.getString("created_by"),
                rs.getLong("version"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant()
        );
    }

    private String writeJson(Map<String, Object> value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalArgumentException("Invalid config JSON", ex);
        }
    }

    private Map<String, Object> readJson(String raw) {
        if (raw == null || raw.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(raw, MAP_TYPE);
        } catch (Exception ex) {
            return Map.of();
        }
    }
}
