package dev.terraprime.codeintel.extraction;

import dev.terraprime.codeintel.connector.model.RemoteSourceFile;
import dev.terraprime.codeintel.domain.ExtractedSymbolRecord;
import dev.terraprime.codeintel.domain.RepositoryScanJobRecord;
import dev.terraprime.codeintel.domain.ScanFileHashRecord;
import dev.terraprime.codeintel.domain.ScanType;
import dev.terraprime.codeintel.extraction.model.ExtractedCallSite;
import dev.terraprime.codeintel.extraction.model.ExtractedDtoSchema;
import dev.terraprime.codeintel.extraction.model.ExtractedEndpoint;
import dev.terraprime.codeintel.extraction.model.ExtractionConfidence;
import dev.terraprime.codeintel.extraction.model.ExtractionWarning;
import dev.terraprime.codeintel.extraction.model.FileExtractionResult;
import dev.terraprime.codeintel.extraction.model.FileParseStatus;
import dev.terraprime.codeintel.extraction.model.RepositoryExtractionResult;
import dev.terraprime.codeintel.extraction.model.SourceLanguage;
import dev.terraprime.codeintel.extraction.model.SymbolKind;
import dev.terraprime.codeintel.repository.ExtractedSymbolRepository;
import dev.terraprime.codeintel.repository.ScanFileHashRepository;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Coordinates incremental file hashing, Java + Polyglot worker extraction, and
 * idempotent persistence in {@code code_intel.scan_file_hashes} and {@code code_intel.extracted_symbols}.
 */
@Component
public class CodeExtractionCoordinator {

    private final JavaApiExtractor javaApiExtractor;
    private final PolyglotWorkerClient polyglotWorkerClient;
    private final ScanFileHashRepository fileHashRepository;
    private final ExtractedSymbolRepository symbolRepository;

    public CodeExtractionCoordinator(
            JavaApiExtractor javaApiExtractor,
            PolyglotWorkerClient polyglotWorkerClient,
            ScanFileHashRepository fileHashRepository,
            ExtractedSymbolRepository symbolRepository) {
        this.javaApiExtractor = javaApiExtractor;
        this.polyglotWorkerClient = polyglotWorkerClient;
        this.fileHashRepository = fileHashRepository;
        this.symbolRepository = symbolRepository;
    }

