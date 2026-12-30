package dev.terraprime.codeintel.repository;

import dev.terraprime.codeintel.domain.WebhookDeliveryRecord;
import dev.terraprime.codeintel.domain.WebhookProcessingStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;

@Repository
public class WebhookDeliveryRepository {

    private final JdbcTemplate jdbcTemplate;
    private final RowMapper<WebhookDeliveryRecord> rowMapper = this::mapRow;

    public WebhookDeliveryRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Atomically records a webhook delivery ID. Returns true if this delivery is new,
     * or false if it was already seen (duplicate or replay).
     */
    public boolean tryRecordDelivery(
            String deliveryId,
            String provider,
            String eventType,
            String action,
            Long externalInstallationId,
            String payloadSha256) {
        int inserted = jdbcTemplate.update("""
                INSERT INTO code_intel.webhook_deliveries (
                    delivery_id, provider, event_type, action, external_installation_id,
                    payload_sha256, processing_status
                ) VALUES (?, ?, ?, ?, ?, ?, 'RECEIVED')
                ON CONFLICT (delivery_id) DO NOTHING
                """,
                deliveryId,
                provider,
                eventType,
                action,
                externalInstallationId,
                payloadSha256);
        return inserted == 1;
    }

    public void updateDeliveryStatus(
            String deliveryId,
            UUID tenantId,
            WebhookProcessingStatus status,
            String failureReason) {
        jdbcTemplate.update("""
                UPDATE code_intel.webhook_deliveries
                SET tenant_id = COALESCE(?, tenant_id),
                    processing_status = ?,
                    processed_at = now(),
                    failure_reason = ?
                WHERE delivery_id = ?
                """,
                tenantId,
                status.name(),
                failureReason,
                deliveryId);
    }

    public List<WebhookDeliveryRecord> findRecentByTenant(UUID tenantId, int limit) {
        return jdbcTemplate.query("""
                SELECT delivery_id, tenant_id, provider, event_type, action,
                       external_installation_id, payload_sha256, processing_status,
                       received_at, processed_at, failure_reason
                FROM code_intel.webhook_deliveries
                WHERE tenant_id = ?
                ORDER BY received_at DESC
                LIMIT ?
                """, rowMapper, tenantId, Math.min(Math.max(limit, 1), 100));
    }

    private WebhookDeliveryRecord mapRow(ResultSet rs, int rowNum) throws SQLException {
        String tenantRaw = rs.getString("tenant_id");
        long extIdRaw = rs.getLong("external_installation_id");
        Long extId = rs.wasNull() ? null : extIdRaw;
        Timestamp processedAt = rs.getTimestamp("processed_at");
        return new WebhookDeliveryRecord(
                rs.getString("delivery_id"),
                tenantRaw != null ? UUID.fromString(tenantRaw) : null,
                rs.getString("provider"),
                rs.getString("event_type"),
                rs.getString("action"),
                extId,
                rs.getString("payload_sha256"),
                WebhookProcessingStatus.valueOf(rs.getString("processing_status")),
                rs.getTimestamp("received_at").toInstant(),
                processedAt != null ? processedAt.toInstant() : null,
                rs.getString("failure_reason"));
    }
}