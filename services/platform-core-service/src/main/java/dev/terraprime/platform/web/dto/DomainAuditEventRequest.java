package dev.terraprime.platform.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.util.Map;
import java.util.UUID;

public record DomainAuditEventRequest(
        @NotNull UUID tenantId,
        @NotBlank String action,
        @NotBlank String resourceType,
        @NotBlank String resourceId,
        @NotBlank @Pattern(regexp = "SUCCESS|DENIED|FAILURE") String outcome,
        Map<String, Object> metadata
) {
}
