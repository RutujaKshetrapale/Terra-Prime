package dev.terraprime.codeintel.extraction.model;

public record ExtractionWarning(
        String filePath,
        int line,
        String code,
        String message,
        String severity
) {
}
