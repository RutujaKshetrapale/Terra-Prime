package dev.terraprime.platform.repository;

import dev.terraprime.platform.domain.PlatformRole;
import dev.terraprime.platform.domain.TenantMemberRecord;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class TenantMemberRepository {

    private final JdbcTemplate jdbcTemplate;
    private final RowMapper<TenantMemberRecord> rowMapper = this::mapRow;

    public TenantMemberRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public TenantMemberRecord upsert(
            UUID tenantId,
            String userId,
            String email,
            String displayName,
            PlatformRole role) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO platform.tenant_members (id, tenant_id, user_id, email, display_name, role, status)
                VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE')
                ON CONFLICT (tenant_id, user_id)
                DO UPDATE SET email = EXCLUDED.email,
                              display_name = EXCLUDED.display_name,
                              role = EXCLUDED.role,
                              status = 'ACTIVE',
                              updated_at = now()
                """, id, tenantId, userId, email, displayName, role.name());
        return findActiveMembership(tenantId, userId).orElseThrow();
    }

    public Optional<TenantMemberRecord> findActiveMembership(UUID tenantId, String userId) {
        List<TenantMemberRecord> rows = jdbcTemplate.query("""
                SELECT id, tenant_id, user_id, email, display_name, role, status, created_at, updated_at
                FROM platform.tenant_members
                WHERE tenant_id = ? AND user_id = ? AND status = 'ACTIVE'
                """, rowMapper, tenantId, userId);
        return rows.stream().findFirst();
    }

    public List<TenantMemberRecord> findActiveMembers(UUID tenantId, int page, int size) {
        return jdbcTemplate.query("""
                SELECT id, tenant_id, user_id, email, display_name, role, status, created_at, updated_at
                FROM platform.tenant_members
                WHERE tenant_id = ? AND status = 'ACTIVE'
                ORDER BY created_at ASC
                LIMIT ? OFFSET ?
                """, rowMapper, tenantId, size, page * size);
    }

    public long countActiveMembers(UUID tenantId) {
        Long count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM platform.tenant_members
                WHERE tenant_id = ? AND status = 'ACTIVE'
                """, Long.class, tenantId);
        return count != null ? count : 0L;
    }

    public long countActiveAdmins(UUID tenantId) {
        Long count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM platform.tenant_members
                WHERE tenant_id = ? AND status = 'ACTIVE' AND role = 'ORG_ADMIN'
                """, Long.class, tenantId);
        return count != null ? count : 0L;
    }

    public int markRemoved(UUID tenantId, String userId) {
        return jdbcTemplate.update("""
                UPDATE platform.tenant_members
                SET status = 'REMOVED', updated_at = now()
                WHERE tenant_id = ? AND user_id = ? AND status = 'ACTIVE'
                """, tenantId, userId);
    }

    private TenantMemberRecord mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new TenantMemberRecord(
                UUID.fromString(rs.getString("id")),
                UUID.fromString(rs.getString("tenant_id")),
                rs.getString("user_id"),
                rs.getString("email"),
                rs.getString("display_name"),
                PlatformRole.valueOf(rs.getString("role")),
                rs.getString("status"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant()
        );
    }
}
