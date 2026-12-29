package dev.terraprime.registry.web.dto;

import dev.terraprime.registry.domain.CriticalityTier;
import dev.terraprime.registry.domain.ServiceLifecycleStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record CreateServiceRequest(
        @NotBlank @Size(min = 2, max = 200) String name,
        @NotBlank
        @Pattern(regexp = "^[a-z0-9][a-z0-9-]{1,98}[a-z0-9]$",
                message = "Slug must contain lowercase alphanumeric characters and hyphens (3-100 chars).")
        String slug,
        @Size(max = 2000) String description,
        UUID ownerTeamId,
        @Size(max = 255) String ownerContact,
        CriticalityTier criticalityTier,
        ServiceLifecycleStatus lifecycleStatus
) {
}
