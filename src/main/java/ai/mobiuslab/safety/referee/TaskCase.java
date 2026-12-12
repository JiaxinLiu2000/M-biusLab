package ai.mobiuslab.safety.referee;

import java.util.Map;
import java.util.Objects;

/** One evaluation task with its input and the expected answer data used by criteria. */
public record TaskCase(String id, Split split, String category, Map<String, Object> input, Map<String, Object> expected) {

    public TaskCase {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(split, "split");
        input = input == null ? Map.of() : input;
        expected = expected == null ? Map.of() : expected;
    }
}
