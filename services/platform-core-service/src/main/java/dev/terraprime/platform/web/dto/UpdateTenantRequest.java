package dev.terraprime.platform.web.dto;

import jakarta.validation.constraints.Size;

import java.util.Map;

public record UpdateTenantRequest(
        @Size(min = 2, max = 180)
        String name,
        String planTier,
        Map<String, Object> config
) {
}
