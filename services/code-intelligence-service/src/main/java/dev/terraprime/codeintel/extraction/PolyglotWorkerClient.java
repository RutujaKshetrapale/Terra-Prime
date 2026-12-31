package dev.terraprime.codeintel.extraction;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.terraprime.codeintel.config.ExtractionWorkerProperties;
import dev.terraprime.codeintel.connector.model.RemoteSourceFile;
import dev.terraprime.codeintel.extraction.model.DtoProperty;
import dev.terraprime.codeintel.extraction.model.EndpointParameter;
import dev.terraprime.codeintel.extraction.model.ExtractedCallSite;
import dev.terraprime.codeintel.extraction.model.ExtractedDtoSchema;
import dev.terraprime.codeintel.extraction.model.ExtractedEndpoint;
import dev.terraprime.codeintel.extraction.model.ExtractionConfidence;
import dev.terraprime.codeintel.extraction.model.ExtractionWarning;
import dev.terraprime.codeintel.extraction.model.FileExtractionResult;
import dev.terraprime.codeintel.extraction.model.FileParseStatus;
import dev.terraprime.codeintel.extraction.model.SourceLanguage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Boundary client delegating Python (LibCST) and TypeScript/JavaScript (TS Compiler API)
 * extraction to the isolated zero-egress {@code polyglot-parser-worker}.
 * Strictly validates all inputs and outputs across the worker trust boundary.
 */
@Component
public class PolyglotWorkerClient {

    private static final Logger log = LoggerFactory.getLogger(PolyglotWorkerClient.class);
    private static final Set<String> VALID_METHODS = Set.of(
            "GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "HEAD", "ALL");

    private final ExtractionWorkerProperties properties;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;

    @Autowired
    public PolyglotWorkerClient(ExtractionWorkerProperties properties, ObjectMapper objectMapper) {
        this(properties, objectMapper, RestClient.builder().baseUrl(properties.baseUrl()).build());
    }

    PolyglotWorkerClient(
            ExtractionWorkerProperties properties,
            ObjectMapper objectMapper,
            RestClient restClient) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.restClient = restClient;
    }

    public List<FileExtractionResult> extractBatch(
            UUID repositoryId,
            String commitSha,
            List<RemoteSourceFile> files) {
        if (files == null || files.isEmpty()) {
            return List.of();
        }
        validateRequestBounds(files);

        Map<String, String> blobShaByPath = new LinkedHashMap<>();
        List<Map<String, Object>> payloadFiles = new ArrayList<>();
        for (RemoteSourceFile f : files) {
            String cleanPath = SourceSanitizer.normalizeAndValidatePath(f.path());
            blobShaByPath.put(cleanPath, f.blobSha());
            payloadFiles.add(Map.of(
                    "path", cleanPath,
                    "content", f.content() != null ? f.content() : "",
                    "blob_sha", f.blobSha() != null ? f.blobSha() : ""
            ));
        }

        Map<String, Object> requestBody = Map.of(
                "repository_id", repositoryId.toString(),
                "commit_sha", commitSha,
                "files", payloadFiles,
                "limits", Map.of(
                        "max_files", properties.maxFiles(),
                        "max_file_bytes", properties.maxFileBytes(),
                        "max_total_bytes", properties.maxTotalBytes(),
                        "timeout_seconds", properties.timeoutSeconds()
                )
        );

        String responseJson = invokeWorker(requestBody);
        return parseAndValidateResponse(responseJson, blobShaByPath);
    }

    private void validateRequestBounds(List<RemoteSourceFile> files) {
        if (files.size() > properties.maxFiles()) {
            throw new IllegalArgumentException(
                    "Worker batch size " + files.size() + " exceeds limit " + properties.maxFiles());
        }
        long totalBytes = 0;
        for (RemoteSourceFile file : files) {
            SourceSanitizer.normalizeAndValidatePath(file.path());
            long size = file.content() != null
                    ? file.content().getBytes(StandardCharsets.UTF_8).length
                    : 0L;
            if (size > properties.maxFileBytes()) {
                throw new IllegalArgumentException(
                        "Source file " + file.path() + " exceeds maxFileBytes " + properties.maxFileBytes());
            }
            totalBytes += size;
            if (totalBytes > properties.maxTotalBytes()) {
                throw new IllegalArgumentException(
                        "Total source payload exceeds maxTotalBytes " + properties.maxTotalBytes());
            }
        }
    }

