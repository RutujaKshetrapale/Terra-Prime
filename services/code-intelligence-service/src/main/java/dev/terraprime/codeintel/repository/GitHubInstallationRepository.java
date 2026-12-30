package dev.terraprime.codeintel.repository;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.terraprime.codeintel.connector.ConnectorProvider;
import dev.terraprime.codeintel.domain.GitHubInstallationRecord;
import dev.terraprime.codeintel.domain.InstallationStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Repository
public class GitHubInstallationRepository {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final RowMapper<GitHubInstallationRecord> rowMapper = this::mapRow;

    public GitHubInstallationRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    public void createInstallState(
            String stateNonce,
            UUID tenantId,
            String userId,
            ConnectorProvider provider,
            String apiBaseUrl,
            Instant expiresAt) {
        jdbcTemplate.update("""
                INSERT INTO code_intel.github_install_states (
                    state_nonce, tenant_id, user_id, provider, api_base_url, expires_at
                ) VALUES (?, ?, ?, ?, ?, ?)
                """,
                stateNonce,
                tenantId,
                userId,
                provider.name(),
                apiBaseUrl,
                Timestamp.from(expiresAt));
    }

    public Optional<InstallStateRecord> consumeInstallState(UUID tenantId, String stateNonce, String userId) {
        List<InstallStateRecord> rows = jdbcTemplate.query("""
                UPDATE code_intel.github_install_states
                SET consumed_at = now()
                WHERE state_nonce = ?
                  AND tenant_id = ?
                  AND user_id = ?
                  AND consumed_at IS NULL
                  AND expires_at > now()
                RETURNING state_nonce, tenant_id, user_id, provider, api_base_url, expires_at
                """,
                (rs, rowNum) -> new InstallStateRecord(
                        rs.getString("state_nonce"),
                        UUID.fromString(rs.getString("tenant_id")),
                        rs.getString("user_id"),
                        ConnectorProvider.valueOf(rs.getString("provider")),
                        rs.getString("api_base_url"),
                        rs.getTimestamp("expires_at").toInstant()),
                stateNonce,
                tenantId,
                userId);
        return rows.stream().findFirst();
    }

    public boolean isClaimedByOtherTenant(ConnectorProvider provider, long externalInstallationId, UUID tenantId) {
        Boolean claimed = jdbcTemplate.queryForObject(
                "SELECT code_intel.installation_claimed_by_other_tenant(?, ?, ?)",
                Boolean.class,
                provider.name(),
                externalInstallationId,
                tenantId);
        return Boolean.TRUE.equals(claimed);
    }

    public Optional<InstallationRouting> resolveRouting(ConnectorProvider provider, long externalInstallationId) {
        List<InstallationRouting> rows = jdbcTemplate.query("""
                SELECT installation_id, tenant_id, installation_status, api_base_url
                FROM code_intel.resolve_installation_routing(?, ?)
                """,
                (rs, rowNum) -> new InstallationRouting(
                        UUID.fromString(rs.getString("installation_id")),
                        UUID.fromString(rs.getString("tenant_id")),
                        InstallationStatus.valueOf(rs.getString("installation_status")),
                        rs.getString("api_base_url")),
                provider.name(),
                externalInstallationId);
        return rows.stream().findFirst();
    }

    public GitHubInstallationRecord upsert(
            UUID tenantId,
            ConnectorProvider provider,
            long externalInstallationId,
            String accountLogin,
            String accountType,
            String apiBaseUrl,
            String repositorySelection,
            Map<String, String> permissions,
            InstallationStatus status,
            String createdBy) {
        UUID id = UUID.randomUUID();
        String permsJson;
        try {
            permsJson = objectMapper.writeValueAsString(permissions != null ? permissions : Map.of());
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize installation permissions", ex);
        }

        List<GitHubInstallationRecord> rows = jdbcTemplate.query("""
                INSERT INTO code_intel.github_installations (
                    id, tenant_id, provider, external_installation_id, account_login, account_type,
                    api_base_url, repository_selection, permissions, installation_status, created_by,
                    suspended_at, last_synced_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, now())
                ON CONFLICT (tenant_id, provider, external_installation_id)
                DO UPDATE SET
                    account_login = EXCLUDED.account_login,
                    account_type = EXCLUDED.account_type,
                    api_base_url = EXCLUDED.api_base_url,
                    repository_selection = EXCLUDED.repository_selection,
                    permissions = EXCLUDED.permissions,
                    installation_status = EXCLUDED.installation_status,
                    suspended_at = CASE WHEN EXCLUDED.installation_status = 'SUSPENDED' THEN now() ELSE NULL END,
                    last_synced_at = now(),
                    version = code_intel.github_installations.version + 1,
                    updated_at = now()
                RETURNING id, tenant_id, provider, external_installation_id, account_login, account_type,
                          api_base_url, repository_selection, permissions::text, installation_status,
                          created_by, suspended_at, last_synced_at, version, created_at, updated_at
                """,
                rowMapper,
                id,
                tenantId,
                provider.name(),
                externalInstallationId,
                accountLogin,
                accountType,
                apiBaseUrl,
                repositorySelection,
                permsJson,
                status.name(),
                createdBy,
                status == InstallationStatus.SUSPENDED ? Timestamp.from(Instant.now()) : null);
        return rows.getFirst();
    }

