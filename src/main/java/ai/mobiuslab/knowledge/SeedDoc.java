package ai.mobiuslab.knowledge;

import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.MobiusException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One parsed seed knowledge file: flat YAML frontmatter (scalars and inline lists) plus a Markdown body
 * whose {@code [[seed-id]]} wikilinks reference other seed files.
 *
 * @param seedId stable id from frontmatter {@code id}
 * @param path   classpath-relative path
 * @param kind   PLATFORM_DOC or SKILL
 * @param title  note title
 * @param tags   tags
 * @param fields all frontmatter scalars
 * @param body   Markdown body (wikilinks still as seed ids)
 * @param links  linked seed ids in first-appearance order
 * @param hash   sha256 of the raw file content (seed version)
 */
public record SeedDoc(String seedId, String path, String kind, String title, List<String> tags,
                      Map<String, String> fields, String body, List<String> links, String hash) {

    /** Matches {@code [[target]]} or {@code [[target|label]]}. */
    public static final Pattern WIKILINK = Pattern.compile("\\[\\[([^\\]|]+)(?:\\|[^\\]]*)?]]");

    /** Parses a seed file; throws VALIDATION on missing frontmatter or required keys. */
    public static SeedDoc parse(String path, String raw) {
        String text = raw.replace("\r\n", "\n");
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        if (!text.startsWith("---\n")) {
            throw MobiusException.invalid("seed " + path + " has no frontmatter");
        }
        int end = text.indexOf("\n---", 4);
        if (end < 0) {
            throw MobiusException.invalid("seed " + path + " has unterminated frontmatter");
        }
        Map<String, String> fields = new LinkedHashMap<>();
        List<String> tags = new ArrayList<>();
        for (String line : text.substring(4, end).split("\n")) {
            int c = line.indexOf(':');
            if (line.isBlank() || c < 0) {
                continue;
            }
            String key = line.substring(0, c).strip();
            String value = unquote(line.substring(c + 1).strip());
            if (key.equals("tags") && value.startsWith("[") && value.endsWith("]")) {
                for (String t : value.substring(1, value.length() - 1).split(",")) {
                    if (!t.isBlank()) {
                        tags.add(unquote(t.strip()));
                    }
                }
            } else {
                fields.put(key, value);
            }
        }
        int bodyStart = text.indexOf('\n', end + 1);
        String body = bodyStart < 0 ? "" : text.substring(bodyStart + 1).strip();
        String id = require(fields, "id", path);
        String kind = require(fields, "kind", path);
        if (!kind.equals("PLATFORM_DOC") && !kind.equals("SKILL")) {
            throw MobiusException.invalid("seed " + path + " has unsupported kind " + kind);
        }
        Matcher m = WIKILINK.matcher(body);
        LinkedHashSet<String> links = new LinkedHashSet<>();
        while (m.find()) {
            links.add(m.group(1).strip());
        }
        links.remove(id);
        return new SeedDoc(id, path, kind, require(fields, "title", path), List.copyOf(tags), Map.copyOf(fields), body,
                List.copyOf(links), Json.sha256Hex(text));
    }

    /** Frontmatter value or null. */
    public String field(String key) {
        return fields.get(key);
    }

    private static String require(Map<String, String> fields, String key, String path) {
        String v = fields.get(key);
        if (v == null || v.isBlank()) {
            throw MobiusException.invalid("seed " + path + " is missing '" + key + "'");
        }
        return v;
    }

    private static String unquote(String v) {
        if (v.length() >= 2 && ((v.startsWith("\"") && v.endsWith("\"")) || (v.startsWith("'") && v.endsWith("'")))) {
            return v.substring(1, v.length() - 1).replace("\\\"", "\"");
        }
        return v;
    }
}
