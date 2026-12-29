package dev.terraprime.registry.repository;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Writes AsyncAPI 3.0 compliant domain event envelopes to {@code registry.outbox_events}
 * inside the active ACID PostgreSQL transaction (ADR-008).
 */
@Repository
public class RegistryOutboxRepository {

    public static final String EVENT_VERSION = "1.0";
    public static final String PRODUCER_NAME = "api-registry-service";

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public RegistryOutboxRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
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
                INSERT INTO registry.outbox_events (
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
}
