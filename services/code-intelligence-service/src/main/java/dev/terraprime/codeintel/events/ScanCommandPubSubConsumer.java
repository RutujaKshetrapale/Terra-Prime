package dev.terraprime.codeintel.events;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.terraprime.codeintel.config.PubSubProperties;
import dev.terraprime.codeintel.repository.ProcessedEventRepository;
import dev.terraprime.codeintel.service.ScanExecutionService;
import dev.terraprime.common.tenant.TenantJdbcExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * Idempotent Pub/Sub consumer processing {@code RepositoryScanRequested} messages
 * inside tenant-scoped PostgreSQL RLS transactions.
 */
@Component
public class ScanCommandPubSubConsumer {

    private static final Logger log = LoggerFactory.getLogger(ScanCommandPubSubConsumer.class);

    private final PubSubProperties properties;
    private final PubSubTransport pubSubTransport;
    private final ObjectMapper objectMapper;
    private final TenantJdbcExecutor tenantJdbcExecutor;
    private final ProcessedEventRepository processedEventRepository;
    private final ScanExecutionService scanExecutionService;

    public ScanCommandPubSubConsumer(
            PubSubProperties properties,
            PubSubTransport pubSubTransport,
            ObjectMapper objectMapper,
            TenantJdbcExecutor tenantJdbcExecutor,
            ProcessedEventRepository processedEventRepository,
            ScanExecutionService scanExecutionService) {
        this.properties = properties;
        this.pubSubTransport = pubSubTransport;
        this.objectMapper = objectMapper;
        this.tenantJdbcExecutor = tenantJdbcExecutor;
        this.processedEventRepository = processedEventRepository;
        this.scanExecutionService = scanExecutionService;
    }

    @Scheduled(fixedDelayString = "${app.codeintel.pubsub.consumer-poll-ms:500}")
    public void scheduledPoll() {
        if (!properties.enabled()) {
            return;
        }
        pollOnce(10);
    }

    public int pollOnce(int maxMessages) {
        List<PubSubTransport.PulledMessage> messages;
        try {
            messages = pubSubTransport.pull(PubSubTopicMapper.SUB_SCAN_WORKER, maxMessages);
        } catch (Exception ex) {
            log.debug("Pub/Sub pull skipped or failed: {}", ex.getMessage());
            return 0;
        }
        int acked = 0;
        for (PubSubTransport.PulledMessage msg : messages) {
            try {
                processEnvelope(msg.payloadJson());
                pubSubTransport.acknowledge(PubSubTopicMapper.SUB_SCAN_WORKER, List.of(msg.ackId()));
                acked++;
            } catch (Exception ex) {
                log.warn("Failed processing scan command message {} (attempt {}): {}",
                        msg.messageId(), msg.deliveryAttempt(), ex.getMessage());
                try {
                    pubSubTransport.modifyAckDeadline(PubSubTopicMapper.SUB_SCAN_WORKER, List.of(msg.ackId()), 1);
                } catch (Exception ignored) {
                    // Best-effort nack via immediate ack deadline reset
                }
            }
        }
        return acked;
    }

    /**
     * Validates canonical event envelope, enforces {@code code_intel.processed_events}
     * idempotency, and delegates controlled Stage 4 scan preparation.
     *
     * @return true if processed for the first time, false if duplicate event was skipped
     */
    public boolean processEnvelope(String envelopeJson) {
        JsonNode root;
        try {
            root = objectMapper.readTree(envelopeJson);
        } catch (Exception ex) {
            throw new IllegalArgumentException("Invalid JSON event envelope", ex);
        }
        UUID eventId = UUID.fromString(requireText(root, "eventId"));
        String eventType = requireText(root, "eventType");
        UUID tenantId = UUID.fromString(requireText(root, "tenantId"));
        String correlationId = requireText(root, "correlationId");

        if (!"RepositoryScanRequested".equals(eventType)) {
            return false;
        }

        JsonNode payload = root.path("payload");
        UUID scanJobId = UUID.fromString(requireText(payload, "scanJobId"));

        Boolean shouldRun = tenantJdbcExecutor.executeInTenant(tenantId, "pubsub-scan-consumer", () ->
                processedEventRepository.tryMarkProcessed(eventId));
        if (!Boolean.TRUE.equals(shouldRun)) {
            return false;
        }

        scanExecutionService.executeControlledPreparation(tenantId, scanJobId, correlationId);
        return true;
    }

    private static String requireText(JsonNode node, String field) {
        String value = node.path(field).asText("");
        if (value.isBlank()) {
            throw new IllegalArgumentException("Missing required field '" + field + "' in event envelope");
        }
        return value;
    }
}