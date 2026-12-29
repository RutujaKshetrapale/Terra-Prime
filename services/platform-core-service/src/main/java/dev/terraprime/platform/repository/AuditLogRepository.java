package dev.terraprime.platform.repository;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.terraprime.platform.domain.AuditLogRecord;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Repository
public class AuditLogRepository {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final RowMapper<AuditLogRecord> rowMapper = this::mapRow;

    public AuditLogRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    public void append(
            UUID tenantId,
            String actorId,
            String actorType,
            String action,
            String resourceType,
            String resourceId,
            String outcome,
            String correlationId,
            Map<String, Object> metadata) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO platform.audit_logs
                    (id, tenant_id, actor_id, actor_type, action, resource_type, resource_id, outcome, correlation_id, metadata)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)
                """, id, tenantId, actorId, actorType, action, resourceType, resourceId, outcome,
                correlationId != null ? correlationId : "none", writeJson(metadata != null ? metadata : Map.of()));
    }

    public List<AuditLogRecord> findByTenant(UUID tenantId, int page, int size) {
        return jdbcTemplate.query("""
                SELECT id, tenant_id, actor_id, actor_type, action, resource_type, resource_id,
                       outcome, correlation_id, metadata::text AS metadata_json, recorded_at
                FROM platform.audit_logs
                WHERE tenant_id = ?
                ORDER BY recorded_at DESC
                LIMIT ? OFFSET ?
                """, rowMapper, tenantId, size, page * size);
    }

    public long countByTenant(UUID tenantId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM platform.audit_logs WHERE tenant_id = ?",
                Long.class,
                tenantId);
        return count != null ? count : 0L;
    }

    private AuditLogRecord mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new AuditLogRecord(
                UUID.fromString(rs.getString("id")),
                UUID.fromString(rs.getString("tenant_id")),
                rs.getString("actor_id"),
                rs.getString("actor_type"),
                rs.getString("action"),
                rs.getString("resource_type"),
                rs.getString("resource_id"),
                rs.getString("outcome"),
                rs.getString("correlation_id"),
                readJson(rs.getString("metadata_json")),
                rs.getTimestamp("recorded_at").toInstant()
        );
    }

    private String writeJson(Map<String, Object> value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            return "{}";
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