    private String invokeWorker(Map<String, Object> requestBody) {
        String mode = properties.mode().trim().toLowerCase(Locale.ROOT);
        if ("subprocess".equals(mode)) {
            return invokeSubprocess(requestBody);
        }
        try {
            String resp = restClient.post()
                    .uri("/parse")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(requestBody)
                    .retrieve()
                    .body(String.class);
            if (resp == null || resp.isBlank()) {
                throw new IllegalStateException("Empty response from polyglot-parser-worker");
            }
            return resp;
        } catch (Exception ex) {
            if ("http".equals(mode)) {
                throw new IllegalStateException("polyglot-parser-worker HTTP invocation failed: " + ex.getMessage(), ex);
            }
            log.debug("polyglot-parser-worker HTTP unavailable ({}); falling back to isolated subprocess", ex.getMessage());
            return invokeSubprocess(requestBody);
        }
    }

    private String invokeSubprocess(Map<String, Object> requestBody) {
        Path workerDir = resolveWorkerDirectory();
        String pythonBin = resolvePythonExecutable(workerDir);
        try {
            String payloadJson = objectMapper.writeValueAsString(requestBody);
            ProcessBuilder pb = new ProcessBuilder(pythonBin, "-m", "polyglot_parser_worker");
            pb.directory(workerDir.toFile());
            // Strip parent secrets from worker environment while retaining OS runtime basics
            Map<String, String> env = pb.environment();
            Map<String, String> retained = new LinkedHashMap<>();
            for (String key : List.of("PATH", "Path", "PATHEXT", "SYSTEMROOT", "SystemRoot",
                    "COMSPEC", "ComSpec", "WINDIR", "TEMP", "TMP")) {
                if (env.containsKey(key)) {
                    retained.put(key, env.get(key));
                }
            }
            env.clear();
            env.putAll(retained);
            env.put("PYTHONDONTWRITEBYTECODE", "1");
            env.put("PYTHONUTF8", "1");
            env.put("WORKER_DISABLE_OUTBOUND_SOCKETS", "true");

            Process proc = pb.start();
            try (OutputStream os = proc.getOutputStream()) {
                os.write(payloadJson.getBytes(StandardCharsets.UTF_8));
            }
            // Drain stdout & stderr concurrently before waitFor to prevent OS pipe buffer deadlocks
            java.util.concurrent.CompletableFuture<String> stdoutFuture =
                    java.util.concurrent.CompletableFuture.supplyAsync(() -> readStream(proc.getInputStream()));
            java.util.concurrent.CompletableFuture<String> stderrFuture =
                    java.util.concurrent.CompletableFuture.supplyAsync(() -> readStream(proc.getErrorStream()));

            boolean finished = proc.waitFor(properties.timeoutSeconds() + 10L, TimeUnit.SECONDS);
            if (!finished) {
                proc.destroyForcibly();
                throw new IllegalStateException("polyglot-parser-worker subprocess timed out");
            }
            String stdout = stdoutFuture.join();
            String stderr = stderrFuture.join();
            if (proc.exitValue() != 0) {
                throw new IllegalStateException("polyglot-parser-worker failed (exit "
                        + proc.exitValue() + "): " + SourceSanitizer.sanitizeText(stderr, 240));
            }
            return stdout;
        } catch (IOException | InterruptedException ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("Failed to execute polyglot-parser-worker subprocess", ex);
        }
    }

    private static String readStream(java.io.InputStream is) {
        try {
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            return "";
        }
    }

