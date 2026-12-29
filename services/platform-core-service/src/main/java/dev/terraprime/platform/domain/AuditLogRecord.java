package dev.terraprime.platform.domain;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record AuditLogRecord(
        UUID id,
        UUID tenantId,
        String actorId,
        String actorType,
        String action,
        String resourceType,
        String resourceId,
        String outcome,
        String correlationId,
        Map<String, Object> metadata,
        Instant recordedAt
) {
}
