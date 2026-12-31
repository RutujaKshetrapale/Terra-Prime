package dev.terraprime.codeintel.extraction;

import dev.terraprime.codeintel.extraction.model.SourceLanguage;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Enforces Stage 5 source path safety, built-in ignore filters, deterministic SHA-256 hashing,
 * and untrusted text sanitization so malformed or adversarial repo contents cannot inject
 * control characters or traverse workspace boundaries.
 */
public final class SourceSanitizer {

    private static final Set<String> IGNORED_SEGMENTS = Set.of(
            "node_modules", ".git", "target", "build", ".venv", "venv", "dist", "__pycache__"
    );

    private static final Set<String> SUPPORTED_EXTENSIONS = Set.of(
            ".java", ".py", ".ts", ".tsx", ".js", ".jsx", ".mjs", ".cjs", ".yaml", ".yml", ".json"
    );

    private SourceSanitizer() {
    }

    public static String normalizeAndValidatePath(String rawPath) {
        if (rawPath == null || rawPath.isBlank() || rawPath.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("Invalid source file path");
        }
        String unix = rawPath.replace('\\', '/').trim();
        if (unix.startsWith("/") || unix.matches("^[A-Za-z]:.*")) {
            throw new IllegalArgumentException("Absolute source file paths are rejected: " + rawPath);
        }
        String[] parts = unix.split("/");
        StringBuilder rebuilt = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty() || ".".equals(part)) {
                continue;
            }
            if ("..".equals(part)) {
                throw new IllegalArgumentException("Path traversal detected in source path: " + rawPath);
            }
            if (rebuilt.length() > 0) {
                rebuilt.append('/');
            }
            rebuilt.append(part);
        }
        if (rebuilt.isEmpty()) {
            throw new IllegalArgumentException("Empty normalized source path");
        }
        return rebuilt.toString();
    }

    public static boolean isIgnoredPath(String normalizedPath, List<String> terraIgnorePatterns) {
        String lower = normalizedPath.toLowerCase(Locale.ROOT);
        for (String segment : lower.split("/")) {
            if (IGNORED_SEGMENTS.contains(segment)) {
                return true;
            }
        }
        if (lower.endsWith(".min.js") || lower.endsWith(".d.ts") || lower.endsWith(".class") || lower.endsWith(".jar")) {
            return true;
        }
        if (terraIgnorePatterns != null) {
            for (String pattern : terraIgnorePatterns) {
                String p = pattern.trim();
                if (p.isEmpty() || p.startsWith("#")) {
                    continue;
                }
                if (p.endsWith("/") && lower.startsWith(p.toLowerCase(Locale.ROOT))) {
                    return true;
                }
                if (lower.equals(p.toLowerCase(Locale.ROOT)) || lower.endsWith("/" + p.toLowerCase(Locale.ROOT))) {
                    return true;
                }
            }
        }
        return false;
    }

    public static boolean isCandidateSourceOrSpec(String normalizedPath) {
        String lower = normalizedPath.toLowerCase(Locale.ROOT);
        for (String ext : SUPPORTED_EXTENSIONS) {
            if (lower.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }

    public static SourceLanguage detectLanguage(String normalizedPath, String content) {
        String lower = normalizedPath.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".java")) {
            return SourceLanguage.JAVA;
        }
        if (lower.endsWith(".py")) {
            return SourceLanguage.PYTHON;
        }
        if (lower.endsWith(".ts") || lower.endsWith(".tsx")) {
            return SourceLanguage.TYPESCRIPT;
        }
        if (lower.endsWith(".js") || lower.endsWith(".jsx") || lower.endsWith(".mjs") || lower.endsWith(".cjs")) {
            return SourceLanguage.JAVASCRIPT;
        }
        if (isOpenApiSpecFile(lower, content)) {
            return SourceLanguage.OPENAPI;
        }
        return SourceLanguage.UNKNOWN;
    }

    public static boolean isOpenApiSpecFile(String lowerPath, String content) {
        if (!(lowerPath.endsWith(".yaml") || lowerPath.endsWith(".yml") || lowerPath.endsWith(".json"))) {
            return false;
        }
        if (content == null || content.isBlank()) {
            return false;
        }
        String head = content.substring(0, Math.min(content.length(), 1500));
        return head.contains("openapi:") || head.contains("\"openapi\"");
    }

    public static String sha256Hex(String content) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((content != null ? content : "").getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    public static String sanitizeText(String raw, int maxLen) {
        if (raw == null) {
            return "";
        }
        String cleaned = raw.replaceAll("[\\x00-\\x08\\x0b\\x0c\\x0e-\\x1f\\x7f]", " ").trim();
        if (cleaned.length() > maxLen) {
            return cleaned.substring(0, Math.max(maxLen - 3, 1)) + "...";
        }
        return cleaned;
    }
}
