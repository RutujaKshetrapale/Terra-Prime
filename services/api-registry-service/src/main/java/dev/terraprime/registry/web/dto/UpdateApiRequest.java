package dev.terraprime.registry.web.dto;

import dev.terraprime.registry.domain.ApiLifecycleStatus;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record UpdateApiRequest(
        @Size(min = 2, max = 200) String name,
        @Size(max = 2000) String description,
        UUID ownerTeamId,
        @Size(max = 255) String ownerContact,
        ApiLifecycleStatus lifecycleStatus,
        @NotNull @Min(0) Long version
) {
}
