package dev.terraprime.codeintel.web.dto;

public record CreateGitHubInstallSessionRequest(
        String apiBaseUrl,
        String webBaseUrl
) {
}