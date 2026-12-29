package dev.terraprime.platform.web.dto;

import jakarta.validation.constraints.NotBlank;

import java.util.Map;
import java.util.UUID;

public record AuthAuditEventRequest(
        @NotBlank String action,
        @NotBlank String outcome,
        String actorId,
        UUID tenantId,
        Map<String, Object> metadata
) {
}
