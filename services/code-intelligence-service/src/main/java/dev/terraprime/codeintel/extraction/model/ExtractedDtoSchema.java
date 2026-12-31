package dev.terraprime.codeintel.extraction.model;

import java.util.List;

public record ExtractedDtoSchema(
        String name,
        String filePath,
        int line,
        SourceLanguage language,
        List<DtoProperty> properties
) {
}
