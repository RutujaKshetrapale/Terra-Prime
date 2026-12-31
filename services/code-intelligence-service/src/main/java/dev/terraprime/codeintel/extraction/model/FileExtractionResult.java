package dev.terraprime.codeintel.extraction.model;

import java.util.List;

public record FileExtractionResult(
        String filePath,
        SourceLanguage language,
        String contentSha256,
        String blobSha,
        FileParseStatus status,
        String parserName,
        String parserVersion,
        List<ExtractedEndpoint> endpoints,
        List<ExtractedDtoSchema> dtos,
        List<ExtractedCallSite> callSites,
        List<ExtractionWarning> warnings,
        String openApiSpecContent
) {
}
