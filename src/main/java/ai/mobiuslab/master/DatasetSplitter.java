package ai.mobiuslab.master;

import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.MobiusException;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns an uploaded JSONL dataset into task cases with a deterministic, content-seeded 60/20/20 split; rows sharing a
 * {@code group} (alias {@code participant} / {@code subject}) always land in the same split.
 */
public final class DatasetSplitter {

    private DatasetSplitter() {
    }

    /** Parses JSONL rows {input, expected, category, group?} and assigns TRAIN/VALIDATION/HELD_OUT deterministically. */
    public static List<DesignDoc.Task> split(byte[] jsonl) {
        String text = new String(jsonl, StandardCharsets.UTF_8);
        String seed = Json.sha256Hex(text);
        List<JsonNode> rows = new ArrayList<>();
        for (String line : text.split("\\r?\\n")) {
            if (!line.isBlank()) {
                rows.add(Json.tree(line));
            }
        }
        if (rows.isEmpty()) {
            throw MobiusException.invalid("dataset is empty");
        }
        int n = rows.size();
        // Split units: one per group, one per ungrouped row (keyed by its index so ungrouped datasets keep their order).
        Map<String, List<Integer>> units = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            String group = groupOf(rows.get(i));
            units.computeIfAbsent(group == null ? Integer.toString(i) : "group:" + group, k -> new ArrayList<>()).add(i);
        }
        List<String> order = new ArrayList<>(units.keySet());
        order.sort(Comparator.comparing(k -> Json.sha256Hex(seed + ":" + k)));
        int train = (int) Math.round(n * 0.6);
        int validation = (int) Math.round(n * 0.2);
        String[] splits = new String[n];
        int assigned = 0;
        for (String key : order) {
            String split = assigned < train ? "TRAIN" : assigned < train + validation ? "VALIDATION" : "HELD_OUT";
            for (int row : units.get(key)) {
                splits[row] = split;
            }
            assigned += units.get(key).size();
        }
        List<DesignDoc.Task> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            JsonNode row = rows.get(i);
            String category = row.hasNonNull("category") ? row.get("category").asText() : "default";
            out.add(new DesignDoc.Task("t" + (i + 1), splits[i], category, asMap(row.get("input"), "text"),
                    asMap(row.get("expected"), "value")));
        }
        return out;
    }

    /** Group key of a row ({@code group}, else {@code participant}, else {@code subject}), or null when ungrouped. */
    static String groupOf(JsonNode row) {
        for (String field : new String[] {"group", "participant", "subject"}) {
            JsonNode v = row.get(field);
            if (v != null && !v.isNull() && !v.asText().isBlank()) {
                return v.asText();
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(JsonNode node, String wrapKey) {
        if (node == null || node.isNull()) {
            return Map.of();
        }
        if (node.isObject()) {
            return Json.mapper().convertValue(node, LinkedHashMap.class);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put(wrapKey, Json.mapper().convertValue(node, Object.class));
        return m;
    }
}
