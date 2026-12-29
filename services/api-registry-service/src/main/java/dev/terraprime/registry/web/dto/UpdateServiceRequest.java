package dev.terraprime.registry.web.dto;

import dev.terraprime.registry.domain.CriticalityTier;
import dev.terraprime.registry.domain.ServiceLifecycleStatus;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record UpdateServiceRequest(
        @Size(min = 2, max = 200) String name,
        @Size(max = 2000) String description,
        UUID ownerTeamId,
        @Size(max = 255) String ownerContact,
        CriticalityTier criticalityTier,
        ServiceLifecycleStatus lifecycleStatus,
        @NotNull @Min(0) Long version
) {
}
