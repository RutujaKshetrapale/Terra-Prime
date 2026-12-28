package dev.terraprime.common.web;

import java.time.Instant;

/**
 * Standard Stage 1 system foundation status payload.
 */
public record SystemStatusResponse(
        String service,
        String status,
        String stage,
        String correlationId,
        Instant timestamp
) {
}