    /**
     * Evaluates incoming snapshot files against cached hashes, parses changed/new files,
     * and returns both the delta extraction result and the full repository symbol snapshot.
     * Persistence must be called inside a tenant-scoped RLS transaction via {@link #persistExtraction}.
     */
    public PreparedExtraction prepareExtraction(
            RepositoryScanJobRecord scanJob,
            List<RemoteSourceFile> snapshotFiles,
            Map<String, ScanFileHashRecord> existingHashes) {

        List<String> deletedPaths = new ArrayList<>();
        Set<String> seenActivePaths = new HashSet<>();

        List<RemoteSourceFile> toParseJava = new ArrayList<>();
        List<RemoteSourceFile> toParseWorker = new ArrayList<>();
        List<RemoteSourceFile> openApiSpecs = new ArrayList<>();
        List<FileExtractionResult> immediateResults = new ArrayList<>();

        int filesSkipped = 0;

        for (RemoteSourceFile file : snapshotFiles) {
            String cleanPath = SourceSanitizer.normalizeAndValidatePath(file.path());
            if (file.deleted()) {
                deletedPaths.add(cleanPath);
                continue;
            }
            seenActivePaths.add(cleanPath);

            String content = file.content() != null ? file.content() : "";
            String contentHash = SourceSanitizer.sha256Hex(content);
            SourceLanguage lang = SourceSanitizer.detectLanguage(cleanPath, content);

            if (scanJob.scanType() == ScanType.INCREMENTAL) {
                ScanFileHashRecord cached = existingHashes.get(cleanPath);
                if (cached != null
                        && contentHash.equals(cached.contentSha256())
                        && cached.parseStatus() == FileParseStatus.PARSED) {
                    filesSkipped++;
                    continue;
                }
            }

            RemoteSourceFile sanitizedFile = new RemoteSourceFile(
                    cleanPath, file.blobSha(), file.sizeBytes(), content, false);
            switch (lang) {
                case JAVA -> toParseJava.add(sanitizedFile);
                case PYTHON, TYPESCRIPT, JAVASCRIPT -> toParseWorker.add(sanitizedFile);
                case OPENAPI -> openApiSpecs.add(sanitizedFile);
                default -> immediateResults.add(new FileExtractionResult(
                        cleanPath,
                        SourceLanguage.UNKNOWN,
                        contentHash,
                        file.blobSha(),
                        FileParseStatus.UNSUPPORTED,
                        "code-intel-router",
                        "0.5.0",
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(new ExtractionWarning(
                                cleanPath, 1, "UNSUPPORTED_FILE",
                                "Skipped unsupported file extension: " + cleanPath, "INFO")),
                        null));
            }
        }

        // On FULL scans, any previously hashed path absent from the current snapshot was deleted
        if (scanJob.scanType() == ScanType.FULL) {
            for (String existingPath : existingHashes.keySet()) {
                if (!seenActivePaths.contains(existingPath)) {
                    deletedPaths.add(existingPath);
                }
            }
        }

        List<FileExtractionResult> parsedResults = new ArrayList<>(immediateResults);

        for (RemoteSourceFile javaFile : toParseJava) {
            parsedResults.add(javaApiExtractor.extract(
                    javaFile.path(), javaFile.blobSha(), javaFile.content()));
        }

        if (!toParseWorker.isEmpty()) {
            parsedResults.addAll(polyglotWorkerClient.extractBatch(
                    scanJob.repositoryId(), scanJob.requestedCommitSha(), toParseWorker));
        }

        for (RemoteSourceFile specFile : openApiSpecs) {
            String contentHash = SourceSanitizer.sha256Hex(specFile.content());
            parsedResults.add(new FileExtractionResult(
                    specFile.path(),
                    SourceLanguage.OPENAPI,
                    contentHash,
                    specFile.blobSha(),
                    FileParseStatus.PARSED,
                    "openapi-spec-detector",
                    "0.5.0",
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    specFile.content()));
        }

        int filesScanned = 0;
        int filesUnsupported = 0;
        int filesFailed = 0;
        List<ExtractionWarning> allWarnings = new ArrayList<>();
        for (FileExtractionResult res : parsedResults) {
            allWarnings.addAll(res.warnings());
            switch (res.status()) {
                case PARSED -> filesScanned++;
                case UNSUPPORTED -> filesUnsupported++;
                case FAILED -> filesFailed++;
            }
        }

        RepositoryExtractionResult repoResult = new RepositoryExtractionResult(
                scanJob.repositoryId(),
                scanJob.requestedCommitSha(),
                snapshotFiles.size(),
                filesScanned,
                filesSkipped,
                deletedPaths.size(),
                filesUnsupported,
                filesFailed,
                parsedResults,
                allWarnings);

        return new PreparedExtraction(repoResult, deletedPaths);
    }

    /**
     * Persists file hashes, extracted symbols, and deleted-file removals inside an active
     * tenant-scoped RLS transaction.
     */
    public void persistExtraction(
            UUID tenantId,
            RepositoryScanJobRecord scanJob,
            PreparedExtraction prepared) {

        if (!prepared.deletedPaths().isEmpty()) {
            symbolRepository.deleteByFilePaths(tenantId, scanJob.repositoryId(), prepared.deletedPaths());
            fileHashRepository.deleteByFilePaths(tenantId, scanJob.repositoryId(), prepared.deletedPaths());
        }

        for (FileExtractionResult fileRes : prepared.result().fileResults()) {
            List<ExtractedSymbolRepository.SymbolWriteItem> symbols = toSymbolWriteItems(fileRes);
            symbolRepository.replaceSymbolsForFile(
                    tenantId,
                    scanJob.repositoryId(),
                    scanJob.id(),
                    scanJob.requestedCommitSha(),
                    fileRes.filePath(),
                    symbols);

            String summaryHash = SourceSanitizer.sha256Hex(
                    fileRes.contentSha256() + ":" + fileRes.status() + ":" + symbols.size());
            fileHashRepository.upsert(
                    tenantId,
                    scanJob.repositoryId(),
                    fileRes.filePath(),
                    fileRes.language(),
                    fileRes.contentSha256(),
                    fileRes.blobSha(),
                    scanJob.requestedCommitSha(),
                    scanJob.id(),
                    fileRes.status(),
                    summaryHash);
        }
    }

