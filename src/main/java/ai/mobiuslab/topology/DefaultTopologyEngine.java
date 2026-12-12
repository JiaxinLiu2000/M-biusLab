package ai.mobiuslab.topology;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.MonitorEvent;
import ai.mobiuslab.monitor.SourceKind;
import ai.mobiuslab.monitor.Span;
import ai.mobiuslab.runtime.AgentInvocation;
import ai.mobiuslab.runtime.AgentRunResult;
import ai.mobiuslab.runtime.AgentRunner;
import com.fasterxml.jackson.databind.JsonNode;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Routes agent completions along a team's edges. Barrier (ALL) and K_OF_N state is kept per
 * (team, edge, trace) and fires exactly once via an atomic flag; BATCH buffers per (team, edge) under a
 * lock that is never held while running agents. Downstream runs use deterministic invocation ids and
 * deterministic message ids, so re-delivered completions do not re-run agents.
 */
@Service
public class DefaultTopologyEngine implements TopologyEngine {

    private static final Logger log = LoggerFactory.getLogger(DefaultTopologyEngine.class);
    private static final JsonSchemaFactory SCHEMAS = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012);
    /** Payload key carrying the trace's original task input to every downstream member. */
    public static final String ROOT_INPUT_KEY = "_input";

    private final TopologyService topologies;
    private final AgentRunner runner;
    private final AgentMessageBus bus;
    private final ProgressBoard progress;
    private final TransformRegistry transforms;
    private final MonitorBus monitor;
    private final TopologyProperties props;

    private final Map<String, TeamTopology> teams = new ConcurrentHashMap<>();
    private final Map<String, java.util.function.BiConsumer<String, Map<String, Object>>> observers = new ConcurrentHashMap<>();
    private final Cache<String, Barrier> barriers;
    private final Cache<String, Map<String, Object>> rootInputs;
    private final Map<String, BatchBuffer> batches = new ConcurrentHashMap<>();
    private final Map<String, JsonSchema> schemaCache = new ConcurrentHashMap<>();
    private final ScheduledExecutorService timers;
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();

    /** Creates the engine; the runner is lazy to avoid a bean cycle with the runtime module. */
    public DefaultTopologyEngine(TopologyService topologies, @Lazy AgentRunner runner, AgentMessageBus bus,
                                 ProgressBoard progress, TransformRegistry transforms, MonitorBus monitor,
                                 TopologyProperties props) {
        this.topologies = topologies;
        this.runner = runner;
        this.bus = bus;
        this.progress = progress;
        this.transforms = transforms;
        this.monitor = monitor;
        this.props = props;
        this.barriers = Caffeine.newBuilder().expireAfterAccess(props.stateTtl()).build();
        this.rootInputs = Caffeine.newBuilder().expireAfterAccess(props.stateTtl()).build();
        this.timers = Executors.newScheduledThreadPool(props.schedulerThreads(),
                Thread.ofPlatform().name("topology-timer-", 0).daemon(true).factory());
    }

    /**
     * Records the original task input of a trace; every edge firing of that trace then carries it as
     * {@link #ROOT_INPUT_KEY} next to the upstream outputs (first registration wins).
     */
    public void setRootInput(String teamId, String traceId, Map<String, Object> input) {
        if (teamId == null || traceId == null || input == null) {
            return;
        }
        Map<String, Object> clean = new LinkedHashMap<>(input);
        clean.remove(ROOT_INPUT_KEY);
        rootInputs.asMap().putIfAbsent(teamId + "|" + traceId, Collections.unmodifiableMap(clean));
    }

    /** Per-trace state of an ALL or K_OF_N edge. */
    private static final class Barrier {
        final Map<String, Map<String, Object>> outputs = new ConcurrentHashMap<>();
        final AtomicBoolean fired = new AtomicBoolean();
        final AtomicBoolean timerArmed = new AtomicBoolean();
        volatile ScheduledFuture<?> timer;
    }

    /** Pending items of a BATCH edge. */
    private static final class BatchBuffer {
        final ReentrantLock lock = new ReentrantLock();
        final List<Map<String, Object>> items = new ArrayList<>();
        final AtomicLong seq = new AtomicLong();
        ScheduledFuture<?> timer;
    }

    @Override
    public void start(String teamId) {
        TeamTopology t = topologies.active(teamId);
        if (t == null) {
            throw MobiusException.notFound("active topology of team", teamId);
        }
        load(t);
    }

    /** Starts (or replaces) routing for the given topology. */
    public void load(TeamTopology topology) {
        teams.put(topology.teamId(), topology);
        monitor.emit(MonitorEvent.of(SourceKind.TOPOLOGY, "team:" + topology.teamId(), null, EventType.STATE_CHANGE,
                "topology " + topology.id() + " started").withTarget(topology.id()));
        log.info("Topology engine started team {} with {} edges", topology.teamId(), topology.edges().size());
    }

    /** Starts routing under {@code key} (replacing the topology's teamId) and reports every completion to the observer. */
    public void loadIsolated(String key, TeamTopology topology,
                             java.util.function.BiConsumer<String, Map<String, Object>> observer) {
        observers.put(key, observer);
        teams.put(key, new TeamTopology(topology.id(), key, topology.version(), topology.parentId(), topology.members(),
                topology.groups(), topology.edges(), topology.params()));
    }

    @Override
    public void stop(String teamId) {
        observers.remove(teamId);
        if (teams.remove(teamId) == null) {
            return;
        }
        String prefix = teamId + "|";
        barriers.asMap().forEach((k, b) -> {
            if (k.startsWith(prefix) && b.timer != null) {
                b.timer.cancel(false);
            }
        });
        barriers.asMap().keySet().removeIf(k -> k.startsWith(prefix));
        rootInputs.asMap().keySet().removeIf(k -> k.startsWith(prefix));
        batches.entrySet().removeIf(e -> {
            if (!e.getKey().startsWith(prefix)) {
                return false;
            }
            ScheduledFuture<?> t = e.getValue().timer;
            if (t != null) {
                t.cancel(false);
            }
            return true;
        });
        monitor.emit(MonitorEvent.of(SourceKind.TOPOLOGY, "team:" + teamId, null, EventType.STATE_CHANGE, "topology stopped"));
        log.info("Topology engine stopped team {}", teamId);
    }

    @Override
    public void onAgentCompleted(String teamId, String agentId, String traceId, Map<String, Object> output) {
        TeamTopology topology = teams.get(teamId);
        if (topology == null) {
            log.debug("Completion of {} ignored: team {} not started", agentId, teamId);
            return;
        }
        Map<String, Object> out = output == null ? Map.of() : output;
        if (out.containsKey(ROOT_INPUT_KEY)) {
            out = new LinkedHashMap<>(out);
            out.remove(ROOT_INPUT_KEY);
        }
        var observer = observers.get(teamId);
        if (observer != null) {
            observer.accept(agentId, out);
        }
        for (TeamEdge edge : topology.edges()) {
            if (!edge.from().contains(agentId)) {
                continue;
            }
            try {
                route(teamId, edge, agentId, traceId, out);
            } catch (RuntimeException e) {
                log.warn("Routing edge {} of team {} failed", edge.id(), teamId, e);
                failEvent(teamId, edge, traceId, "routing failed: " + e.getMessage());
            }
        }
    }

    @Override
    public Map<String, Object> progress(String teamId) {
        return progress.all(teamId);
    }

    private void route(String teamId, TeamEdge edge, String agentId, String traceId, Map<String, Object> output) {
        ActivationPolicy p = edge.activation();
        switch (p.kind()) {
            case EACH -> fire(teamId, edge, traceId, agentId, single(agentId, output), edge.to());
            case ALL, K_OF_N -> {
                Barrier b = barriers.get(teamId + "|" + edge.id() + "|" + traceId, k -> new Barrier());
                if (b.fired.get()) {
                    return;
                }
                b.outputs.putIfAbsent(agentId, output);
                int needed = p.kind() == ActivationPolicy.Kind.ALL ? edge.from().size() : p.k();
                if (b.outputs.size() >= needed && b.fired.compareAndSet(false, true)) {
                    ScheduledFuture<?> t = b.timer;
                    if (t != null) {
                        t.cancel(false);
                    }
                    fire(teamId, edge, traceId, "barrier", ordered(edge, b.outputs), edge.to());
                } else if (edge.timeout() != null && b.timerArmed.compareAndSet(false, true)) {
                    b.timer = timers.schedule(() -> workers.execute(() -> onBarrierTimeout(teamId, edge, traceId, b)),
                            edge.timeout().toMillis(), TimeUnit.MILLISECONDS);
                }
            }
            case BATCH -> addToBatch(teamId, edge, agentId, traceId, output);
        }
    }

    private void onBarrierTimeout(String teamId, TeamEdge edge, String traceId, Barrier b) {
        if (!b.fired.compareAndSet(false, true)) {
            return;
        }
        Map<String, Object> partial = ordered(edge, b.outputs);
        log.warn("Edge {} of team {} timed out for trace {} with {}/{} upstreams", edge.id(), teamId, traceId,
                partial.size(), edge.from().size());
        if (edge.allowPartial()) {
            fire(teamId, edge, traceId, "partial", partial, edge.to());
        } else if (edge.fallbackAgentId() != null) {
            fire(teamId, edge, traceId, "fallback", partial, List.of(edge.fallbackAgentId()));
        } else {
            failEvent(teamId, edge, traceId, "timeout after " + edge.timeout() + " with " + partial.keySet());
        }
    }

    private void addToBatch(String teamId, TeamEdge edge, String agentId, String traceId, Map<String, Object> output) {
        ActivationPolicy p = edge.activation();
        BatchBuffer buf = batches.computeIfAbsent(teamId + "|" + edge.id(), k -> new BatchBuffer());
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("agentId", agentId);
        item.put("traceId", traceId);
        item.put("output", output);
        List<Map<String, Object>> ready = null;
        buf.lock.lock();
        try {
            buf.items.add(item);
            if (p.batchSize() > 0 && buf.items.size() >= p.batchSize()) {
                ready = drain(buf);
            } else if (buf.items.size() == 1 && p.window() != null) {
                buf.timer = timers.schedule(() -> workers.execute(() -> flushBatch(teamId, edge, buf)),
                        p.window().toMillis(), TimeUnit.MILLISECONDS);
            }
        } finally {
            buf.lock.unlock();
        }
        if (ready != null) {
            fireBatch(teamId, edge, buf, ready);
        }
    }

    private void flushBatch(String teamId, TeamEdge edge, BatchBuffer buf) {
        List<Map<String, Object>> ready;
        buf.lock.lock();
        try {
            ready = buf.items.isEmpty() ? null : drain(buf);
        } finally {
            buf.lock.unlock();
        }
        if (ready != null) {
            fireBatch(teamId, edge, buf, ready);
        }
    }

    private static List<Map<String, Object>> drain(BatchBuffer buf) {
        List<Map<String, Object>> ready = new ArrayList<>(buf.items);
        buf.items.clear();
        if (buf.timer != null) {
            buf.timer.cancel(false);
            buf.timer = null;
        }
        return ready;
    }

    private void fireBatch(String teamId, TeamEdge edge, BatchBuffer buf, List<Map<String, Object>> items) {
        String traceId = String.valueOf(items.getFirst().get("traceId"));
        fire(teamId, edge, traceId, "batch-" + buf.seq.incrementAndGet(), Map.of("items", items), edge.to());
    }

    private void fire(String teamId, TeamEdge edge, String traceId, String seq, Map<String, Object> merged,
                      List<String> targets) {
        Map<String, Object> payload = merged;
        for (String name : edge.transforms()) {
            payload = transforms.apply(name, payload);
        }
        if (edge.payloadSchema() != null && !edge.payloadSchema().isBlank()) {
            JsonNode node = Json.mapper().valueToTree(payload);
            Set<ValidationMessage> errors = schemaCache
                    .computeIfAbsent(edge.payloadSchema(), SCHEMAS::getSchema).validate(node);
            if (!errors.isEmpty()) {
                failEvent(teamId, edge, traceId, "payload violates schema: " + errors);
                return;
            }
        }
        Map<String, Object> root = rootInputs.getIfPresent(teamId + "|" + traceId);
        if (root != null) {
            Map<String, Object> withRoot = new LinkedHashMap<>();
            withRoot.put(ROOT_INPUT_KEY, root);
            payload.forEach((k, v) -> {
                if (!ROOT_INPUT_KEY.equals(k)) {
                    withRoot.put(k, v);
                }
            });
            payload = withRoot;
        }
        String fromLabel = String.join(",", edge.from());
        for (String to : targets) {
            String invocationId = deterministicId(edge.id(), traceId, to, seq);
            AgentMessage message = new AgentMessage("msg_" + invocationId.substring(4), traceId, fromLabel, to,
                    "edge." + teamId, edge.id(), payload, null);
            if (!bus.send(message)) {
                log.debug("Edge {} firing {} for {} already delivered", edge.id(), seq, to);
                continue;
            }
            monitor.flow(SourceKind.TOPOLOGY, fromLabel, to, to, edge.id(), payload);
            AgentInvocation inv = new AgentInvocation(invocationId, traceId, payload, "edge:" + edge.id());
            Future<?> f = workers.submit(() -> runDownstream(teamId, edge, to, inv));
            if (!edge.async()) {
                Duration wait = edge.timeout() != null ? edge.timeout() : props.syncRunTimeout();
                try {
                    f.get(wait.toMillis(), TimeUnit.MILLISECONDS);
                } catch (TimeoutException e) {
                    f.cancel(true);
                    failEvent(teamId, edge, traceId, "sync run of " + to + " timed out after " + wait);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (Exception e) {
                    failEvent(teamId, edge, traceId, "sync run of " + to + " failed: " + e.getMessage());
                }
            }
        }
    }

    private void runDownstream(String teamId, TeamEdge edge, String to, AgentInvocation inv) {
        AgentRunResult result;
        try (Span span = monitor.start(SourceKind.TOPOLOGY, "edge:" + edge.id(), to, "run " + to + " via " + edge.id())) {
            try {
                result = runner.run(to, inv);
            } catch (RuntimeException e) {
                span.fail(e);
                log.warn("Agent {} failed on edge {}", to, edge.id(), e);
                result = new AgentRunResult(inv.invocationId(), to, null, AgentRunResult.Status.FAILED, Map.of(), 0, 0, e.getMessage());
            }
            if (result == null) {
                result = new AgentRunResult(inv.invocationId(), to, null, AgentRunResult.Status.FAILED, Map.of(), 0, 0, "null result");
            }
            if (result.ok()) {
                span.ok(to + " OK");
            } else {
                span.event(EventType.TASK_FAIL, to, "status " + result.status() + ": " + result.error(), null);
            }
        }
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("status", result.status().name());
        entry.put("invocationId", inv.invocationId());
        entry.put("traceId", inv.traceId());
        entry.put("output", result.output() == null ? Map.of() : result.output());
        if (result.error() != null) {
            entry.put("error", result.error());
        }
        String key = edge.id() + "/" + to;
        try {
            progress.put(teamId, key, entry, Actor.agent(to));
            bus.send(new AgentMessage("prg_" + inv.invocationId().substring(4), inv.traceId(), to, null,
                    "progress." + teamId, edge.id(), Map.of("key", key, "entry", entry), null));
        } catch (RuntimeException e) {
            log.warn("Writing progress {} for team {} failed", key, teamId, e);
        }
        if (result.ok()) {
            onAgentCompleted(teamId, to, inv.traceId(), result.output());
        }
    }

    private void failEvent(String teamId, TeamEdge edge, String traceId, String summary) {
        monitor.emit(MonitorEvent.of(SourceKind.TOPOLOGY, "edge:" + edge.id(), null, EventType.TASK_FAIL, summary)
                .withTrace(traceId, null, null).withTarget("team:" + teamId).withMetrics("FAIL", 0, 0));
    }

    private static Map<String, Object> single(String agentId, Map<String, Object> output) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put(agentId, output);
        return m;
    }

    private static Map<String, Object> ordered(TeamEdge edge, Map<String, Map<String, Object>> outputs) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (String from : edge.from()) {
            Map<String, Object> o = outputs.get(from);
            if (o != null) {
                m.put(from, o);
            }
        }
        return m;
    }

    /** Deterministic invocation id for a firing so re-delivery is idempotent. */
    public static String deterministicId(String edgeId, String traceId, String toAgent, String firingSeq) {
        return "inv_" + Json.sha256Hex(edgeId + "|" + traceId + "|" + toAgent + "|" + firingSeq).substring(0, 32);
    }

    /** Stops timers and worker threads. */
    @PreDestroy
    public void shutdown() {
        timers.shutdownNow();
        workers.shutdownNow();
    }
}
