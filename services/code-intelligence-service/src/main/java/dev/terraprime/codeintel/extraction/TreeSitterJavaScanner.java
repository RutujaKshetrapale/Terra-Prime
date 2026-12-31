package dev.terraprime.codeintel.extraction;

import org.treesitter.TSLanguage;
import org.treesitter.TSNode;
import org.treesitter.TSParser;
import org.treesitter.TSTree;
import org.treesitter.TreeSitterJava;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

/**
 * Tree-sitter Java structural CST pre-scanner and syntax-error detector.
 * Filters files lacking controller/client markers and preserves structural diagnostics
 * when malformed files prevent full JavaParser AST resolution.
 */
@Component
public class TreeSitterJavaScanner {

    private static final Logger log = LoggerFactory.getLogger(TreeSitterJavaScanner.class);
    private final TSLanguage javaLanguage;

    public TreeSitterJavaScanner() {
        TSLanguage lang = null;
        try {
            lang = new TreeSitterJava();
        } catch (Throwable ex) {
            log.warn("Tree-sitter Java native library unavailable; falling back to JavaParser-only mode: {}",
                    ex.getMessage());
        }
        this.javaLanguage = lang;
    }

    public ScanOutcome inspect(String source) {
        boolean looksApiOrClient = containsApiOrClientMarkers(source);
        if (javaLanguage == null) {
            return new ScanOutcome(true, looksApiOrClient, false, 1, "tree-sitter-unavailable");
        }
        TSParser parser = new TSParser();
        parser.setLanguage(javaLanguage);
        TSTree tree = parser.parseString(null, source);
        if (tree == null || tree.getRootNode() == null) {
            return new ScanOutcome(true, looksApiOrClient, true, 1, "Null Tree-sitter root node");
        }
        TSNode root = tree.getRootNode();
        boolean hasError = root.hasError();
        int errorLine = hasError ? findFirstErrorLine(root) : 0;
        boolean hasClassOrInterface = containsNodeType(root, "class_declaration")
                || containsNodeType(root, "interface_declaration")
                || containsNodeType(root, "record_declaration");
        return new ScanOutcome(
                hasClassOrInterface || looksApiOrClient,
                looksApiOrClient,
                hasError,
                Math.max(errorLine, 1),
                hasError ? "Tree-sitter detected Java syntax error near line " + Math.max(errorLine, 1) : "OK");
    }

    private static boolean containsApiOrClientMarkers(String source) {
        if (source == null) {
            return false;
        }
        return source.contains("Controller")
                || source.contains("Mapping")
                || source.contains("FeignClient")
                || source.contains("RestClient")
                || source.contains("WebClient")
                || source.contains("RestTemplate")
                || source.contains("record ")
                || source.contains("class ");
    }

    private static int findFirstErrorLine(TSNode node) {
        if ("ERROR".equals(node.getType()) || node.isMissing()) {
            return node.getStartPoint().getRow() + 1;
        }
        int childCount = node.getChildCount();
        for (int i = 0; i < childCount; i++) {
            TSNode child = node.getChild(i);
            if (child != null && (child.hasError() || "ERROR".equals(child.getType()) || child.isMissing())) {
                int found = findFirstErrorLine(child);
                if (found > 0) {
                    return found;
                }
            }
        }
        return node.getStartPoint().getRow() + 1;
    }

    private static boolean containsNodeType(TSNode node, String targetType) {
        if (targetType.equals(node.getType())) {
            return true;
        }
        int childCount = node.getNamedChildCount();
        for (int i = 0; i < childCount; i++) {
            TSNode child = node.getNamedChild(i);
            if (child != null && containsNodeType(child, targetType)) {
                return true;
            }
        }
        return false;
    }

    static String sliceNode(String source, TSNode node) {
        byte[] bytes = source.getBytes(StandardCharsets.UTF_8);
        int start = Math.max(0, node.getStartByte());
        int end = Math.min(bytes.length, node.getEndByte());
        if (end <= start) {
            return "";
        }
        return new String(bytes, start, end - start, StandardCharsets.UTF_8);
    }

    public record ScanOutcome(
            boolean relevantForJavaParser,
            boolean containsApiOrClientHints,
            boolean hasSyntaxErrors,
            int firstErrorLine,
            String diagnosticSummary
    ) {
    }
}
