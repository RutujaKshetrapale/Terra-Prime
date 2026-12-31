package dev.terraprime.registry.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public record DiscoveredApiSyncRequest(
        @NotNull UUID repositoryId,
        @NotBlank String repositoryFullName,
        @NotBlank @Pattern(regexp = "^[a-z0-9-]{2,100}$") String serviceSlug,
        @NotBlank @Size(max = 200) String serviceName,
        String primaryLanguage,
        @NotBlank @Pattern(regexp = "^[a-z0-9-]{2,100}$") String apiSlug,
        @NotBlank @Size(max = 200) String apiName,
        @NotBlank @Pattern(regexp = "^[a-zA-Z0-9._+-]{1,80}$") String versionLabel,
        @NotBlank String gitCommitSha,
        String gitBranch,
        @NotBlank String specSource,
        @NotBlank String specification,
        List<Map<String, Object>> sourceEvidence
) {
}
