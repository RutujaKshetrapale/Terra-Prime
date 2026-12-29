package dev.terraprime.platform.repository;

import dev.terraprime.platform.domain.TeamRecord;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class TeamRepository {

    private final JdbcTemplate jdbcTemplate;
    private final RowMapper<TeamRecord> rowMapper = this::mapRow;

    public TeamRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public TeamRecord insert(UUID tenantId, String slug, String name, String description, String ownerUserId) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO platform.teams (id, tenant_id, slug, name, description, owner_user_id)
                VALUES (?, ?, ?, ?, ?, ?)
                """, id, tenantId, slug, name, description, ownerUserId);
        return findById(tenantId, id).orElseThrow();
    }

    public Optional<TeamRecord> findById(UUID tenantId, UUID teamId) {
        List<TeamRecord> rows = jdbcTemplate.query("""
                SELECT id, tenant_id, slug, name, description, owner_user_id, created_at, updated_at
                FROM platform.teams
                WHERE tenant_id = ? AND id = ?
                """, rowMapper, tenantId, teamId);
        return rows.stream().findFirst();
    }

    public List<TeamRecord> findByTenant(UUID tenantId, int page, int size) {
        return jdbcTemplate.query("""
                SELECT id, tenant_id, slug, name, description, owner_user_id, created_at, updated_at
                FROM platform.teams
                WHERE tenant_id = ?
                ORDER BY created_at DESC
                LIMIT ? OFFSET ?
                """, rowMapper, tenantId, size, page * size);
    }

    public long countByTenant(UUID tenantId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM platform.teams WHERE tenant_id = ?",
                Long.class,
                tenantId);
        return count != null ? count : 0L;
    }

    public boolean existsBySlug(UUID tenantId, String slug) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM platform.teams WHERE tenant_id = ? AND slug = ?",
                Integer.class,
                tenantId,
                slug);
        return count != null && count > 0;
    }

    public List<UUID> findUserTeamIds(UUID tenantId, String userId) {
        return jdbcTemplate.query("""
                SELECT DISTINCT id FROM (
                    SELECT id FROM platform.teams WHERE tenant_id = ? AND owner_user_id = ?
                    UNION
                    SELECT team_id AS id FROM platform.team_members WHERE tenant_id = ? AND user_id = ?
                ) t
                """, (rs, rowNum) -> UUID.fromString(rs.getString("id")),
                tenantId, userId, tenantId, userId);
    }

    private TeamRecord mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new TeamRecord(
                UUID.fromString(rs.getString("id")),
                UUID.fromString(rs.getString("tenant_id")),
                rs.getString("slug"),
                rs.getString("name"),
                rs.getString("description"),
                rs.getString("owner_user_id"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant()
        );
    }
}
