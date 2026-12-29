package dev.terraprime.registry.web.dto;

import dev.terraprime.registry.domain.ApiRecord;
import dev.terraprime.registry.domain.ApiVersionRecord;

import java.util.List;
import java.util.Map;

public record RegistryOverviewResponse(
        long totalServices,
        long totalApis,
        Map<String, Long> lifecycleDistribution,
        List<ApiRecord> recentlyUpdatedApis,
        List<ApiVersionRecord> recentSpecificationUploads
) {
}
