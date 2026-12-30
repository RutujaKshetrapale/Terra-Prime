package dev.terraprime.codeintel.domain;

import java.time.Instant;
import java.util.UUID;

public record WebhookDeliveryRecord(
        String deliveryId,
        UUID tenantId,
        String provider,
        String eventType,
        String action,
        Long externalInstallationId,
        String payloadSha256,
        WebhookProcessingStatus processingStatus,
        Instant receivedAt,
        Instant processedAt,
        String failureReason
) {
}