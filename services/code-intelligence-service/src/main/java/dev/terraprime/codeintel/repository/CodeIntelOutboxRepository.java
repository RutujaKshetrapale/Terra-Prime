package dev.terraprime.codeintel.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Repository
public class CodeIntelOutboxRepository {

    public static final String EVENT_VERSION = "1.0";
    public static final String PRODUCER_NAME = "code-intelligence-service";

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public CodeIntelOutboxRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    public UUID append(
            UUID tenantId,
            String aggregateType,
            UUID aggregateId,
            String eventType,
            String correlationId,
            Map<String, Object> payload) {
        UUID eventId = UUID.randomUUID();
        String resolvedCorrelationId = (correlationId == null || correlationId.isBlank())
                ? eventId.toString()
                : correlationId;

        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", eventId.toString());
        envelope.put("eventType", eventType);
        envelope.put("eventVersion", EVENT_VERSION);
        envelope.put("occurredAt", Instant.now().toString());
        envelope.put("tenantId", tenantId.toString());
        envelope.put("correlationId", resolvedCorrelationId);
        envelope.put("producer", PRODUCER_NAME);
        envelope.put("orderingKey", "tenant:" + tenantId + ":" + aggregateType.toLowerCase() + ":" + aggregateId);
        envelope.put("payload", payload != null ? payload : Map.of());

        String envelopeJson;
        try {
            envelopeJson = objectMapper.writeValueAsString(envelope);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize outbox event envelope", ex);
        }

        jdbcTemplate.update("""
                INSERT INTO code_intel.outbox_events (
                    id, tenant_id, aggregate_type, aggregate_id, event_type, payload, correlation_id
                ) VALUES (?, ?, ?, ?, ?, ?::jsonb, ?)
                """,
                eventId,
                tenantId,
                aggregateType,
                aggregateId,
                eventType,
                envelopeJson,
                resolvedCorrelationId);
        return eventId;
    }

    public List<OutboxEventRow> fetchUnpublished(int limit) {
        return jdbcTemplate.query("""
                SELECT id, tenant_id, aggregate_type, aggregate_id, event_type, payload::text AS payload_json,
                       correlation_id, retry_count
                FROM code_intel.fetch_unpublished_outbox_events(?)
                """,
                (rs, rowNum) -> new OutboxEventRow(
                        UUID.fromString(rs.getString("id")),
                        UUID.fromString(rs.getString("tenant_id")),
                        rs.getString("aggregate_type"),
                        UUID.fromString(rs.getString("aggregate_id")),
                        rs.getString("event_type"),
                        rs.getString("payload_json"),
                        rs.getString("correlation_id"),
                        rs.getInt("retry_count")),
                limit);
    }

    public void markPublished(UUID tenantId, UUID eventId) {
        jdbcTemplate.update(
                "UPDATE code_intel.outbox_events SET published_at = now() WHERE tenant_id = ? AND id = ?",
                tenantId, eventId);
    }

    public void incrementRetry(UUID tenantId, UUID eventId) {
        jdbcTemplate.update(
                "UPDATE code_intel.outbox_events SET retry_count = retry_count + 1 WHERE tenant_id = ? AND id = ?",
                tenantId, eventId);
    }

    public record OutboxEventRow(
            UUID id,
            UUID tenantId,
            String aggregateType,
            UUID aggregateId,
            String eventType,
            String payloadJson,
            String correlationId,
            int retryCount
    ) {
    }
}