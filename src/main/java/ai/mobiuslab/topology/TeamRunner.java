package ai.mobiuslab.topology;

import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.SourceKind;
import ai.mobiuslab.monitor.Span;
import ai.mobiuslab.runtime.AgentInvocation;
import ai.mobiuslab.runtime.AgentRunResult;
import ai.mobiuslab.runtime.AgentRunner;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Runs one trace synchronously through a specific (not necessarily active) topology version. The topology is
 * loaded into {@link DefaultTopologyEngine} under an isolated key, so activation semantics (EACH/ALL/K_OF_N/BATCH,
 * transforms, schemas, timeouts) are exactly those of live routing. The trace id is derived from
 * (topologyId, entryAgentId, input), so downstream invocation ids are deterministic and completed results are
 * memoised: a retry with the same arguments returns the same outputs without re-running agents.
 */
@Service
public class TeamRunner {

    /** Per-process epoch so persisted message ids from a previous process never suppress a fresh run. */
    private static final String EPOCH = Long.toString(System.nanoTime(), 36);

    private final TopologyService topologies;
    private final DefaultTopologyEngine engine;
    private final AgentRunner runner;
    private final MonitorBus monitor;
    private final Cache<String, Map<String, Object>> results = Caffeine.newBuilder().maximumSize(10_000)
            .expireAfterWrite(Duration.ofHours(6)).build();
    private final Map<String, Object> inFlight = new ConcurrentHashMap<>();

    /** Creates the runner; the agent runner is lazy to avoid a bean cycle with the runtime module. */
    public TeamRunner(TopologyService topologies, DefaultTopologyEngine engine, @Lazy AgentRunner runner,
                      MonitorBus monitor) {
        this.topologies = topologies;
        this.engine = engine;
        this.runner = runner;
        this.monitor = monitor;
    }

    /**
     * Executes one trace starting at {@code entryAgentId} and returns the outputs of the reachable terminal members
     * (members without outgoing edges) keyed by agentId; on timeout returns what arrived, or throws when nothing did.
     */
    public Map<String, Object> runOnce(String topologyId, String entryAgentId, Map<String, Object> input, Duration timeout) {
        TeamTopology topology = topologies.get(topologyId);
        if (topology == null) {
            throw MobiusException.notFound("topology", topologyId);
        }
        Map<String, Object> in = input == null ? Map.of() : input;
        String traceId = traceId(topologyId, entryAgentId, in);
        Map<String, Object> cached = results.getIfPresent(traceId);
        if (cached != null) {
            return cached;
        }
        synchronized (inFlight.computeIfAbsent(traceId, k -> new Object())) {
            try {
                cached = results.getIfPresent(traceId);
                if (cached != null) {
                    return cached;
                }
                Map<String, Object> out = execute(topology, entryAgentId, in, traceId, timeout);
                results.put(traceId, out);
                return out;
            } finally {
                inFlight.remove(traceId);
            }
        }
    }

    /** Deterministic trace id of a run (stable within a process). */
    public static String traceId(String topologyId, String entryAgentId, Map<String, Object> input) {
        return "tr_" + Json.sha256Hex(topologyId + "|" + entryAgentId + "|" + Json.sha256(input) + "|" + EPOCH)
                .substring(0, 32);
    }

    /** Terminal members reachable from the entry agent (the entry itself when it has no outgoing edge). */
    public static Set<String> reachableTerminals(TeamTopology t, String entryAgentId) {
        Set<String> seen = new HashSet<>();
        Deque<String> todo = new ArrayDeque<>();
        todo.add(entryAgentId);
        Set<String> terminals = new LinkedHashSet<>();
        while (!todo.isEmpty()) {
            String a = todo.poll();
            if (!seen.add(a)) {
                continue;
            }
            boolean out = false;
            for (TeamEdge e : t.edges()) {
                if (e.from().contains(a)) {
                    out = true;
                    todo.addAll(e.to());
                }
            }
            if (!out) {
                terminals.add(a);
            }
        }
        return terminals;
    }

    private Map<String, Object> execute(TeamTopology topology, String entry, Map<String, Object> input, String traceId,
                                        Duration timeout) {
        Set<String> expected = reachableTerminals(topology, entry);
        Map<String, Object> outputs = new LinkedHashMap<>();
        ReentrantLock lock = new ReentrantLock();
        Condition changed = lock.newCondition();
        String key = "teamrun:" + topology.id() + ":" + traceId;
        try (Span span = monitor.start(SourceKind.TOPOLOGY, "team:" + topology.teamId(), entry,
                "team run " + topology.id() + " trace " + traceId)) {
            engine.loadIsolated(key, topology, (agentId, output) -> {
                if (!expected.contains(agentId)) {
                    return;
                }
                lock.lock();
                try {
                    outputs.putIfAbsent(agentId, output);
                    changed.signalAll();
                } finally {
                    lock.unlock();
                }
            });
            engine.setRootInput(key, traceId, input);
            String[] entryFailure = new String[1];
            try {
                String invocationId = DefaultTopologyEngine.deterministicId("entry:" + topology.id(), traceId, entry, "0");
                Thread.ofVirtual().name("team-run-entry").start(() -> {
                    AgentRunResult r;
                    try {
                        r = runner.run(entry, new AgentInvocation(invocationId, traceId, input, "team:" + topology.id()));
                    } catch (RuntimeException e) {
                        r = null;
                        signalFailure(lock, changed, entryFailure, e.getClass().getSimpleName() + ": " + e.getMessage());
                    }
                    if (r != null && r.ok()) {
                        engine.onAgentCompleted(key, entry, traceId, r.output());
                    } else if (r != null) {
                        signalFailure(lock, changed, entryFailure, r.status() + ": " + r.error());
                    }
                });
                long deadline = System.nanoTime() + timeout.toNanos();
                lock.lock();
                try {
                    while (outputs.size() < expected.size() && entryFailure[0] == null) {
                        long left = deadline - System.nanoTime();
                        if (left <= 0) {
                            break;
                        }
                        changed.await(left, TimeUnit.NANOSECONDS);
                    }
                    if (entryFailure[0] != null) {
                        throw new MobiusException(ErrorCode.EXTERNAL_FAILURE, "team run " + topology.id()
                                + " entry agent " + entry + " failed: " + entryFailure[0]);
                    }
                    if (outputs.isEmpty()) {
                        throw new MobiusException(ErrorCode.EXTERNAL_FAILURE, "team run " + topology.id()
                                + " produced no terminal output within " + timeout);
                    }
                    span.ok(outputs.size() + "/" + expected.size() + " terminal outputs");
                    return Map.copyOf(outputs);
                } finally {
                    lock.unlock();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new MobiusException(ErrorCode.EXTERNAL_FAILURE, "team run interrupted");
            } finally {
                engine.stop(key);
            }
        }
    }

    private static void signalFailure(ReentrantLock lock, Condition changed, String[] slot, String reason) {
        lock.lock();
        try {
            slot[0] = reason;
            changed.signalAll();
        } finally {
            lock.unlock();
        }
    }
}
