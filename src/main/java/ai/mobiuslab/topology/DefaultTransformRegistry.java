package ai.mobiuslab.topology;

import ai.mobiuslab.common.MobiusException;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;

/** Thread-safe transform registry with built-ins: identity, merge (flatten per-agent maps), dedupe. */
@Component
public class DefaultTransformRegistry implements TransformRegistry {

    private final Map<String, UnaryOperator<Map<String, Object>>> transforms = new ConcurrentHashMap<>();

    /** Creates the registry with built-in transforms. */
    public DefaultTransformRegistry() {
        transforms.put("identity", p -> p);
        transforms.put("merge", DefaultTransformRegistry::merge);
        transforms.put("dedupe", DefaultTransformRegistry::dedupe);
    }

    @Override
    public void register(String name, UnaryOperator<Map<String, Object>> fn) {
        transforms.put(name, fn);
    }

    @Override
    public Map<String, Object> apply(String name, Map<String, Object> payload) {
        UnaryOperator<Map<String, Object>> fn = transforms.get(name);
        if (fn == null) {
            throw MobiusException.invalid("unknown transform: " + name);
        }
        Map<String, Object> out = fn.apply(payload);
        return out == null ? Map.of() : out;
    }

    /** Flattens map values one level (later keys win); non-map values are kept under their key. */
    @SuppressWarnings("unchecked")
    static Map<String, Object> merge(Map<String, Object> payload) {
        Map<String, Object> out = new LinkedHashMap<>();
        payload.forEach((k, v) -> {
            if (v instanceof Map<?, ?> m) {
                out.putAll((Map<String, Object>) m);
            } else {
                out.put(k, v);
            }
        });
        return out;
    }

    /** Removes duplicate elements inside list values and entries whose value duplicates an earlier entry. */
    static Map<String, Object> dedupe(Map<String, Object> payload) {
        Map<String, Object> out = new LinkedHashMap<>();
        List<Object> seen = new ArrayList<>();
        payload.forEach((k, v) -> {
            Object value = v instanceof List<?> l ? new ArrayList<>(new LinkedHashSet<>(l)) : v;
            if (!(v instanceof List<?>) && seen.contains(value)) {
                return;
            }
            seen.add(value);
            out.put(k, value);
        });
        return out;
    }
}
