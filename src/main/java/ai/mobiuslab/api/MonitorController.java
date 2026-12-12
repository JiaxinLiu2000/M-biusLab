package ai.mobiuslab.api;

import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.MonitorEvent;
import ai.mobiuslab.monitor.MonitorRepository;
import ai.mobiuslab.monitor.MonitorStats;
import ai.mobiuslab.monitor.SourceKind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ai.mobiuslab.cluster.ConnectedClients;
import ai.mobiuslab.people.ResearcherContext;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Instant;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

/**
 * Monitor REST + SSE endpoints. Each SSE subscriber gets a bounded queue drained by its own virtual
 * thread, so a slow client never blocks {@link MonitorBus#emit}; overflow drops events for that client.
 */
@RestController
@RequestMapping("/api/monitor")
public class MonitorController {

    private static final Logger log = LoggerFactory.getLogger(MonitorController.class);

    private final MonitorBus bus;
    private final MonitorRepository repository;
    private final ApiProperties props;
    private ConnectedClients clients;

    public MonitorController(MonitorBus bus, MonitorRepository repository, ApiProperties props) {
        this.bus = bus;
        this.repository = repository;
        this.props = props;
    }

    /** Optional registry of connected browsers (cluster view). */
    @Autowired(required = false)
    public void setClients(ConnectedClients clients) {
        this.clients = clients;
    }

    /** Live event stream with optional filters (agentId, comma-separated types, sourceKind). */
    @GetMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestParam(required = false) String agentId,
                             @RequestParam(required = false) String types,
                             @RequestParam(required = false) String sourceKind,
                             HttpServletRequest request) {
        Predicate<MonitorEvent> filter = filter(agentId, types, sourceKind);
        SseEmitter emitter = new SseEmitter(props.sseTimeout().toMillis());
        BlockingQueue<MonitorEvent> queue = new ArrayBlockingQueue<>(props.sseQueueCapacity());
        AtomicBoolean open = new AtomicBoolean(true);
        AtomicLong dropped = new AtomicLong();
        ConnectedClients registry = clients;
        String clientId = registry == null ? null : registry.connected(ResearcherContext.currentId(),
                request.getHeader("User-Agent"), request.getRemoteAddr());
        AutoCloseable subscription = bus.subscribe(e -> {
            if (open.get() && filter.test(e) && !queue.offer(e)) {
                dropped.incrementAndGet();
            }
        });
        Runnable stop = () -> {
            if (open.compareAndSet(true, false)) {
                try {
                    subscription.close();
                } catch (Exception ex) {
                    log.debug("unsubscribe failed: {}", ex.getMessage());
                }
                if (registry != null) {
                    registry.disconnected(clientId);
                }
                log.debug("SSE subscriber closed (dropped {} events)", dropped.get());
            }
        };
        emitter.onCompletion(stop);
        emitter.onTimeout(stop);
        emitter.onError(t -> stop.run());
        long heartbeatMs = props.sseHeartbeat().toMillis();
        Thread.ofVirtual().name("sse-monitor").start(() -> {
            try {
                emitter.send(SseEmitter.event().comment("connected"));
                while (open.get()) {
                    MonitorEvent e = queue.poll(heartbeatMs, TimeUnit.MILLISECONDS);
                    if (!open.get()) {
                        break;
                    }
                    if (e == null) {
                        emitter.send(SseEmitter.event().comment("heartbeat"));
                    } else {
                        emitter.send(SseEmitter.event().id(e.eventId()).name(e.type().name()).data(e,
                                MediaType.APPLICATION_JSON));
                    }
                }
            } catch (IOException | IllegalStateException ex) {
                log.debug("SSE client gone: {}", ex.getMessage());
                emitter.completeWithError(ex);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                emitter.complete();
            } finally {
                stop.run();
            }
        });
        return emitter;
    }

    /** Most recent in-memory events, oldest first. */
    @GetMapping("/recent")
    public List<MonitorEvent> recent(@RequestParam(defaultValue = "200") int limit) {
        return bus.recent(clamp(limit));
    }

    /** All persisted events of a trace. */
    @GetMapping("/trace/{traceId}")
    public List<MonitorEvent> trace(@PathVariable String traceId, @RequestParam(defaultValue = "2000") int limit) {
        return repository.byTrace(traceId, Math.max(1, Math.min(limit, 10_000)));
    }

    /** Keyset page of one agent's events after {@code since} (pass the last ts as the next cursor). */
    @GetMapping("/agents/{agentId}")
    public List<MonitorEvent> agent(@PathVariable String agentId, @RequestParam(required = false) Instant since,
                                    @RequestParam(defaultValue = "200") int limit) {
        return repository.byAgentSince(agentId, since == null ? Instant.EPOCH : since, clamp(limit));
    }

    /** Rolling per-source statistics. */
    @GetMapping("/stats")
    public List<MonitorStats.Snapshot> stats() {
        return bus.stats().all();
    }

    private static int clamp(int limit) {
        return Math.max(1, Math.min(limit, 1000));
    }

    static Predicate<MonitorEvent> filter(String agentId, String types, String sourceKind) {
        Set<EventType> typeSet = null;
        SourceKind kind = null;
        try {
            if (types != null && !types.isBlank()) {
                typeSet = EnumSet.noneOf(EventType.class);
                for (String t : Arrays.stream(types.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList()) {
                    typeSet.add(EventType.valueOf(t));
                }
            }
            if (sourceKind != null && !sourceKind.isBlank()) {
                kind = SourceKind.valueOf(sourceKind.trim());
            }
        } catch (IllegalArgumentException e) {
            throw MobiusException.invalid("unknown event type or source kind: " + e.getMessage());
        }
        Set<EventType> finalTypes = typeSet;
        SourceKind finalKind = kind;
        return e -> (agentId == null || agentId.equals(e.agentId()))
                && (finalTypes == null || finalTypes.contains(e.type()))
                && (finalKind == null || finalKind == e.sourceKind());
    }
}