    public List<ExtractedSymbolRecord> loadRepositorySymbols(
            UUID tenantId,
            UUID repositoryId,
            SymbolKind kind) {
        return symbolRepository.findAllByRepositoryAndKind(tenantId, repositoryId, kind);
    }

    private static List<ExtractedSymbolRepository.SymbolWriteItem> toSymbolWriteItems(FileExtractionResult fileRes) {
        List<ExtractedSymbolRepository.SymbolWriteItem> items = new ArrayList<>();

        for (ExtractedEndpoint ep : fileRes.endpoints()) {
            Map<String, Object> meta = new LinkedHashMap<>();
            if (ep.requestDto() != null) {
                meta.put("requestDto", ep.requestDto());
            }
            if (ep.responseDto() != null) {
                meta.put("responseDto", ep.responseDto());
            }
            meta.put("parameters", ep.parameters());
            meta.put("endLine", ep.endLine());
            items.add(new ExtractedSymbolRepository.SymbolWriteItem(
                    ep.language(),
                    SymbolKind.ENDPOINT,
                    ep.symbolName(),
                    ep.httpMethod(),
                    ep.routeTemplate(),
                    ep.controllerOrRouter(),
                    ep.line(),
                    ep.confidence(),
                    ep.confidenceScore(),
                    ep.parserName(),
                    ep.parserVersion(),
                    meta));
        }

        for (ExtractedDtoSchema dto : fileRes.dtos()) {
            items.add(new ExtractedSymbolRepository.SymbolWriteItem(
                    dto.language(),
                    SymbolKind.DTO_SCHEMA,
                    dto.name(),
                    null,
                    null,
                    null,
                    dto.line(),
                    ExtractionConfidence.HIGH,
                    ExtractionConfidence.HIGH.score(),
                    fileRes.parserName(),
                    fileRes.parserVersion(),
                    Map.of("properties", dto.properties())));
        }

        for (ExtractedCallSite cs : fileRes.callSites()) {
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("clientLibrary", cs.clientLibrary());
            if (cs.resolvedHostHint() != null) {
                meta.put("resolvedHostHint", cs.resolvedHostHint());
            }
            items.add(new ExtractedSymbolRepository.SymbolWriteItem(
                    cs.language(),
                    SymbolKind.CONSUMER_CALL_SITE,
                    cs.symbolName(),
                    cs.httpMethod(),
                    cs.targetUrlOrPath(),
                    cs.clientLibrary(),
                    cs.line(),
                    cs.confidence(),
                    cs.confidenceScore(),
                    cs.parserName(),
                    cs.parserVersion(),
                    meta));
        }

        for (ExtractionWarning warn : fileRes.warnings()) {
            items.add(new ExtractedSymbolRepository.SymbolWriteItem(
                    fileRes.language(),
                    SymbolKind.WARNING,
                    warn.code(),
                    null,
                    null,
                    null,
                    warn.line(),
                    ExtractionConfidence.LOW,
                    ExtractionConfidence.LOW.score(),
                    fileRes.parserName(),
                    fileRes.parserVersion(),
                    Map.of("severity", warn.severity(), "message", warn.message())));
        }

        return items;
    }

    public record PreparedExtraction(
            RepositoryExtractionResult result,
            List<String> deletedPaths
    ) {
    }
}
