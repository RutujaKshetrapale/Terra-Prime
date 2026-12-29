package dev.terraprime.platform.web.dto;

import dev.terraprime.platform.domain.PlatformRole;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record AddMemberRequest(
        @NotBlank
        @Size(max = 120)
        String userId,

        @NotBlank
        @Email
        String email,

        @Size(max = 180)
        String displayName,

        @NotNull
        PlatformRole role
) {
}
