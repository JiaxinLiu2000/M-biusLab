package ai.mobiuslab.runtime;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Lab tools an agent may use while a genome that is not its active one is executing — evolution candidates,
 * which the referee runs through {@link AgentRunner#runGenome}. Without this, a candidate that adds a lab node
 * (e.g. an agent-written code module) is denied on every task, because the permission policy only knows the
 * agent's active genome, so such an edit could never be measured and never kept.
 *
 * <p>Grants are reference counted: parallel task runs of the same candidate share them, and the last run to
 * finish removes them. Only tools named by the candidate genome's own permissions are granted, and that genome
 * has already passed the safety gate and the evolution gate.</p>
 */
@Component
public class RunningGenomes {

    private final Map<String, Map<String, AtomicInteger>> grants = new ConcurrentHashMap<>();

    /** Grants {@code tools} to the agent until the returned handle is closed. */
    public AutoCloseable open(String agentId, Set<String> tools) {
        if (agentId == null || tools == null || tools.isEmpty()) {
            return () -> { };
        }
        Map<String, AtomicInteger> perAgent = grants.computeIfAbsent(agentId, a -> new ConcurrentHashMap<>());
        tools.forEach(t -> perAgent.computeIfAbsent(t, x -> new AtomicInteger()).incrementAndGet());
        return () -> {
            tools.forEach(t -> perAgent.computeIfPresent(t, (x, n) -> n.decrementAndGet() > 0 ? n : null));
            grants.computeIfPresent(agentId, (a, m) -> m.isEmpty() ? null : m);
        };
    }

    /** True when a genome currently executing for this agent grants the tool. */
    public boolean permits(String agentId, String toolId) {
        Map<String, AtomicInteger> perAgent = grants.get(agentId);
        return perAgent != null && perAgent.containsKey(toolId);
    }
}
