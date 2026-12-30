package dev.terraprime.codeintel.web.dto;

import jakarta.validation.constraints.NotEmpty;

import java.util.List;

public record ConnectRepositoriesRequest(
        @NotEmpty List<Long> externalRepositoryIds
) {
}