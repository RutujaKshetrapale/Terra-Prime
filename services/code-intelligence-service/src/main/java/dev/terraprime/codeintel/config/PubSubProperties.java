package dev.terraprime.codeintel.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.codeintel.pubsub")
public record PubSubProperties(
        boolean enabled,
        String projectId,
        String emulatorHost,
        long outboxPollMs,
        long consumerPollMs,
        boolean autoCreateResources
) {
    public PubSubProperties {
        if (projectId == null || projectId.isBlank()) {
            projectId = "terra-prime-local";
        }
        if (outboxPollMs <= 0) {
            outboxPollMs = 500;
        }
        if (consumerPollMs <= 0) {
            consumerPollMs = 500;
        }
    }
}