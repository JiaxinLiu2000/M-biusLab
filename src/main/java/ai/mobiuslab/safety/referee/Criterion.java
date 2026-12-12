package ai.mobiuslab.safety.referee;

import java.util.Map;
import java.util.Objects;

/**
 * One scoring criterion. {@code category} null or "*" applies to every task category.
 * Config keys: field (output key, default "answer"), expectedKey (default = field), value (literal expected),
 * pattern (REGEX), tolerance / relative (NUMERIC_TOLERANCE), path (JSON_FIELD, dotted), values (CONTAINS_ALL),
 * ignoreCase (EXACT/CONTAINS_ALL), rubric + models (PANEL).
 */
public record Criterion(String id, String category, Kind kind, Map<String, Object> config, double weight) {

    /** Criterion evaluation strategy. */
    public enum Kind { EXACT, REGEX, NUMERIC_TOLERANCE, JSON_FIELD, CONTAINS_ALL, PANEL }

    public Criterion {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(kind, "kind");
        config = config == null ? Map.of() : config;
        if (weight <= 0) {
            weight = 1.0;
        }
    }

    /** True when the criterion applies to a task category. */
    public boolean appliesTo(String taskCategory) {
        return category == null || "*".equals(category) || category.equals(taskCategory);
    }
}
