package dev.terraprime.codeintel.web.dto;

import dev.terraprime.codeintel.connector.ConnectorProvider;
import jakarta.validation.constraints.NotNull;

public record ConnectInstallationRequest(
        @NotNull ConnectorProvider provider,
        Long externalInstallationId,
        String apiBaseUrl,
        Boolean autoConnectRepositories
) {
}