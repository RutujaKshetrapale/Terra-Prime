package dev.terraprime.registry.repository;

import dev.terraprime.registry.domain.CriticalityTier;
import dev.terraprime.registry.domain.ServiceLifecycleStatus;
import dev.terraprime.registry.domain.ServiceRecord;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class ServiceRepository {

    private final JdbcTemplate jdbcTemplate;
    private final RowMapper<ServiceRecord> rowMapper = this::mapRow;

    public ServiceRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public ServiceRecord insert(
            UUID tenantId,
            String name,
            String slug,
            String description,
            UUID ownerTeamId,
            String ownerUserId,
            String ownerContact,
            CriticalityTier criticalityTier,
            ServiceLifecycleStatus lifecycleStatus,
            String createdBy) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO registry.services (
                    id, tenant_id, name, slug, description, owner_team_id,
                    owner_user_id, owner_contact, criticality_tier, lifecycle_status, created_by
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                id,
                tenantId,
                name,
                slug,
                description,
                ownerTeamId,
                ownerUserId,
                ownerContact,
                criticalityTier.name(),
                lifecycleStatus.name(),
                createdBy);
        return findById(tenantId, id).orElseThrow();
    }

    public ServiceRecord insertDiscovered(
            UUID tenantId,
            UUID repositoryId,
            String primaryLanguage,
            String name,
            String slug,
            String description,
            String ownerUserId,
            String createdBy) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO registry.services (
                    id, tenant_id, name, slug, description, owner_team_id,
                    owner_user_id, owner_contact, criticality_tier, lifecycle_status,
                    repository_id, primary_language, discovery_source, created_by
                ) VALUES (?, ?, ?, ?, ?, NULL, ?, NULL, 'TIER_2', 'ACTIVE', ?, ?, 'CODE_INTELLIGENCE', ?)
                """,
                id,
                tenantId,
                name,
                slug,
                description,
                ownerUserId,
                repositoryId,
                primaryLanguage,
                createdBy);
        return findById(tenantId, id).orElseThrow();
    }

    public Optional<ServiceRecord> findBySlug(UUID tenantId, String slug) {
        List<ServiceRecord> rows = jdbcTemplate.query("""
                SELECT id, tenant_id, name, slug, description, owner_team_id, owner_user_id,
                       owner_contact, criticality_tier, lifecycle_status, version, created_by,
                       created_at, updated_at
                FROM registry.services
                WHERE tenant_id = ? AND slug = ?
                """, rowMapper, tenantId, slug);
        return rows.stream().findFirst();
    }

    public Optional<ServiceRecord> findByRepositoryId(UUID tenantId, UUID repositoryId) {
        List<ServiceRecord> rows = jdbcTemplate.query("""
                SELECT id, tenant_id, name, slug, description, owner_team_id, owner_user_id,
                       owner_contact, criticality_tier, lifecycle_status, version, created_by,
                       created_at, updated_at
                FROM registry.services
                WHERE tenant_id = ? AND repository_id = ?
                ORDER BY created_at ASC
                LIMIT 1
                """, rowMapper, tenantId, repositoryId);
        return rows.stream().findFirst();
    }

    public Optional<ServiceRecord> findById(UUID tenantId, UUID serviceId) {
        List<ServiceRecord> rows = jdbcTemplate.query("""
                SELECT id, tenant_id, name, slug, description, owner_team_id, owner_user_id,
                       owner_contact, criticality_tier, lifecycle_status, version, created_by,
                       created_at, updated_at
                FROM registry.services
                WHERE tenant_id = ? AND id = ?
                """, rowMapper, tenantId, serviceId);
        return rows.stream().findFirst();
    }

    public List<ServiceRecord> findAll(
            UUID tenantId,
            String search,
            ServiceLifecycleStatus status,
            CriticalityTier tier,
            int page,
            int size) {
        StringBuilder sql = new StringBuilder("""
                SELECT id, tenant_id, name, slug, description, owner_team_id, owner_user_id,
                       owner_contact, criticality_tier, lifecycle_status, version, created_by,
                       created_at, updated_at
                FROM registry.services
                WHERE tenant_id = ?
                """);
        List<Object> params = new ArrayList<>();
        params.add(tenantId);
        appendFilters(sql, params, search, status, tier);
        sql.append(" ORDER BY updated_at DESC, name ASC LIMIT ? OFFSET ?");
        params.add(size);
        params.add(page * size);
        return jdbcTemplate.query(sql.toString(), rowMapper, params.toArray());
    }

    public long countAll(
            UUID tenantId,
            String search,
            ServiceLifecycleStatus status,
            CriticalityTier tier) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM registry.services WHERE tenant_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(tenantId);
        appendFilters(sql, params, search, status, tier);
        Long total = jdbcTemplate.queryForObject(sql.toString(), Long.class, params.toArray());
        return total != null ? total : 0L;
    }

    public boolean existsBySlug(UUID tenantId, String slug) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM registry.services WHERE tenant_id = ? AND slug = ?",
                Integer.class,
                tenantId,
                slug);
        return count != null && count > 0;
    }

    public ServiceRecord updateWithOptimisticLock(
            UUID tenantId,
            UUID serviceId,
            long expectedVersion,
            String name,
            String description,
            UUID ownerTeamId,
            String ownerContact,
            CriticalityTier criticalityTier,
            ServiceLifecycleStatus lifecycleStatus) {
        int rows = jdbcTemplate.update("""
                UPDATE registry.services
                SET name = COALESCE(?, name),
                    description = COALESCE(?, description),
                    owner_team_id = COALESCE(?, owner_team_id),
                    owner_contact = COALESCE(?, owner_contact),
                    criticality_tier = COALESCE(?, criticality_tier),
                    lifecycle_status = COALESCE(?, lifecycle_status),
                    version = version + 1,
                    updated_at = now()
                WHERE tenant_id = ? AND id = ? AND version = ?
                """,
                name,
                description,
                ownerTeamId,
                ownerContact,
                criticalityTier != null ? criticalityTier.name() : null,
                lifecycleStatus != null ? lifecycleStatus.name() : null,
                tenantId,
                serviceId,
                expectedVersion);
        if (rows == 0) {
            throw new IllegalStateException(
                    "Concurrent modification detected or service not found for id " + serviceId);
        }
        return findById(tenantId, serviceId).orElseThrow();
    }

    public long countApisForService(UUID tenantId, UUID serviceId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM registry.apis WHERE tenant_id = ? AND service_id = ?",
                Long.class,
                tenantId,
                serviceId);
        return count != null ? count : 0L;
    }

    public void deleteById(UUID tenantId, UUID serviceId, long expectedVersion) {
        int rows = jdbcTemplate.update(
                "DELETE FROM registry.services WHERE tenant_id = ? AND id = ? AND version = ?",
                tenantId, serviceId, expectedVersion);
        if (rows == 0) {
            throw new IllegalStateException(
                    "Concurrent modification detected or service not found for id " + serviceId);
        }
    }

    private void appendFilters(
            StringBuilder sql,
            List<Object> params,
            String search,
            ServiceLifecycleStatus status,
            CriticalityTier tier) {
        if (search != null && !search.isBlank()) {
            sql.append(" AND (LOWER(name) LIKE ? OR LOWER(slug) LIKE ? OR LOWER(COALESCE(description, '')) LIKE ?)");
            String pattern = "%" + search.trim().toLowerCase() + "%";
            params.add(pattern);
            params.add(pattern);
            params.add(pattern);
        }
        if (status != null) {
            sql.append(" AND lifecycle_status = ?");
            params.add(status.name());
        }
        if (tier != null) {
            sql.append(" AND criticality_tier = ?");
            params.add(tier.name());
        }
    }

    private ServiceRecord mapRow(ResultSet rs, int rowNum) throws SQLException {
        String teamRaw = rs.getString("owner_team_id");
        return new ServiceRecord(
                UUID.fromString(rs.getString("id")),
                UUID.fromString(rs.getString("tenant_id")),
                rs.getString("name"),
                rs.getString("slug"),
                rs.getString("description"),
                teamRaw != null ? UUID.fromString(teamRaw) : null,
                rs.getString("owner_user_id"),
                rs.getString("owner_contact"),
                CriticalityTier.valueOf(rs.getString("criticality_tier")),
                ServiceLifecycleStatus.valueOf(rs.getString("lifecycle_status")),
                rs.getLong("version"),
                rs.getString("created_by"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant()
        );
    }
}
