package ai.mobiuslab.topology;

import java.util.Map;
import java.util.function.UnaryOperator;

/** Named payload transforms applied on edges (CodeFunction adapters may register here). */
public interface TransformRegistry {

    /** Registers or replaces a transform. */
    void register(String name, UnaryOperator<Map<String, Object>> fn);

    /** Applies the named transform; throws VALIDATION if unknown. */
    Map<String, Object> apply(String name, Map<String, Object> payload);
}
