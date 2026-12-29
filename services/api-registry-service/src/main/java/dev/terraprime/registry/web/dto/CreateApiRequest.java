package dev.terraprime.registry.web.dto;

import dev.terraprime.registry.domain.ApiLifecycleStatus;
import dev.terraprime.registry.domain.ApiType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record CreateApiRequest(
        @NotNull UUID serviceId,
        @NotBlank @Size(min = 2, max = 200) String name,
        @NotBlank
        @Pattern(regexp = "^[a-z0-9][a-z0-9-]{1,98}[a-z0-9]$",
                message = "Slug must contain lowercase alphanumeric characters and hyphens (3-100 chars).")
        String slug,
        @Size(max = 2000) String description,
        ApiType apiType,
        ApiLifecycleStatus lifecycleStatus,
        UUID ownerTeamId,
        @Size(max = 255) String ownerContact
) {
}
