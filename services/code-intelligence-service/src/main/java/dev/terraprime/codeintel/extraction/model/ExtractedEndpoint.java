package dev.terraprime.codeintel.extraction.model;

import java.math.BigDecimal;
import java.util.List;

public record ExtractedEndpoint(
        String filePath,
        int line,
        int endLine,
        SourceLanguage language,
        String controllerOrRouter,
        String symbolName,
        String httpMethod,
        String routeTemplate,
        String requestDto,
        String responseDto,
        List<EndpointParameter> parameters,
        ExtractionConfidence confidence,
        BigDecimal confidenceScore,
        String parserName,
        String parserVersion,
        List<String> warnings
) {
}
