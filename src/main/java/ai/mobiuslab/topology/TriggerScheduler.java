package ai.mobiuslab.topology;

import ai.mobiuslab.common.Json;
import ai.mobiuslab.genome.TriggerSpec;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.MonitorEvent;
import ai.mobiuslab.monitor.SourceKind;
import ai.mobiuslab.monitor.Span;
import ai.mobiuslab.runtime.AgentInvocation;
import ai.mobiuslab.runtime.AgentRunResult;
import ai.mobiuslab.runtime.AgentRunner;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Mounts agents' triggers: SCHEDULED (fixed rate), EVENT (topic subscription) and BATCH (topic messages
 * buffered until size or window). Re-mounting replaces the previous mount. Agent runs happen on virtual
 * threads; invocation ids derive from the tick slot or message ids so retries are idempotent.
 */
@Service
public class TriggerScheduler {

    private static final Logger log = LoggerFactory.getLogger(TriggerScheduler.class);

    private final AgentRunner runner;
    private final AgentMessageBus bus;
    private final MonitorBus monitor;
    private final ScheduledExecutorService timers;
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final Map<String, Mount> mounts = new ConcurrentHashMap<>();

    /** Creates the scheduler. */
    public TriggerScheduler(@Lazy AgentRunner runner, AgentMessageBus bus, MonitorBus monitor, TopologyProperties props) {
        this.runner = runner;
        this.bus = bus;
        this.monitor = monitor;
        this.timers = Executors.newScheduledThreadPool(props.schedulerThreads(),
                Thread.ofPlatform().name("trigger-timer-", 0).daemon(true).factory());
    }

    /** One mounted trigger and its resources. */
    private static final class Mount {
        final String agentId;
        final TriggerSpec spec;
        final ReentrantLock lock = new ReentrantLock();
        final List<AgentMessage> buffer = new ArrayList<>();
        volatile ScheduledFuture<?> periodic;
        volatile ScheduledFuture<?> window;
        volatile AutoCloseable subscription;
        volatile boolean closed;

        Mount(String agentId, TriggerSpec spec) {
            this.agentId = agentId;
            this.spec = spec;
        }
    }

    /** Mounts (or replaces) an agent's trigger; ON_DEMAND only unmounts. */
    public void mount(String agentId, TriggerSpec spec) {
        unmount(agentId);
        if (spec == null || spec.kind() == TriggerSpec.Kind.ON_DEMAND) {
            return;
        }
        Mount m = new Mount(agentId, spec);
        switch (spec.kind()) {
            case SCHEDULED -> {
                if (spec.interval() == null || spec.interval().isZero() || spec.interval().isNegative()) {
                    throw ai.mobiuslab.common.MobiusException.invalid("SCHEDULED trigger needs a positive interval");
                }
                long ms = spec.interval().toMillis();
                m.periodic = timers.scheduleAtFixedRate(() -> {
                    long slot = System.currentTimeMillis() / ms;
                    workers.execute(() -> runAgent(m, "sched-" + slot, Map.of("slot", slot), null));
                }, ms, ms, TimeUnit.MILLISECONDS);
            }
            case EVENT -> m.subscription = bus.subscribe(requireTopic(spec), msg ->
                    workers.execute(() -> runAgent(m, "evt-" + msg.messageId(), msg.payload(), msg.traceId())));
            case BATCH -> m.subscription = bus.subscribe(requireTopic(spec), msg -> addToBatch(m, msg));
            default -> {
                return;
            }
        }
        mounts.put(agentId, m);
        monitor.emit(MonitorEvent.of(SourceKind.TOPOLOGY, "trigger:" + agentId, agentId, EventType.STATE_CHANGE,
                "mounted " + spec.kind() + (spec.topic() != null ? " on " + spec.topic() : "")));
        log.info("Mounted {} trigger for agent {}", spec.kind(), agentId);
    }