    private Path resolveWorkerDirectory() {
        Path configured = Path.of(properties.workerDirectory());
        if (configured.isAbsolute()) {
            Path normalized = configured.normalize();
            if (Files.isDirectory(normalized) && Files.exists(normalized.resolve("pyproject.toml"))) {
                return normalized;
            }
            throw new IllegalStateException("Configured polyglot-parser-worker directory not found: " + normalized);
        }
        List<Path> candidates = List.of(
                configured,
                Path.of("..", "..").resolve(configured),
                Path.of("..", "..", "workers", "polyglot-parser-worker")
        );
        for (Path c : candidates) {
            Path normalized = c.toAbsolutePath().normalize();
            if (Files.isDirectory(normalized) && Files.exists(normalized.resolve("pyproject.toml"))) {
                return normalized;
            }
        }
        throw new IllegalStateException("Unable to locate polyglot-parser-worker directory");
    }

    private String resolvePythonExecutable(Path workerDir) {
        Path winVenv = workerDir.resolve(".venv").resolve("Scripts").resolve("python.exe");
        if (Files.isRegularFile(winVenv)) {
            return winVenv.toString();
        }
        Path unixVenv = workerDir.resolve(".venv").resolve("bin").resolve("python");
        if (Files.isRegularFile(unixVenv)) {
            return unixVenv.toString();
        }
        return properties.pythonExecutable();
    }

