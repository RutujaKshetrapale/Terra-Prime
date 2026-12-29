package dev.terraprime.registry.web.dto;

import dev.terraprime.registry.domain.SpecFormat;

import java.util.UUID;

public record ApiSpecificationResponse(
        UUID apiId,
        UUID versionId,
        String versionLabel,
        String sourceOpenApiVersion,
        String canonicalOpenApiVersion,
        SpecFormat sourceFormat,
        String contentHash,
        String canonicalSpecification,
        String sourceSpecification
) {
}