    public Optional<GitHubInstallationRecord> findById(UUID tenantId, UUID installationId) {
        List<GitHubInstallationRecord> rows = jdbcTemplate.query("""
                SELECT id, tenant_id, provider, external_installation_id, account_login, account_type,
                       api_base_url, repository_selection, permissions::text, installation_status,
                       created_by, suspended_at, last_synced_at, version, created_at, updated_at
                FROM code_intel.github_installations
                WHERE tenant_id = ? AND id = ?
                """, rowMapper, tenantId, installationId);
        return rows.stream().findFirst();
    }

    public List<GitHubInstallationRecord> findAll(UUID tenantId, int page, int size) {
        return jdbcTemplate.query("""
                SELECT id, tenant_id, provider, external_installation_id, account_login, account_type,
                       api_base_url, repository_selection, permissions::text, installation_status,
                       created_by, suspended_at, last_synced_at, version, created_at, updated_at
                FROM code_intel.github_installations
                WHERE tenant_id = ?
                ORDER BY updated_at DESC, account_login ASC
                LIMIT ? OFFSET ?
                """, rowMapper, tenantId, size, page * size);
    }

    public long countAll(UUID tenantId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM code_intel.github_installations WHERE tenant_id = ?",
                Long.class,
                tenantId);
        return count != null ? count : 0L;
    }

    public long countActive(UUID tenantId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM code_intel.github_installations WHERE tenant_id = ? AND installation_status = 'ACTIVE'",
                Long.class,
                tenantId);
        return count != null ? count : 0L;
    }

    public Optional<GitHubInstallationRecord> updateStatus(
            UUID tenantId,
            UUID installationId,
            InstallationStatus status) {
        List<GitHubInstallationRecord> rows = jdbcTemplate.query("""
                UPDATE code_intel.github_installations
                SET installation_status = ?,
                    suspended_at = CASE WHEN ? = 'SUSPENDED' THEN COALESCE(suspended_at, now()) ELSE NULL END,
                    version = version + 1,
                    updated_at = now()
                WHERE tenant_id = ? AND id = ?
                RETURNING id, tenant_id, provider, external_installation_id, account_login, account_type,
                          api_base_url, repository_selection, permissions::text, installation_status,
                          created_by, suspended_at, last_synced_at, version, created_at, updated_at
                """, rowMapper, status.name(), status.name(), tenantId, installationId);
        return rows.stream().findFirst();
    }

    public Optional<GitHubInstallationRecord> updatePermissionsAndSelection(
            UUID tenantId,
            UUID installationId,
            String repositorySelection,
            Map<String, String> permissions) {
        String permsJson;
        try {
            permsJson = objectMapper.writeValueAsString(permissions != null ? permissions : Map.of());
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize installation permissions", ex);
        }
        List<GitHubInstallationRecord> rows = jdbcTemplate.query("""
                UPDATE code_intel.github_installations
                SET repository_selection = COALESCE(?, repository_selection),
                    permissions = COALESCE(?::jsonb, permissions),
                    version = version + 1,
                    updated_at = now()
                WHERE tenant_id = ? AND id = ?
                RETURNING id, tenant_id, provider, external_installation_id, account_login, account_type,
                          api_base_url, repository_selection, permissions::text, installation_status,
                          created_by, suspended_at, last_synced_at, version, created_at, updated_at
                """, rowMapper, repositorySelection, permsJson, tenantId, installationId);
        return rows.stream().findFirst();
    }

    private GitHubInstallationRecord mapRow(ResultSet rs, int rowNum) throws SQLException {
        Map<String, String> perms = Map.of();
        String permsRaw = rs.getString("permissions");
        if (permsRaw != null && !permsRaw.isBlank()) {
            try {
                perms = objectMapper.readValue(permsRaw, new TypeReference<>() {});
            } catch (Exception ignored) {
                perms = Map.of();
            }
        }
        Timestamp suspendedAt = rs.getTimestamp("suspended_at");
        Timestamp lastSyncedAt = rs.getTimestamp("last_synced_at");
        return new GitHubInstallationRecord(
                UUID.fromString(rs.getString("id")),
                UUID.fromString(rs.getString("tenant_id")),
                ConnectorProvider.valueOf(rs.getString("provider")),
                rs.getLong("external_installation_id"),
                rs.getString("account_login"),
                rs.getString("account_type"),
                rs.getString("api_base_url"),
                rs.getString("repository_selection"),
                perms,
                InstallationStatus.valueOf(rs.getString("installation_status")),
                rs.getString("created_by"),
                suspendedAt != null ? suspendedAt.toInstant() : null,
                lastSyncedAt != null ? lastSyncedAt.toInstant() : null,
                rs.getLong("version"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }

    public record InstallStateRecord(
            String stateNonce,
            UUID tenantId,
            String userId,
            ConnectorProvider provider,
            String apiBaseUrl,
            Instant expiresAt
    ) {
    }

    public record InstallationRouting(
            UUID installationId,
            UUID tenantId,
            InstallationStatus installationStatus,
            String apiBaseUrl
    ) {
    }
}