    /** Removes an agent's trigger; pending batch items are dropped. */
    public void unmount(String agentId) {
        Mount m = mounts.remove(agentId);
        if (m == null) {
            return;
        }
        m.closed = true;
        if (m.periodic != null) {
            m.periodic.cancel(false);
        }
        if (m.window != null) {
            m.window.cancel(false);
        }
        if (m.subscription != null) {
            try {
                m.subscription.close();
            } catch (Exception e) {
                log.warn("Closing subscription of {} failed", agentId, e);
            }
        }
        monitor.emit(MonitorEvent.of(SourceKind.TOPOLOGY, "trigger:" + agentId, agentId, EventType.STATE_CHANGE, "unmounted"));
    }

    /** Currently mounted trigger of an agent, or null. */
    public TriggerSpec mounted(String agentId) {
        Mount m = mounts.get(agentId);
        return m == null ? null : m.spec;
    }

    private static String requireTopic(TriggerSpec spec) {
        if (spec.topic() == null || spec.topic().isBlank()) {
            throw ai.mobiuslab.common.MobiusException.invalid(spec.kind() + " trigger needs a topic");
        }
        return spec.topic();
    }

    private void addToBatch(Mount m, AgentMessage msg) {
        List<AgentMessage> ready = null;
        m.lock.lock();
        try {
            if (m.closed) {
                return;
            }
            m.buffer.add(msg);
            if (m.spec.batchSize() > 0 && m.buffer.size() >= m.spec.batchSize()) {
                ready = drain(m);
            } else if (m.buffer.size() == 1 && m.spec.window() != null) {
                m.window = timers.schedule(() -> flush(m), m.spec.window().toMillis(), TimeUnit.MILLISECONDS);
            }
        } finally {
            m.lock.unlock();
        }
        if (ready != null) {
            dispatchBatch(m, ready);
        }
    }

    private void flush(Mount m) {
        List<AgentMessage> ready;
        m.lock.lock();
        try {
            ready = m.closed || m.buffer.isEmpty() ? null : drain(m);
        } finally {
            m.lock.unlock();
        }
        if (ready != null) {
            dispatchBatch(m, ready);
        }
    }

    private static List<AgentMessage> drain(Mount m) {
        List<AgentMessage> ready = new ArrayList<>(m.buffer);
        m.buffer.clear();
        if (m.window != null) {
            m.window.cancel(false);
            m.window = null;
        }
        return ready;
    }

    private void dispatchBatch(Mount m, List<AgentMessage> batch) {
        List<Map<String, Object>> items = new ArrayList<>(batch.size());
        StringBuilder ids = new StringBuilder();
        for (AgentMessage msg : batch) {
            items.add(msg.payload());
            ids.append(msg.messageId()).append(',');
        }
        String key = "batch-" + Json.sha256Hex(ids.toString()).substring(0, 24);
        workers.execute(() -> runAgent(m, key, Map.of("items", items), batch.getFirst().traceId()));
    }

    private void runAgent(Mount m, String key, Map<String, Object> input, String traceId) {
        String invocationId = "inv_" + Json.sha256Hex(m.agentId + "|" + key).substring(0, 32);
        try (Span span = monitor.start(SourceKind.TOPOLOGY, "trigger:" + m.agentId, m.agentId,
                m.spec.kind() + " activation " + key)) {
            try {
                AgentRunResult r = runner.run(m.agentId, new AgentInvocation(invocationId,
                        traceId != null ? traceId : span.traceId(), input, "trigger:" + m.spec.kind()));
                if (r != null && r.ok()) {
                    span.ok("OK");
                } else {
                    span.event(EventType.TASK_FAIL, m.agentId, r == null ? "null result" : r.status() + ": " + r.error(), null);
                }
            } catch (RuntimeException e) {
                span.fail(e);
                log.warn("Triggered run of {} failed", m.agentId, e);
            }
        }
    }

    /** Stops all triggers. */
    @PreDestroy
    public void shutdown() {
        List.copyOf(mounts.keySet()).forEach(this::unmount);
        timers.shutdownNow();
        workers.shutdownNow();
    }
}
