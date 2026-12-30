package dev.terraprime.codeintel.events;

import dev.terraprime.codeintel.config.PubSubProperties;
import dev.terraprime.codeintel.repository.CodeIntelOutboxRepository;
import dev.terraprime.common.tenant.TenantJdbcExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Polls unpublished domain events from {@code code_intel.outbox_events} and publishes
 * canonical envelopes to Google Cloud Pub/Sub (or Pub/Sub emulator locally).
 */
@Component
public class CodeIntelOutboxPoller {

    private static final Logger log = LoggerFactory.getLogger(CodeIntelOutboxPoller.class);

    private final PubSubProperties properties;
    private final CodeIntelOutboxRepository outboxRepository;
    private final TenantJdbcExecutor tenantJdbcExecutor;
    private final PubSubTransport pubSubTransport;

    public CodeIntelOutboxPoller(
            PubSubProperties properties,
            CodeIntelOutboxRepository outboxRepository,
            TenantJdbcExecutor tenantJdbcExecutor,
            PubSubTransport pubSubTransport) {
        this.properties = properties;
        this.outboxRepository = outboxRepository;
        this.tenantJdbcExecutor = tenantJdbcExecutor;
        this.pubSubTransport = pubSubTransport;
    }

    @Scheduled(fixedDelayString = "${app.codeintel.pubsub.outbox-poll-ms:500}")
    public void scheduledRelay() {
        if (!properties.enabled()) {
            return;
        }
        relayBatch(25);
    }

    public int relayBatch(int batchSize) {
        List<CodeIntelOutboxRepository.OutboxEventRow> rows = outboxRepository.fetchUnpublished(batchSize);
        int publishedCount = 0;
        for (CodeIntelOutboxRepository.OutboxEventRow row : rows) {
            try {
                String topic = PubSubTopicMapper.topicForEventType(row.eventType());
                String orderingKey = "tenant:" + row.tenantId() + ":" + row.aggregateType().toLowerCase() + ":" + row.aggregateId();
                pubSubTransport.publish(
                        topic,
                        orderingKey,
                        row.payloadJson(),
                        Map.of(
                                "eventId", row.id().toString(),
                                "eventType", row.eventType(),
                                "tenantId", row.tenantId().toString(),
                                "correlationId", row.correlationId()
                        ));
                tenantJdbcExecutor.executeInTenant(row.tenantId(), "outbox-relay", () -> {
                    outboxRepository.markPublished(row.tenantId(), row.id());
                    return null;
                });
                publishedCount++;
            } catch (Exception ex) {
                log.warn("Failed to publish outbox event {} ({}): {}",
                        row.id(), row.eventType(), ex.getMessage());
                tenantJdbcExecutor.executeInTenant(row.tenantId(), "outbox-relay", () -> {
                    outboxRepository.incrementRetry(row.tenantId(), row.id());
                    return null;
                });
            }
        }
        return publishedCount;
    }
}