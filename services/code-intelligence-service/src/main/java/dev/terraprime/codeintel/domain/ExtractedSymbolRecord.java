package dev.terraprime.codeintel.domain;

import dev.terraprime.codeintel.extraction.model.ExtractionConfidence;
import dev.terraprime.codeintel.extraction.model.SourceLanguage;
import dev.terraprime.codeintel.extraction.model.SymbolKind;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record ExtractedSymbolRecord(
        UUID id,
        UUID tenantId,
        UUID repositoryId,
        UUID scanJobId,
        String commitSha,
        String filePath,
        SourceLanguage language,
        SymbolKind symbolKind,
        String symbolName,
        String httpMethod,
        String routeTemplate,
        String controllerOrRouter,
        int lineNumber,
        ExtractionConfidence confidence,
        BigDecimal confidenceScore,
        String parserName,
        String parserVersion,
        Map<String, Object> metadata,
        String symbolFingerprint,
        Instant createdAt,
        Instant updatedAt
) {
}
