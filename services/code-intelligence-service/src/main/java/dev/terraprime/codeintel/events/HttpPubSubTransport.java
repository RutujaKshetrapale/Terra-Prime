package dev.terraprime.codeintel.events;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.terraprime.codeintel.config.PubSubProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pub/Sub REST transport targeting the local Google Cloud Pub/Sub Emulator
 * ({@code PUBSUB_EMULATOR_HOST}) or Google Cloud Pub/Sub v1 REST API.
 */
@Component
public class HttpPubSubTransport implements PubSubTransport {

    private static final Logger log = LoggerFactory.getLogger(HttpPubSubTransport.class);

    private final PubSubProperties properties;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;
    private volatile boolean initialized = false;

    @Autowired
    public HttpPubSubTransport(PubSubProperties properties, ObjectMapper objectMapper) {
        this(properties, objectMapper, buildClient(properties));
    }

    HttpPubSubTransport(PubSubProperties properties, ObjectMapper objectMapper, RestClient restClient) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.restClient = restClient;
    }

    private static RestClient buildClient(PubSubProperties properties) {
        String baseUrl;
        String emulatorHost = properties.emulatorHost();
        if (emulatorHost != null && !emulatorHost.isBlank()) {
            baseUrl = emulatorHost.startsWith("http") ? emulatorHost.trim() : "http://" + emulatorHost.trim();
        } else {
            baseUrl = "https://pubsub.googleapis.com";
        }
        return RestClient.builder().baseUrl(baseUrl).build();
    }

    @Override
    public synchronized void ensureTopicsAndSubscriptions() {
        if (initialized || !properties.enabled() || !properties.autoCreateResources()) {
            return;
        }
        List<String> topics = List.of(
                PubSubTopicMapper.TOPIC_INSTALLATION,
                PubSubTopicMapper.TOPIC_REPOSITORY,
                PubSubTopicMapper.TOPIC_SCAN_CMD,
                PubSubTopicMapper.TOPIC_SCAN_CMD_DLQ,
                PubSubTopicMapper.TOPIC_SCAN_EVT
        );
        for (String topic : topics) {
            createTopicIfAbsent(topic);
        }
        createSubscriptionIfAbsent(
                PubSubTopicMapper.SUB_SCAN_WORKER,
                PubSubTopicMapper.TOPIC_SCAN_CMD,
                PubSubTopicMapper.TOPIC_SCAN_CMD_DLQ);
        createSubscriptionIfAbsent(
                PubSubTopicMapper.TOPIC_SCAN_CMD_DLQ + ".sub",
                PubSubTopicMapper.TOPIC_SCAN_CMD_DLQ,
                null);
        initialized = true;
    }

    @Override
    public void publish(String topic, String orderingKey, String payloadJson, Map<String, String> attributes) {
        ensureTopicsAndSubscriptions();
        String base64Data = Base64.getEncoder().encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("data", base64Data);
        if (attributes != null && !attributes.isEmpty()) {
            message.put("attributes", attributes);
        }
        if (orderingKey != null && !orderingKey.isBlank()) {
            message.put("orderingKey", orderingKey);
        }

        restClient.post()
                .uri("/v1/projects/{project}/topics/{topic}:publish", properties.projectId(), topic)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("messages", List.of(message)))
                .retrieve()
                .toBodilessEntity();
    }

    @Override
    public List<PulledMessage> pull(String subscription, int maxMessages) {
        ensureTopicsAndSubscriptions();
        String body = restClient.post()
                .uri("/v1/projects/{project}/subscriptions/{sub}:pull", properties.projectId(), subscription)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("maxMessages", Math.min(Math.max(maxMessages, 1), 20)))
                .retrieve()
                .body(String.class);
        if (body == null || body.isBlank()) {
            return List.of();
        }
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode received = root.path("receivedMessages");
            if (!received.isArray() || received.isEmpty()) {
                return List.of();
            }
            List<PulledMessage> messages = new ArrayList<>();
            for (JsonNode item : received) {
                String ackId = item.path("ackId").asText("");
                JsonNode msg = item.path("message");
                String messageId = msg.path("messageId").asText("");
                String dataB64 = msg.path("data").asText("");
                String payloadJson = dataB64.isBlank()
                        ? "{}"
                        : new String(Base64.getDecoder().decode(dataB64), StandardCharsets.UTF_8);
                Map<String, String> attrs = new LinkedHashMap<>();
                JsonNode attrsNode = msg.path("attributes");
                if (attrsNode.isObject()) {
                    attrsNode.fields().forEachRemaining(e -> attrs.put(e.getKey(), e.getValue().asText("")));
                }
                int deliveryAttempt = item.path("deliveryAttempt").asInt(1);
                messages.add(new PulledMessage(ackId, messageId, payloadJson, attrs, deliveryAttempt));
            }
            return messages;
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to parse Pub/Sub pull response", ex);
        }
    }

    @Override
    public void acknowledge(String subscription, List<String> ackIds) {
        if (ackIds == null || ackIds.isEmpty()) {
            return;
        }
        restClient.post()
                .uri("/v1/projects/{project}/subscriptions/{sub}:acknowledge", properties.projectId(), subscription)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("ackIds", ackIds))
                .retrieve()
                .toBodilessEntity();
    }

    @Override
    public void modifyAckDeadline(String subscription, List<String> ackIds, int ackDeadlineSeconds) {
        if (ackIds == null || ackIds.isEmpty()) {
            return;
        }
        restClient.post()
                .uri("/v1/projects/{project}/subscriptions/{sub}:modifyAckDeadline", properties.projectId(), subscription)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("ackIds", ackIds, "ackDeadlineSeconds", Math.max(ackDeadlineSeconds, 0)))
                .retrieve()
                .toBodilessEntity();
    }

    private void createTopicIfAbsent(String topic) {
        try {
            restClient.put()
                    .uri("/v1/projects/{project}/topics/{topic}", properties.projectId(), topic)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of())
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().value() != 409) {
                log.debug("Topic creation check for {} returned HTTP {}", topic, ex.getStatusCode().value());
            }
        } catch (Exception ex) {
            log.debug("Failed to pre-create Pub/Sub topic {}: {}", topic, ex.getMessage());
        }
    }

    private void createSubscriptionIfAbsent(String subscription, String topic, String deadLetterTopic) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("topic", "projects/" + properties.projectId() + "/topics/" + topic);
        body.put("ackDeadlineSeconds", 30);
        if (deadLetterTopic != null && !deadLetterTopic.isBlank()) {
            body.put("deadLetterPolicy", Map.of(
                    "deadLetterTopic", "projects/" + properties.projectId() + "/topics/" + deadLetterTopic,
                    "maxDeliveryAttempts", 5
            ));
        }
        try {
            restClient.put()
                    .uri("/v1/projects/{project}/subscriptions/{sub}", properties.projectId(), subscription)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().value() != 409) {
                log.debug("Subscription creation check for {} returned HTTP {}", subscription, ex.getStatusCode().value());
            }
        } catch (Exception ex) {
            log.debug("Failed to pre-create Pub/Sub subscription {}: {}", subscription, ex.getMessage());
        }
    }
}