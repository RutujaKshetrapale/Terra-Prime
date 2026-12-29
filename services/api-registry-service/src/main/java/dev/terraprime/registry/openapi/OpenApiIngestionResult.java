package dev.terraprime.registry.openapi;

import dev.terraprime.registry.domain.SpecFormat;
import dev.terraprime.registry.domain.ValidationStatus;

import java.util.List;

public record OpenApiIngestionResult(
        SpecFormat sourceFormat,
        String sourceOpenApiVersion,
        String canonicalOpenApiVersion,
        String sourceSpec,
        String canonicalJson,
        String contentHash,
        ValidationStatus validationStatus,
        List<String> warnings,
        List<ExtractedEndpoint> endpoints
) {
}
