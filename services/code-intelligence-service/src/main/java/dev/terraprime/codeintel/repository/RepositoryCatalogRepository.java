package dev.terraprime.codeintel.repository;

import dev.terraprime.codeintel.connector.ConnectorProvider;
import dev.terraprime.codeintel.connector.model.RemoteBranchMetadata;
import dev.terraprime.codeintel.connector.model.RemoteRepositoryMetadata;
import dev.terraprime.codeintel.domain.RepositoryBranchRecord;
import dev.terraprime.codeintel.domain.RepositoryConnectionStatus;
import dev.terraprime.codeintel.domain.RepositoryRecord;
import dev.terraprime.codeintel.domain.RepositoryVisibility;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class RepositoryCatalogRepository {

    private final JdbcTemplate jdbcTemplate;
    private final RowMapper<RepositoryRecord> repoMapper = this::mapRepo;
    private final RowMapper<RepositoryBranchRecord> branchMapper = this::mapBranch;

    public RepositoryCatalogRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public RepositoryRecord upsert(
            UUID tenantId,
            UUID installationId,
            ConnectorProvider provider,
            RemoteRepositoryMetadata remote,
            RepositoryConnectionStatus status,
            String ownerUserId,
            UUID ownerTeamId) {
        UUID id = UUID.randomUUID();
        List<RepositoryRecord> rows = jdbcTemplate.query("""
                INSERT INTO code_intel.repositories (
                    id, tenant_id, installation_id, provider, external_repository_id,
                    owner, name, full_name, description, default_branch, visibility,
                    archived, html_url, is_sample, last_synced_at, connection_status,
                    last_error, owner_user_id, owner_team_id
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now(), ?, NULL, ?, ?)
                ON CONFLICT (tenant_id, provider, external_repository_id)
                DO UPDATE SET
                    installation_id = EXCLUDED.installation_id,
                    owner = EXCLUDED.owner,
                    name = EXCLUDED.name,
                    full_name = EXCLUDED.full_name,
                    description = EXCLUDED.description,
                    default_branch = EXCLUDED.default_branch,
                    visibility = EXCLUDED.visibility,
                    archived = EXCLUDED.archived,
                    html_url = EXCLUDED.html_url,
                    is_sample = EXCLUDED.is_sample,
                    last_synced_at = now(),
                    connection_status = EXCLUDED.connection_status,
                    last_error = NULL,
                    version = code_intel.repositories.version + 1,
                    updated_at = now()
                RETURNING id, tenant_id, installation_id, provider, external_repository_id,
                          owner, name, full_name, description, default_branch, visibility,
                          archived, html_url, is_sample, last_synced_at, connection_status,
                          last_error, owner_user_id, owner_team_id, version, created_at, updated_at
                """,
                repoMapper,
                id,
                tenantId,
                installationId,
                provider.name(),
                remote.externalRepositoryId(),
                remote.owner(),
                remote.name(),
                remote.fullName(),
                remote.description(),
                remote.defaultBranch(),
                remote.visibility().name(),
                remote.archived(),
                remote.htmlUrl(),
                remote.sample(),
                status.name(),
                ownerUserId,
                ownerTeamId);
        return rows.getFirst();
    }

    public Optional<RepositoryRecord> findById(UUID tenantId, UUID repositoryId) {
        List<RepositoryRecord> rows = jdbcTemplate.query("""
                SELECT id, tenant_id, installation_id, provider, external_repository_id,
                       owner, name, full_name, description, default_branch, visibility,
                       archived, html_url, is_sample, last_synced_at, connection_status,
                       last_error, owner_user_id, owner_team_id, version, created_at, updated_at
                FROM code_intel.repositories
                WHERE tenant_id = ? AND id = ?
                """, repoMapper, tenantId, repositoryId);
        return rows.stream().findFirst();
    }

    public Optional<RepositoryRecord> findByExternalId(
            UUID tenantId,
            ConnectorProvider provider,
            long externalRepositoryId) {
        List<RepositoryRecord> rows = jdbcTemplate.query("""
                SELECT id, tenant_id, installation_id, provider, external_repository_id,
                       owner, name, full_name, description, default_branch, visibility,
                       archived, html_url, is_sample, last_synced_at, connection_status,
                       last_error, owner_user_id, owner_team_id, version, created_at, updated_at
                FROM code_intel.repositories
                WHERE tenant_id = ? AND provider = ? AND external_repository_id = ?
                """, repoMapper, tenantId, provider.name(), externalRepositoryId);
        return rows.stream().findFirst();
    }

    public List<RepositoryRecord> findAll(
            UUID tenantId,
            String search,
            ConnectorProvider provider,
            RepositoryConnectionStatus status,
            Boolean sample,
            int page,
            int size) {
        StringBuilder sql = new StringBuilder("""
                SELECT id, tenant_id, installation_id, provider, external_repository_id,
                       owner, name, full_name, description, default_branch, visibility,
                       archived, html_url, is_sample, last_synced_at, connection_status,
                       last_error, owner_user_id, owner_team_id, version, created_at, updated_at
                FROM code_intel.repositories
                WHERE tenant_id = ?
                """);
        List<Object> params = new ArrayList<>();
        params.add(tenantId);
        appendFilters(sql, params, search, provider, status, sample);
        sql.append(" ORDER BY updated_at DESC, full_name ASC LIMIT ? OFFSET ?");
        params.add(size);
        params.add(page * size);
        return jdbcTemplate.query(sql.toString(), repoMapper, params.toArray());
    }

    public long countAll(
            UUID tenantId,
            String search,
            ConnectorProvider provider,
            RepositoryConnectionStatus status,
            Boolean sample) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM code_intel.repositories WHERE tenant_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(tenantId);
        appendFilters(sql, params, search, provider, status, sample);
        Long total = jdbcTemplate.queryForObject(sql.toString(), Long.class, params.toArray());
        return total != null ? total : 0L;
    }

    public List<RepositoryRecord> findByInstallationId(UUID tenantId, UUID installationId) {
        return jdbcTemplate.query("""
                SELECT id, tenant_id, installation_id, provider, external_repository_id,
                       owner, name, full_name, description, default_branch, visibility,
                       archived, html_url, is_sample, last_synced_at, connection_status,
                       last_error, owner_user_id, owner_team_id, version, created_at, updated_at
                FROM code_intel.repositories
                WHERE tenant_id = ? AND installation_id = ?
                ORDER BY full_name ASC
                """, repoMapper, tenantId, installationId);
    }

    public Optional<RepositoryRecord> updateStatus(
            UUID tenantId,
            UUID repositoryId,
            RepositoryConnectionStatus status,
            String lastError) {
        List<RepositoryRecord> rows = jdbcTemplate.query("""
                UPDATE code_intel.repositories
                SET connection_status = ?,
                    last_error = ?,
                    version = version + 1,
                    updated_at = now()
                WHERE tenant_id = ? AND id = ?
                RETURNING id, tenant_id, installation_id, provider, external_repository_id,
                          owner, name, full_name, description, default_branch, visibility,
                          archived, html_url, is_sample, last_synced_at, connection_status,
                          last_error, owner_user_id, owner_team_id, version, created_at, updated_at
                """, repoMapper, status.name(), lastError, tenantId, repositoryId);
        return rows.stream().findFirst();
    }

    public Optional<RepositoryRecord> updateAfterSync(
            UUID tenantId,
            UUID repositoryId,
            RemoteRepositoryMetadata remote) {
        List<RepositoryRecord> rows = jdbcTemplate.query("""
                UPDATE code_intel.repositories
                SET owner = ?,
                    name = ?,
                    full_name = ?,
                    description = ?,
                    default_branch = ?,
                    visibility = ?,
                    archived = ?,
                    html_url = ?,
                    last_synced_at = now(),
                    connection_status = 'CONNECTED',
                    last_error = NULL,
                    version = version + 1,
                    updated_at = now()
                WHERE tenant_id = ? AND id = ?
                RETURNING id, tenant_id, installation_id, provider, external_repository_id,
                          owner, name, full_name, description, default_branch, visibility,
                          archived, html_url, is_sample, last_synced_at, connection_status,
                          last_error, owner_user_id, owner_team_id, version, created_at, updated_at
                """,
                repoMapper,
                remote.owner(),
                remote.name(),
                remote.fullName(),
                remote.description(),
                remote.defaultBranch(),
                remote.visibility().name(),
                remote.archived(),
                remote.htmlUrl(),
                tenantId,
                repositoryId);
        return rows.stream().findFirst();
    }

    public int updateStatusForInstallation(
            UUID tenantId,
            UUID installationId,
            RepositoryConnectionStatus targetStatus,
            String reason) {
        return jdbcTemplate.update("""
                UPDATE code_intel.repositories
                SET connection_status = ?,
                    last_error = ?,
                    version = version + 1,
                    updated_at = now()
                WHERE tenant_id = ?
                  AND installation_id = ?
                  AND connection_status <> 'DISCONNECTED'
                """, targetStatus.name(), reason, tenantId, installationId);
    }

    public void replaceBranches(UUID tenantId, UUID repositoryId, List<RemoteBranchMetadata> branches) {
        jdbcTemplate.update(
                "DELETE FROM code_intel.repository_branches WHERE tenant_id = ? AND repository_id = ?",
                tenantId, repositoryId);
        for (RemoteBranchMetadata branch : branches) {
            jdbcTemplate.update("""
                    INSERT INTO code_intel.repository_branches (
                        id, tenant_id, repository_id, name, latest_commit_sha, is_default, updated_at
                    ) VALUES (?, ?, ?, ?, ?, ?, now())
                    """,
                    UUID.randomUUID(),
                    tenantId,
                    repositoryId,
                    branch.name(),
                    branch.latestCommitSha(),
                    branch.isDefault());
        }
    }

    public List<RepositoryBranchRecord> findBranches(UUID tenantId, UUID repositoryId) {
        return jdbcTemplate.query("""
                SELECT id, tenant_id, repository_id, name, latest_commit_sha, is_default, updated_at
                FROM code_intel.repository_branches
                WHERE tenant_id = ? AND repository_id = ?
                ORDER BY is_default DESC, name ASC
                """, branchMapper, tenantId, repositoryId);
    }

    private void appendFilters(
            StringBuilder sql,
            List<Object> params,
            String search,
            ConnectorProvider provider,
            RepositoryConnectionStatus status,
            Boolean sample) {
        if (search != null && !search.isBlank()) {
            sql.append(" AND (LOWER(full_name) LIKE ? OR LOWER(name) LIKE ? OR LOWER(owner) LIKE ?)");
            String pattern = "%" + search.trim().toLowerCase() + "%";
            params.add(pattern);
            params.add(pattern);
            params.add(pattern);
        }
        if (provider != null) {
            sql.append(" AND provider = ?");
            params.add(provider.name());
        }
        if (status != null) {
            sql.append(" AND connection_status = ?");
            params.add(status.name());
        }
        if (sample != null) {
            sql.append(" AND is_sample = ?");
            params.add(sample);
        }
    }

    private RepositoryRecord mapRepo(ResultSet rs, int rowNum) throws SQLException {
        Timestamp lastSynced = rs.getTimestamp("last_synced_at");
        String teamRaw = rs.getString("owner_team_id");
        return new RepositoryRecord(
                UUID.fromString(rs.getString("id")),
                UUID.fromString(rs.getString("tenant_id")),
                UUID.fromString(rs.getString("installation_id")),
                ConnectorProvider.valueOf(rs.getString("provider")),
                rs.getLong("external_repository_id"),
                rs.getString("owner"),
                rs.getString("name"),
                rs.getString("full_name"),
                rs.getString("description"),
                rs.getString("default_branch"),
                RepositoryVisibility.valueOf(rs.getString("visibility")),
                rs.getBoolean("archived"),
                rs.getString("html_url"),
                rs.getBoolean("is_sample"),
                lastSynced != null ? lastSynced.toInstant() : null,
                RepositoryConnectionStatus.valueOf(rs.getString("connection_status")),
                rs.getString("last_error"),
                rs.getString("owner_user_id"),
                teamRaw != null ? UUID.fromString(teamRaw) : null,
                rs.getLong("version"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }

    private RepositoryBranchRecord mapBranch(ResultSet rs, int rowNum) throws SQLException {
        return new RepositoryBranchRecord(
                UUID.fromString(rs.getString("id")),
                UUID.fromString(rs.getString("tenant_id")),
                UUID.fromString(rs.getString("repository_id")),
                rs.getString("name"),
                rs.getString("latest_commit_sha"),
                rs.getBoolean("is_default"),
                rs.getTimestamp("updated_at").toInstant());
    }
}