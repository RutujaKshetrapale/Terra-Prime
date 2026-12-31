package dev.terraprime.codeintel.web.dto;

import dev.terraprime.codeintel.domain.ExtractedSymbolRecord;
import dev.terraprime.codeintel.domain.RepositoryScanJobRecord;
import dev.terraprime.codeintel.domain.ScanFileHashRecord;

import java.util.List;

public record ScanExtractionDetailsResponse(
        RepositoryScanJobRecord scanJob,
        List<ScanFileHashRecord> fileHashes,
        List<ExtractedSymbolRecord> symbols
) {
}
