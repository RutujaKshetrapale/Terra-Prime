package dev.terraprime.codeintel.extraction.model;

import java.math.BigDecimal;
import java.util.List;

public record ExtractedCallSite(
        String filePath,
        int line,
        SourceLanguage language,
        String symbolName,
        String clientLibrary,
        String httpMethod,
        String targetUrlOrPath,
        String resolvedHostHint,
        ExtractionConfidence confidence,
        BigDecimal confidenceScore,
        String parserName,
        String parserVersion,
        List<String> warnings
) {
}
