package dev.terraprime.codeintel.events;

import java.util.List;
import java.util.Map;

public interface PubSubTransport {

    void ensureTopicsAndSubscriptions();

    void publish(String topic, String orderingKey, String payloadJson, Map<String, String> attributes);

    List<PulledMessage> pull(String subscription, int maxMessages);

    void acknowledge(String subscription, List<String> ackIds);

    void modifyAckDeadline(String subscription, List<String> ackIds, int ackDeadlineSeconds);

    record PulledMessage(
            String ackId,
            String messageId,
            String payloadJson,
            Map<String, String> attributes,
            int deliveryAttempt
    ) {
    }
}