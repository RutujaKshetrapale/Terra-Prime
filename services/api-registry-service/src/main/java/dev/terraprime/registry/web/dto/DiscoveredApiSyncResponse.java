package dev.terraprime.registry.web.dto;

import java.util.List;
import java.util.UUID;

public record DiscoveredApiSyncResponse(
        UUID serviceId,
        UUID apiId,
        UUID versionId,
        boolean deduplicated,
        int endpointCount,
        List<String> duplicateCandidates,
        List<String> warnings
) {
}
