package ai.mobiuslab.llm;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A typed decision question answered by the decision model. {@code instructions} and criteria values may be a
 * String or any JSON-serializable object/list.
 */
public sealed interface DecisionQuestion {

    /** Wire type name: "noul", "choice" or "score". */
    String type();

    /** The question text or structured instructions. */
    Object instructions();

    /** Yes/no question; criteria keys "true"/"false" (optional). Answer: probability of yes. */
    record Noul(Object instructions, Map<String, Object> criteria) implements DecisionQuestion {
        public String type() {
            return "noul";
        }
    }

    /** Pick one option (max 255); criteria maps option -> description (nullable values). */
    record Choice(Object instructions, LinkedHashMap<String, Object> criteria) implements DecisionQuestion {
        public String type() {
            return "choice";
        }
    }

    /** Ordered rubric levels (2..10); answer is a probability-weighted level index. */
    record Score(Object instructions, List<Object> criteria) implements DecisionQuestion {
        public String type() {
            return "score";
        }
    }
}
