package dev.terraprime.codeintel.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.codeintel.worker")
public record ExtractionWorkerProperties(
        String mode,
        String baseUrl,
        String pythonExecutable,
        String workerDirectory,
        int maxFiles,
        int maxFileBytes,
        int maxTotalBytes,
        int timeoutSeconds
) {
    public ExtractionWorkerProperties {
        if (mode == null || mode.isBlank()) {
            mode = "auto";
        }
        if (baseUrl == null || baseUrl.isBlank()) {
            baseUrl = "http://localhost:8090";
        }
        if (pythonExecutable == null || pythonExecutable.isBlank()) {
            pythonExecutable = "python";
        }
        if (workerDirectory == null || workerDirectory.isBlank()) {
            workerDirectory = "workers/polyglot-parser-worker";
        }
        if (maxFiles <= 0) {
            maxFiles = 500;
        }
        if (maxFileBytes <= 0) {
            maxFileBytes = 2 * 1024 * 1024;
        }
        if (maxTotalBytes <= 0) {
            maxTotalBytes = 20 * 1024 * 1024;
        }
        if (timeoutSeconds <= 0) {
            timeoutSeconds = 30;
        }
    }
}
