package ai.mobiuslab.cluster;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.MonitorEvent;
import ai.mobiuslab.monitor.SourceKind;
import java.lang.management.ManagementFactory;
import java.net.InetAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** Multi-computer lab registry: node registration (idempotent by hostname), heartbeats and the offline sweep. */
@Service
public class ClusterService {

    private static final Logger log = LoggerFactory.getLogger(ClusterService.class);

    /** Nodes without a heartbeat for this long are marked OFFLINE. */
    public static final Duration OFFLINE_AFTER = Duration.ofSeconds(30);
    private static final Actor ACTOR = new Actor(Actor.Kind.SYSTEM, "cluster");

    private final LabNodeStore store;
    private final MonitorBus bus;
    private final Clock clock;
    private volatile String localNodeId;

    /** Creates the service with the system clock. */
    @Autowired
    public ClusterService(LabNodeStore store, MonitorBus bus) {
        this(store, bus, Clock.systemUTC());
    }

    /** Creates the service with an explicit clock (tests). */
    ClusterService(LabNodeStore store, MonitorBus bus, Clock clock) {
        this.store = store;
        this.bus = bus;
        this.clock = clock;
    }

    /** Registration request from a lab node agent. */
    public record Registration(String hostname, String kind, String address, Map<String, Object> capabilities,
                               List<Object> hostedDevices) {
    }

    /** All nodes; the platform server itself is flagged {@code local}. */
    public List<LabNode> nodes() {
        String local = localNodeId;
        return store.list().stream().map(n -> n.withLocal(n.id().equals(local))).toList();
    }

    /** Registers (or re-registers) a node; idempotent by hostname, the node id never changes. */
    public LabNode register(Registration r, Actor actor) {
        if (r == null || r.hostname() == null || r.hostname().isBlank() || r.hostname().length() > 255) {
            throw MobiusException.invalid("hostname is required (max 255 chars)");
        }
        NodeKind kind;
        try {
            kind = r.kind() == null || r.kind().isBlank() ? NodeKind.WORKSTATION : NodeKind.valueOf(r.kind().trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw MobiusException.invalid("kind must be one of WORKSTATION, SERVER, GPU_SERVER, INSTRUMENT_PC");
        }
        String hostname = r.hostname().trim().toLowerCase();
        boolean known = store.list().stream().anyMatch(n -> n.hostname().equals(hostname) && n.status() == NodeStatus.ONLINE);
        LabNode node = store.upsert(hostname, kind, r.address(), r.capabilities(), r.hostedDevices(), clock.instant(), actor);
        if (!known) {
            emit(node, "node " + hostname + " ONLINE (" + kind + ")");
        }
        return node.withLocal(node.id().equals(localNodeId));
    }

    /** Records a heartbeat; NOT_FOUND for unknown nodes (the agent should re-register). */
    public LabNode heartbeat(String nodeId, Actor actor) {
        LabNode before = store.find(nodeId).orElseThrow(() -> MobiusException.notFound("lab node", nodeId));
        store.heartbeat(nodeId, clock.instant(), actor);
        LabNode after = store.find(nodeId).orElseThrow();
        if (before.status() != NodeStatus.ONLINE) {
            emit(after, "node " + after.hostname() + " ONLINE");
        }
        return after.withLocal(after.id().equals(localNodeId));
    }

    /** Marks nodes OFFLINE after {@link #OFFLINE_AFTER} without heartbeat (the local server heartbeats itself first). */
    @Scheduled(fixedDelay = 10_000, initialDelay = 10_000)
    public void sweep() {
        try {
            String local = localNodeId;
            if (local != null) {
                store.heartbeat(local, clock.instant(), ACTOR);
            }
            for (LabNode n : store.markOffline(clock.instant().minus(OFFLINE_AFTER), ACTOR)) {
                emit(n, "node " + n.hostname() + " OFFLINE (no heartbeat for " + OFFLINE_AFTER.toSeconds() + " s)");
            }
        } catch (RuntimeException e) {
            log.warn("cluster sweep failed: {}", e.toString());
        }
    }

    /** Registers the platform server itself (hostname, cores, RAM, OS) once the application is ready. */
    @EventListener(ApplicationReadyEvent.class)
    public void registerSelf() {
        try {
            LabNode self = register(new Registration(localHostname(), NodeKind.SERVER.name(), localAddress(), localCapabilities(),
                    List.of("mobius-lab platform server")), ACTOR);
            localNodeId = self.id();
        } catch (RuntimeException e) {
            log.warn("local node registration failed: {}", e.toString());
        }
    }

    /** Hardware facts of this JVM's machine. */
    static Map<String, Object> localCapabilities() {
        Map<String, Object> caps = new LinkedHashMap<>();
        caps.put("cpu", Runtime.getRuntime().availableProcessors());
        long ram = 0;
        if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os) {
            ram = os.getTotalMemorySize();
        }
        caps.put("ramGb", Math.round(ram / 1024.0 / 1024 / 1024 * 10) / 10.0);
        caps.put("gpus", List.of());
        caps.put("os", System.getProperty("os.name") + " " + System.getProperty("os.version"));
        caps.put("java", Runtime.version().toString());
        return caps;
    }

    private static String localHostname() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            String env = System.getenv("COMPUTERNAME");
            return env == null ? "mobius-lab-server" : env;
        }
    }

    private static String localAddress() {
        try {
            return InetAddress.getLocalHost().getHostAddress();
        } catch (Exception e) {
            return null;
        }
    }

    private void emit(LabNode n, String summary) {
        bus.emit(MonitorEvent.of(SourceKind.SYSTEM, "cluster", null, EventType.STATE_CHANGE, summary)
                .withTarget(n.id()).withPayload(Json.write(Map.of("nodeId", n.id(), "hostname", n.hostname(),
                        "kind", n.kind().name(), "status", summary.contains("OFFLINE") ? "OFFLINE" : "ONLINE"))));
    }
}
