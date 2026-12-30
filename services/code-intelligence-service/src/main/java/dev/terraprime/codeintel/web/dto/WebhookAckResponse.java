package dev.terraprime.codeintel.web.dto;

public record WebhookAckResponse(
        String deliveryId,
        String eventType,
        String status,
        String message
) {
}