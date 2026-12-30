package dev.terraprime.codeintel.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record GitHubCallbackRequest(
        @NotNull @Positive Long installationId,
        String setupAction,
        @NotBlank String state,
        Boolean autoConnectRepositories
) {
}