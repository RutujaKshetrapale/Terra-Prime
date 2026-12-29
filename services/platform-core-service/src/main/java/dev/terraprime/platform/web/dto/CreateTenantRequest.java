package dev.terraprime.platform.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.Map;

public record CreateTenantRequest(
        @NotBlank
        @Pattern(regexp = "^[a-z0-9][a-z0-9-]{2,60}$", message = "Slug must be lowercase alphanumeric with hyphens")
        String slug,

        @NotBlank
        @Size(min = 2, max = 180)
        String name,

        String planTier,
        Map<String, Object> config,
        Boolean startInProvisioning
) {
}
