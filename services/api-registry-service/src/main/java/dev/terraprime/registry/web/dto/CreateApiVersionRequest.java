package dev.terraprime.registry.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateApiVersionRequest(
        @NotBlank
        @Size(min = 1, max = 80)
        @Pattern(regexp = "^[a-zA-Z0-9._+-]{1,80}$",
                message = "Version label may contain letters, numbers, '.', '-', '_', and '+'.")
        String versionLabel,
        @NotBlank String specification
) {
}