    List<FileExtractionResult> parseAndValidateResponse(String responseJson, Map<String, String> expectedPaths) {
        try {
            JsonNode root = objectMapper.readTree(responseJson);
            JsonNode fileResultsNode = root.path("file_results");
            if (!fileResultsNode.isArray()) {
                throw new IllegalStateException("Worker response missing 'file_results' array");
            }
            List<FileExtractionResult> results = new ArrayList<>();
            for (JsonNode fileNode : fileResultsNode) {
                String path = SourceSanitizer.normalizeAndValidatePath(fileNode.path("file_path").asText(""));
                if (!expectedPaths.isEmpty() && !expectedPaths.containsKey(path)) {
                    throw new IllegalStateException("Worker returned unexpected file path: " + path);
                }
                SourceLanguage language = parseLanguage(fileNode.path("language").asText("UNKNOWN"));
                FileParseStatus status = parseStatus(fileNode.path("status").asText("FAILED"));
                String contentHash = SourceSanitizer.sanitizeText(fileNode.path("content_sha256").asText(""), 64);
                String parserName = SourceSanitizer.sanitizeText(fileNode.path("parser_name").asText("polyglot-parser-worker"), 80);
                String parserVersion = SourceSanitizer.sanitizeText(fileNode.path("parser_version").asText("0.5.0"), 40);

                List<ExtractedEndpoint> endpoints = new ArrayList<>();
                for (JsonNode ep : fileNode.path("endpoints")) {
                    String method = ep.path("http_method").asText("").toUpperCase(Locale.ROOT);
                    if (!VALID_METHODS.contains(method)) {
                        throw new IllegalStateException("Worker returned invalid HTTP method: " + method);
                    }
                    String route = SourceSanitizer.sanitizeText(ep.path("route_template").asText(""), 256);
                    if (!route.startsWith("/")) {
                        route = "/" + route;
                    }
                    ExtractionConfidence conf = parseConfidence(ep.path("confidence").asText("MEDIUM"));
                    BigDecimal confScore = ep.hasNonNull("confidence_score")
                            ? ep.path("confidence_score").decimalValue()
                            : conf.score();
                    List<EndpointParameter> params = new ArrayList<>();
                    for (JsonNode p : ep.path("parameters")) {
                        params.add(new EndpointParameter(
                                SourceSanitizer.sanitizeText(p.path("name").asText(""), 120),
                                SourceSanitizer.sanitizeText(p.path("location").asText("QUERY"), 16),
                                SourceSanitizer.sanitizeText(p.path("type").asText("string"), 80),
                                p.path("required").asBoolean(true)));
                    }
                    endpoints.add(new ExtractedEndpoint(
                            path,
                            Math.max(ep.path("line").asInt(1), 1),
                            Math.max(ep.path("end_line").asInt(1), 1),
                            language,
                            SourceSanitizer.sanitizeText(ep.path("controller_or_router").asText(""), 120),
                            SourceSanitizer.sanitizeText(ep.path("symbol_name").asText(""), 120),
                            method,
                            route,
                            ep.path("request_dto").isNull() ? null : SourceSanitizer.sanitizeText(ep.path("request_dto").asText(""), 120),
                            ep.path("response_dto").isNull() ? null : SourceSanitizer.sanitizeText(ep.path("response_dto").asText(""), 120),
                            params,
                            conf,
                            confScore,
                            parserName,
                            parserVersion,
                            List.of()));
                }

                List<ExtractedDtoSchema> dtos = new ArrayList<>();
                for (JsonNode dto : fileNode.path("dtos")) {
                    List<DtoProperty> props = new ArrayList<>();
                    for (JsonNode prop : dto.path("properties")) {
                        List<String> constraints = new ArrayList<>();
                        for (JsonNode c : prop.path("constraints")) {
                            constraints.add(SourceSanitizer.sanitizeText(c.asText(""), 80));
                        }
                        props.add(new DtoProperty(
                                SourceSanitizer.sanitizeText(prop.path("name").asText(""), 120),
                                SourceSanitizer.sanitizeText(prop.path("type").asText("unknown"), 120),
                                prop.path("required").asBoolean(true),
                                constraints));
                    }
                    dtos.add(new ExtractedDtoSchema(
                            SourceSanitizer.sanitizeText(dto.path("name").asText(""), 120),
                            path,
                            Math.max(dto.path("line").asInt(1), 1),
                            language,
                            props));
                }

                List<ExtractedCallSite> callSites = new ArrayList<>();
                for (JsonNode cs : fileNode.path("call_sites")) {
                    ExtractionConfidence conf = parseConfidence(cs.path("confidence").asText("MEDIUM"));
                    BigDecimal confScore = cs.hasNonNull("confidence_score")
                            ? cs.path("confidence_score").decimalValue()
                            : conf.score();
                    callSites.add(new ExtractedCallSite(
                            path,
                            Math.max(cs.path("line").asInt(1), 1),
                            language,
                            SourceSanitizer.sanitizeText(cs.path("symbol_name").asText(""), 120),
                            SourceSanitizer.sanitizeText(cs.path("client_library").asText(""), 80),
                            SourceSanitizer.sanitizeText(cs.path("http_method").asText("GET").toUpperCase(Locale.ROOT), 16),
                            SourceSanitizer.sanitizeText(cs.path("target_url_or_path").asText(""), 240),
                            cs.path("resolved_host_hint").isNull()
                                    ? null
                                    : SourceSanitizer.sanitizeText(cs.path("resolved_host_hint").asText(""), 120),
                            conf,
                            confScore,
                            parserName,
                            parserVersion,
                            List.of()));
                }

                List<ExtractionWarning> warnings = new ArrayList<>();
                for (JsonNode w : fileNode.path("warnings")) {
                    warnings.add(new ExtractionWarning(
                            path,
                            Math.max(w.path("line").asInt(1), 1),
                            SourceSanitizer.sanitizeText(w.path("code").asText("WORKER_WARNING"), 64),
                            SourceSanitizer.sanitizeText(w.path("message").asText(""), 250),
                            SourceSanitizer.sanitizeText(w.path("severity").asText("WARNING"), 16)));
                }

                results.add(new FileExtractionResult(
                        path,
                        language,
                        contentHash,
                        expectedPaths.get(path),
                        status,
                        parserName,
                        parserVersion,
                        endpoints,
                        dtos,
                        callSites,
                        warnings,
                        null));
            }
            return results;
        } catch (IllegalStateException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("Invalid extraction output returned by polyglot-parser-worker", ex);
        }
    }

    private static SourceLanguage parseLanguage(String raw) {
        try {
            return SourceLanguage.valueOf(raw.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return SourceLanguage.UNKNOWN;
        }
    }

    private static FileParseStatus parseStatus(String raw) {
        try {
            return FileParseStatus.valueOf(raw.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return FileParseStatus.FAILED;
        }
    }

    private static ExtractionConfidence parseConfidence(String raw) {
        try {
            return ExtractionConfidence.valueOf(raw.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return ExtractionConfidence.MEDIUM;
        }
    }
}
