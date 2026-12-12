package ai.mobiuslab.uiext;

import ai.mobiuslab.common.Json;
import ai.mobiuslab.visual.SvgSanitizer;
import com.fasterxml.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Hard, model-free checks for a proposed frontend extension; returns every violated rule as a reason. */
public final class ExtensionValidator {

    /** Allowed extension folder names. */
    public static final Pattern EXTENSION_ID = Pattern.compile("[a-z0-9-]{3,40}");
    /** Maximum number of files per extension. */
    public static final int MAX_FILES = 20;
    /** Maximum total size (UTF-8 bytes) per extension. */
    public static final int MAX_BYTES = 200 * 1024;
    /** Allowed file extensions. */
    public static final Set<String> ALLOWED_SUFFIXES = Set.of(".tsx", ".ts", ".css", ".json", ".svg");
    /** Allowed manifest slots. */
    public static final Set<String> SLOTS = Set.of("panel", "canvas-overlay", "page");

    private static final Pattern SPECIFIER = Pattern.compile(
            "(?:\\bfrom\\s*|\\bimport\\s*\\(\\s*|\\bimport\\s+|\\brequire\\s*\\(\\s*|@import\\s+(?:url\\()?\\s*)['\"`]([^'\"`]+)['\"`]");
    private static final Pattern CORE_SPEC = Pattern.compile("(^|/)(src/)?core(/|$)|^@/core|^~/core");

    private record Rule(String id, Pattern pattern, String reason) {
    }

    private static final List<Rule> RULES = List.of(
            new Rule("eval", Pattern.compile("\\beval\\s*\\("), "eval() is forbidden"),
            new Rule("new-function", Pattern.compile("\\bnew\\s+Function\\b"), "new Function() is forbidden"),
            new Rule("dangerous-html", Pattern.compile("dangerouslySetInnerHTML"), "dangerouslySetInnerHTML is forbidden"),
            new Rule("cookie", Pattern.compile("document\\s*\\.\\s*cookie"), "document.cookie is forbidden"),
            new Rule("core-storage", Pattern.compile(
                    "localStorage\\s*(?:\\.\\s*(?:setItem|removeItem)\\s*\\(\\s*['\"`]mobius\\.core"
                            + "|\\[\\s*['\"`]mobius\\.core[^\\]]*\\]\\s*=(?!=))"),
                    "writing localStorage keys starting with mobius.core is forbidden"),
            new Rule("fetch-absolute", Pattern.compile("\\bfetch\\s*\\(\\s*(?!['\"`]/api/)"),
                    "fetch() must use a relative /api/ URL literal"),
            new Rule("xhr-absolute", Pattern.compile("\\.open\\s*\\(\\s*['\"`]\\w+['\"`]\\s*,\\s*(?!['\"`]/api/)"),
                    "XMLHttpRequest.open() must use a relative /api/ URL literal"),
            new Rule("xhr-absolute", Pattern.compile("XMLHttpRequest[\\s\\S]*\\.open\\s*\\(\\s*[^'\"`\\s]"),
                    "XMLHttpRequest.open() must use a relative /api/ URL literal"),
            new Rule("websocket-absolute", Pattern.compile("\\bnew\\s+WebSocket\\s*\\(\\s*(?!['\"`]/api/)"),
                    "WebSocket must use a relative /api/ URL literal"),
            new Rule("eventsource-absolute", Pattern.compile("\\bnew\\s+EventSource\\s*\\(\\s*(?!['\"`]/api/)"),
                    "EventSource must use a relative /api/ URL literal"),
            new Rule("location-assign", Pattern.compile(
                    "\\b(?:window|document|globalThis|self|top)\\s*\\.\\s*location(?:\\s*\\.\\s*href)?\\s*=(?!=)"
                            + "|\\blocation\\s*\\.\\s*(?:href\\s*=(?!=)|assign\\s*\\(|replace\\s*\\()"),
                    "assigning window.location is forbidden"),
            new Rule("script-tag", Pattern.compile("<\\s*script", Pattern.CASE_INSENSITIVE), "<script> is forbidden"),
            new Rule("iframe-tag", Pattern.compile("<\\s*iframe", Pattern.CASE_INSENSITIVE), "<iframe> is forbidden"));

    private final SvgSanitizer svg = new SvgSanitizer();

