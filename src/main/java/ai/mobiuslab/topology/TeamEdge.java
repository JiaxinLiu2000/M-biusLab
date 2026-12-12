package ai.mobiuslab.topology;

import java.time.Duration;
import java.util.List;

/**
 * A many-to-many data edge between agents.
 *
 * @param payloadSchema   JSON schema validated against the transformed payload, or null
 * @param transforms      transform names applied in order (may be empty)
 * @param timeout         barrier / k-of-n deadline and sync run timeout, or null for none
 * @param allowPartial    on timeout fire with whatever arrived
 * @param fallbackAgentId on timeout without allowPartial, route the partial payload here
 */
public record TeamEdge(String id, List<String> from, List<String> to, String payloadSchema, List<String> transforms,
                       ActivationPolicy activation, boolean async, Duration timeout, boolean allowPartial,
                       String fallbackAgentId) {

    public TeamEdge {
        from = from == null ? List.of() : List.copyOf(from);
        to = to == null ? List.of() : List.copyOf(to);
        transforms = transforms == null ? List.of() : List.copyOf(transforms);
        if (activation == null) {
            activation = ActivationPolicy.each();
        }
    }
}