    /** Validates an extension proposal; an empty list means every hard rule passed. */
    public List<String> validate(String extensionId, Map<String, String> files) {
        List<String> reasons = new ArrayList<>();
        if (extensionId == null || !EXTENSION_ID.matcher(extensionId).matches()) {
            reasons.add("extensionId must match [a-z0-9-]{3,40} [uiext.id]");
        }
        if (files == null || files.isEmpty()) {
            reasons.add("no files [uiext.files]");
            return reasons;
        }
        if (files.size() > MAX_FILES) {
            reasons.add("too many files: " + files.size() + " > " + MAX_FILES + " [uiext.files]");
        }
        long total = 0;
        for (Map.Entry<String, String> e : new TreeMap<>(files).entrySet()) {
            String path = e.getKey();
            String content = e.getValue() == null ? "" : e.getValue();
            total += content.getBytes(StandardCharsets.UTF_8).length;
            String norm = normalize(path);
            if (norm == null) {
                reasons.add(path + ": path must be relative and stay inside the extension folder [uiext.path]");
                continue;
            }
            String lower = norm.toLowerCase(Locale.ROOT);
            if (ALLOWED_SUFFIXES.stream().noneMatch(lower::endsWith)) {
                reasons.add(path + ": only .tsx/.ts/.css/.json/.svg files are allowed [uiext.suffix]");
                continue;
            }
            if (lower.endsWith(".svg")) {
                try {
                    svg.sanitize(content);
                } catch (SvgSanitizer.SvgRejectedException ex) {
                    reasons.add(path + ": unsafe SVG: " + String.join("; ", ex.reasons()) + " [uiext.svg]");
                }
                continue;
            }
            checkImports(norm, content, reasons);
            for (Rule r : RULES) {
                if (r.pattern().matcher(content).find()) {
                    reasons.add(path + ": " + r.reason() + " [uiext." + r.id() + "]");
                }
            }
        }
        if (total > MAX_BYTES) {
            reasons.add("total size " + total + " bytes exceeds " + MAX_BYTES + " [uiext.size]");
        }
        if (!files.containsKey("index.tsx")) {
            reasons.add("index.tsx (default-exported React component) is required [uiext.index]");
        }
        checkManifest(extensionId, files.get("manifest.json"), reasons);
        return reasons.stream().distinct().toList();
    }

    /** Normalized relative path inside the extension folder, or null when absolute or escaping. */
    static String normalize(String path) {
        if (path == null || path.isBlank() || path.indexOf('\0') >= 0 || path.contains(":")
                || path.startsWith("/") || path.startsWith("\\")) {
            return null;
        }
        String unix = path.replace('\\', '/');
        Path p = Path.of("ext").resolve(unix).normalize();
        if (!p.startsWith("ext") || p.getNameCount() < 2) {
            return null;
        }
        return Path.of("ext").relativize(p).toString().replace('\\', '/');
    }

    private static void checkImports(String file, String content, List<String> reasons) {
        Matcher m = SPECIFIER.matcher(content);
        String dir = file.contains("/") ? file.substring(0, file.lastIndexOf('/') + 1) : "";
        while (m.find()) {
            String spec = m.group(1);
            if (CORE_SPEC.matcher(spec).find()) {
                reasons.add(file + ": importing the protected core (" + spec + ") is forbidden [uiext.core-import]");
            }
            if (spec.startsWith("/") || spec.matches("^[a-zA-Z][a-zA-Z0-9+.-]*:.*")) {
                reasons.add(file + ": absolute import " + spec + " is forbidden [uiext.import-escape]");
            } else if (spec.startsWith(".") && normalize(dir + spec + (spec.endsWith("/") ? "x" : "")) == null) {
                reasons.add(file + ": import " + spec + " escapes the extension folder [uiext.import-escape]");
            }
        }
    }

    private static void checkManifest(String extensionId, String manifest, List<String> reasons) {
        if (manifest == null) {
            reasons.add("manifest.json {id, title, slot, description} is required [uiext.manifest]");
            return;
        }
        try {
            JsonNode n = Json.mapper().readTree(manifest);
            if (!n.path("id").asText("").equals(extensionId)) {
                reasons.add("manifest.json id must equal the extensionId [uiext.manifest]");
            }
            if (n.path("title").asText("").isBlank()) {
                reasons.add("manifest.json title is required [uiext.manifest]");
            }
            if (!SLOTS.contains(n.path("slot").asText(""))) {
                reasons.add("manifest.json slot must be one of " + SLOTS + " [uiext.manifest]");
            }
        } catch (Exception e) {
            reasons.add("manifest.json is not valid JSON [uiext.manifest]");
        }
    }
}
