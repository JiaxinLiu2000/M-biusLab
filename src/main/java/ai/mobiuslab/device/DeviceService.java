package ai.mobiuslab.device;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.Ids;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.device.driver.DeviceDriver;
import ai.mobiuslab.device.driver.DriverRegistry;
import ai.mobiuslab.lab.LabRegistry;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.MonitorEvent;
import ai.mobiuslab.monitor.SourceKind;
import ai.mobiuslab.monitor.Span;
import ai.mobiuslab.safety.ActionKind;
import ai.mobiuslab.safety.ActionProposal;
import ai.mobiuslab.safety.SafetyGate;
import ai.mobiuslab.safety.SafetyVerdict;
import ai.mobiuslab.tasks.DecisionService;
import ai.mobiuslab.tasks.DecisionStatus;
import ai.mobiuslab.tasks.UserDecision;
import ai.mobiuslab.visual.IconAsset;
import ai.mobiuslab.visual.IconService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Devices and agents' operation rights on them. Access always passes the safety officer (DEVICE_CONNECT)
 * and then the user (a DecisionService question); commands are checked against the catalog by hard code,
 * reviewed (DEVICE_COMMAND) when mutating, serialized per device with a fair lock, journaled and idempotent
 * on commandId. Granted devices are exposed to agents as {@code device:<id>} lab tools.
 */
@Service
public class DeviceService implements DeviceRegistry {

    private static final Logger log = LoggerFactory.getLogger(DeviceService.class);
    /** Default board for access questions. */
    public static final String DEFAULT_BOARD = "devices";

    private final DeviceStore store;
    private final DriverRegistry drivers;
    private final ObjectProvider<SafetyGate> safety;
    private final DecisionService decisions;
    private final LabRegistry labs;
    private final MonitorBus monitor;
    private final ObjectProvider<IconService> icons;
    private final Duration grantTtl;
    private final Duration lockTimeout;
    private final Duration commandTimeout;
    private final Map<String, ReentrantLock> locks = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<DeviceCommand>> inflight = new ConcurrentHashMap<>();
    private final Set<String> watching = ConcurrentHashMap.newKeySet();

    /** Spring constructor (8 h grants, 30 s lock wait, 60 s command timeout). */
    @Autowired
    public DeviceService(DeviceStore store, DriverRegistry drivers, ObjectProvider<SafetyGate> safety,
                         DecisionService decisions, LabRegistry labs, MonitorBus monitor,
                         ObjectProvider<IconService> icons) {
        this(store, drivers, safety, decisions, labs, monitor, icons, Duration.ofHours(8), Duration.ofSeconds(30),
                Duration.ofSeconds(60));
    }

    /** Full constructor (tests). */
    public DeviceService(DeviceStore store, DriverRegistry drivers, ObjectProvider<SafetyGate> safety,
                         DecisionService decisions, LabRegistry labs, MonitorBus monitor,
                         ObjectProvider<IconService> icons, Duration grantTtl, Duration lockTimeout,
                         Duration commandTimeout) {
        this.store = store;
        this.drivers = drivers;
        this.safety = safety;
        this.decisions = decisions;
        this.labs = labs;
        this.monitor = monitor;
        this.icons = icons;
        this.grantTtl = grantTtl;
        this.lockTimeout = lockTimeout;
        this.commandTimeout = commandTimeout;
    }

    // ---------------------------------------------------------------- registry

    /** Registers or updates a device; non-simulated drivers need a DEVICE_CONNECT safety approval. */
    public DeviceInfo register(DeviceSpec spec, Actor actor) {
        if (!drivers.supports(spec.driver())) {
            throw MobiusException.invalid("Unknown driver " + spec.driver() + "; known: " + drivers.drivers());
        }
        if (!"simulated".equals(spec.driver())) {
            gate().require(ActionProposal.of(actor, ActionKind.DEVICE_CONNECT, "device:" + spec.id(),
                    "Register " + spec.kind() + " device '" + spec.name() + "' via driver " + spec.driver(),
                    Json.write(spec)));
        }
        String iconId = bindIcon(spec);
        store.saveDevice(spec, "REGISTERED", iconId, actor);
        monitor.emit(MonitorEvent.of(SourceKind.MODULE, "device", null, EventType.STATE_CHANGE,
                "device registered: " + spec.id()));
        return get(spec.id());
    }

    private String bindIcon(DeviceSpec spec) {
        IconService svc = icons == null ? null : icons.getIfAvailable();
        if (svc == null) {
            return null;
        }
        try {
            String family = "HARDWARE".equals(spec.kind()) ? "hardware" : "software";
            String type = spec.type() == null ? spec.kind().toLowerCase() : spec.type();
            IconAsset icon = svc.iconFor("device", spec.id(), family + ":" + type);
            return icon == null ? null : icon.iconId();
        } catch (RuntimeException e) {
            log.warn("Icon binding for device {} failed: {}", spec.id(), e.getMessage());
            return null;
        }
    }

    @Override
    public List<DeviceInfo> list() {
        Map<String, Set<String>> granted = grantedAgents();
        return store.listDevices().stream().map(r -> info(r, granted)).toList();
    }

    @Override
    public DeviceInfo get(String deviceId) {
        return info(row(deviceId), grantedAgents());
    }

    /** Full spec of a device. */
    public DeviceSpec spec(String deviceId) {
        return row(deviceId).spec();
    }

    private DeviceStore.DeviceRow row(String deviceId) {
        return store.findDevice(deviceId).orElseThrow(() -> MobiusException.notFound("device", deviceId));
    }

    private DeviceInfo info(DeviceStore.DeviceRow r, Map<String, Set<String>> granted) {
        DeviceSpec s = r.spec();
        String status = drivers.connected(s.id()) ? "CONNECTED" : r.status();
        return new DeviceInfo(s.id(), s.kind(), s.name(), s.driver(), status, r.iconId(),
                Set.copyOf(granted.getOrDefault(s.id(), Set.of())));
    }

    private Map<String, Set<String>> grantedAgents() {
        Instant now = Instant.now();
        Map<String, Set<String>> m = new HashMap<>();
        for (DeviceGrant g : store.grantsByStatus(DeviceGrant.Status.GRANTED)) {
            if (g.active(now)) {
                m.computeIfAbsent(g.deviceId(), k -> new TreeSet<>()).add(g.agentId());
            }
        }
        return m;
    }

    // ---------------------------------------------------------------- access

    /**
     * Requests an operation right. Idempotent per (device, agent) while a grant is open. The safety officer
     * reviews first: DENY closes the grant without asking the user; otherwise the user is asked
     * (approve/deny) and the grant resolves when answered (background waiter, {@link #resolve} or the sweep).
     */
    public DeviceGrant requestAccess(String deviceId, String agentId, DeviceGrant.Scope scope, String reason,
                                     Actor requestedBy, String boardId) {
        if (agentId == null || agentId.isBlank()) {
            throw MobiusException.invalid("agentId is required");
        }
        DeviceSpec spec = row(deviceId).spec();
        DeviceGrant.Scope sc = scope == null ? DeviceGrant.Scope.CONTROL : scope;
        Optional<DeviceGrant> open = store.findOpenGrant(deviceId, agentId);
        if (open.isPresent() && !expire(open.get())) {
            return open.get();
        }
        DeviceGrant g = new DeviceGrant(Ids.newId("dgr"), deviceId, agentId, sc, DeviceGrant.Status.PENDING,
                reason, null, null, Instant.now());
        if (!store.insertGrant(g, requestedBy)) {
            return store.findOpenGrant(deviceId, agentId).orElseThrow(
                    () -> new MobiusException(ErrorCode.CONFLICT, "Concurrent grant request for " + deviceId));
        }
        SafetyVerdict v = gate().review(new ActionProposal("dgr-" + g.id(), requestedBy, ActionKind.DEVICE_CONNECT,
                "device:" + deviceId, "Agent " + agentId + " requests " + sc + " access to " + spec.name()
                + " (" + spec.kind() + ", driver " + spec.driver() + "): " + (reason == null ? "" : reason),
                Json.write(Map.of("device", spec, "agentId", agentId, "scope", sc.name())), null));
        if (v.decision() == SafetyVerdict.Decision.DENY) {
            String why = "safety denied: " + String.join("; ", v.reasons());
            store.transition(g.id(), DeviceGrant.Status.PENDING, DeviceGrant.Status.DENIED, why, null, Actor.SYSTEM);
            emit(agentId, EventType.DECISION, "device access denied by safety: " + deviceId);
            return store.findGrant(g.id()).orElseThrow();
        }
        Map<String, Object> ctx = new LinkedHashMap<>();
        ctx.put("grantId", g.id());
        ctx.put("deviceId", deviceId);
        ctx.put("agentId", agentId);
        ctx.put("scope", sc.name());
        ctx.put("safetyDecision", v.decision().name());
        ctx.put("riskScore", v.riskScore());
        UserDecision d = decisions.request(boardId == null || boardId.isBlank() ? DEFAULT_BOARD : boardId, requestedBy,
                "Allow agent " + agentId + " " + sc + " access to device '" + spec.name() + "' (" + deviceId + ")?"
                        + (reason == null || reason.isBlank() ? "" : " Reason: " + reason),
                List.of("approve", "deny"), ctx);
        store.setDecision(g.id(), d.id());
        watch(g.id(), d.id());
        return store.findGrant(g.id()).orElseThrow();
    }

    private void watch(String grantId, String decisionId) {
        if (!watching.add(grantId)) {
            return;
        }
        Thread.ofVirtual().name("device-grant-" + grantId).start(() -> {
            try {
                decisions.await(decisionId, grantTtl).ifPresent(x -> resolve(grantId));
            } catch (RuntimeException e) {
                log.warn("Waiting for device grant {} failed: {}", grantId, e.getMessage());
            } finally {
                watching.remove(grantId);
            }
        });
    }

    /**
     * Applies the user's answer to a PENDING grant (idempotent; no-op while the question is still open).
     * Approve → GRANTED with expiry and a {@code device:<id>} lab tool; anything else → DENIED.
     */
    public DeviceGrant resolve(String grantId) {
        DeviceGrant g = store.findGrant(grantId).orElseThrow(() -> MobiusException.notFound("device grant", grantId));
        if (g.status() != DeviceGrant.Status.PENDING || g.decisionId() == null) {
            return g;
        }
        Optional<UserDecision> d = decisions.await(g.decisionId(), Duration.ZERO);
        if (d.isEmpty() || d.get().status() == DecisionStatus.OPEN) {
            return g;
        }
        boolean approved = d.get().status() == DecisionStatus.ANSWERED && "approve".equalsIgnoreCase(d.get().answer());
        if (approved) {
            if (store.transition(grantId, DeviceGrant.Status.PENDING, DeviceGrant.Status.GRANTED, "user approved",
                    Instant.now().plus(grantTtl), Actor.USER)) {
                registerTool(g.deviceId());
                emit(g.agentId(), EventType.DECISION, "device access granted: " + g.deviceId());
            }
        } else if (store.transition(grantId, DeviceGrant.Status.PENDING, DeviceGrant.Status.DENIED,
                "user answered " + d.get().answer(), null, Actor.USER)) {
            emit(g.agentId(), EventType.DECISION, "device access denied by user: " + g.deviceId());
        }
        return store.findGrant(grantId).orElseThrow();
    }

    private void registerTool(String deviceId) {
        DeviceSpec spec = row(deviceId).spec();
        labs.register(new DeviceLabTool(spec, this), Actor.SYSTEM);
    }

    /** Revokes an open grant (PENDING or GRANTED); idempotent. */
    public DeviceGrant revoke(String grantId, Actor actor) {
        DeviceGrant g = store.findGrant(grantId).orElseThrow(() -> MobiusException.notFound("device grant", grantId));
        boolean open = g.status() == DeviceGrant.Status.GRANTED || g.status() == DeviceGrant.Status.PENDING;
        if (open && store.transition(grantId, g.status(), DeviceGrant.Status.REVOKED, "revoked by " + actor.asString(),
                g.expiresAt(), actor)) {
            emit(g.agentId(), EventType.STATE_CHANGE, "device access revoked: " + g.deviceId());
            unregisterToolIfUnused(g.deviceId());
        }
        return store.findGrant(grantId).orElseThrow();
    }

    /** Expires granted-but-elapsed grants and resolves answered pending ones; returns the number expired. */
    public int sweep() {
        int expired = 0;
        for (DeviceGrant g : store.grantsByStatus(DeviceGrant.Status.GRANTED)) {
            if (expire(g)) {
                expired++;
            }
        }
        for (DeviceGrant g : store.grantsByStatus(DeviceGrant.Status.PENDING)) {
            try {
                resolve(g.id());
            } catch (RuntimeException e) {
                log.warn("Resolving device grant {} failed: {}", g.id(), e.getMessage());
            }
        }
        return expired;
    }

    private boolean expire(DeviceGrant g) {
        if (g.status() == DeviceGrant.Status.GRANTED && g.expiresAt() != null && !g.expiresAt().isAfter(Instant.now())
                && store.transition(g.id(), DeviceGrant.Status.GRANTED, DeviceGrant.Status.EXPIRED, "expired",
                g.expiresAt(), Actor.SYSTEM)) {
            emit(g.agentId(), EventType.STATE_CHANGE, "device access expired: " + g.deviceId());
            unregisterToolIfUnused(g.deviceId());
            return true;
        }
        return false;
    }

    /** Removes the {@code device:<id>} lab tool once no agent holds an active grant on the device. */
    private void unregisterToolIfUnused(String deviceId) {
        Instant now = Instant.now();
        boolean stillGranted = store.grantsByStatus(DeviceGrant.Status.GRANTED).stream()
                .anyMatch(x -> deviceId.equals(x.deviceId()) && x.active(now));
        if (!stillGranted && labs.unregister(DeviceLabTool.toolId(deviceId), Actor.SYSTEM)) {
            log.info("device tool for {} unregistered: no active grants remain", deviceId);
        }
    }

    /** Grant by id. */
    public DeviceGrant grant(String grantId) {
        return store.findGrant(grantId).orElseThrow(() -> MobiusException.notFound("device grant", grantId));
    }

    /** True when the agent holds an unexpired GRANTED grant (any scope) for the device. */
    public boolean hasActiveGrant(String deviceId, String agentId) {
        if (deviceId == null || agentId == null) {
            return false;
        }
        return store.findOpenGrant(deviceId, agentId)
                .filter(g -> g.status() == DeviceGrant.Status.GRANTED && g.active(Instant.now())).isPresent();
    }

    // ---------------------------------------------------------------- commands

    private volatile ai.mobiuslab.safety.incident.HaltGuard haltGuard;

    /** Injects the project-halt guard (lazy proxy: avoids a bean cycle); commands by halted project agents are refused. */
    @Autowired(required = false)
    public void setHaltGuard(@org.springframework.context.annotation.Lazy ai.mobiuslab.safety.incident.HaltGuard guard) {
        this.haltGuard = guard;
    }

    /**
     * Executes a catalog command as an agent. Order: catalog/range check → active grant (CONTROL for mutating)
     * → DEVICE_COMMAND review for mutating → fair per-device lock → driver. Idempotent on {@code commandId}.
     */
    public DeviceCommand execute(String deviceId, String agentId, String command, Map<String, Object> args,
                                 String commandId) {
        ai.mobiuslab.safety.incident.HaltGuard guard = haltGuard;
        if (guard != null && agentId != null) {
            guard.checkAgent(agentId, "device command " + command + " on " + deviceId);
        }
        String cid = commandId == null || commandId.isBlank() ? Ids.newId("dcm") : commandId;
        Optional<DeviceCommand> done = store.findCommand(cid);
        if (done.isPresent() && done.get().finished()) {
            return done.get();
        }
        CompletableFuture<DeviceCommand> mine = new CompletableFuture<>();
        CompletableFuture<DeviceCommand> other = inflight.putIfAbsent(cid, mine);
        if (other != null) {
            return other.join();
        }
        try {
            DeviceCommand r = doExecute(deviceId, agentId, command, args, cid);
            mine.complete(r);
            return r;
        } catch (RuntimeException e) {
            mine.completeExceptionally(e);
            throw e;
        } finally {
            inflight.remove(cid, mine);
        }
    }

    private DeviceCommand doExecute(String deviceId, String agentId, String command, Map<String, Object> args,
                                    String cid) {
        Optional<DeviceCommand> done = store.findCommand(cid);
        if (done.isPresent()) {
            return done.get();
        }
        DeviceSpec spec = row(deviceId).spec();
        Map<String, Object> clean = spec.validate(command, args);
        DeviceSpec.CommandSpec c = spec.command(command);
        DeviceGrant g = store.findOpenGrant(deviceId, agentId).filter(x -> !expire(x))
                .filter(x -> x.active(Instant.now()))
                .orElseThrow(() -> new MobiusException(ErrorCode.FORBIDDEN,
                        "Agent " + agentId + " has no granted access to device " + deviceId));
        if (c.mutating() && g.scope() != DeviceGrant.Scope.CONTROL) {
            throw new MobiusException(ErrorCode.FORBIDDEN, "Command " + command + " needs CONTROL scope on " + deviceId);
        }
        if (c.mutating()) {
            gate().require(new ActionProposal("dcm-" + cid, Actor.agent(agentId), ActionKind.DEVICE_COMMAND,
                    "device:" + deviceId, "Run " + command + " on " + spec.name(),
                    Json.write(Map.of("command", command, "args", clean)), null));
        }
        ReentrantLock lock = locks.computeIfAbsent(deviceId, k -> new ReentrantLock(true));
        try (Span span = monitor.start(SourceKind.TOOL, "device:" + deviceId, agentId, command)) {
            boolean locked;
            try {
                locked = lock.tryLock(lockTimeout.toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new MobiusException(ErrorCode.INTERNAL, "Interrupted waiting for device " + deviceId, e);
            }
            if (!locked) {
                MobiusException e = new MobiusException(ErrorCode.TIMEOUT, "Device " + deviceId + " busy");
                span.fail(e);
                throw e;
            }
            try {
                DeviceCommand row = new DeviceCommand(0, cid, deviceId, agentId, command, clean, "RUNNING", null, null,
                        0, Instant.now(), null);
                if (!store.insertCommand(row)) {
                    return store.findCommand(cid).orElseThrow();
                }
                span.event(EventType.TOOL_CALL, "device:" + deviceId, command, Json.write(clean));
                long start = System.nanoTime();
                try {
                    // Device I/O must stay inside the lock: serializing access to the instrument is the point.
                    DeviceDriver driver = drivers.connection(spec);
                    Map<String, Object> callArgs = new LinkedHashMap<>(clean);
                    callArgs.put(DeviceDriver.AGENT_ARG, agentId);
                    Map<String, Object> result = driver.execute(command, callArgs, commandTimeout);
                    long ms = (System.nanoTime() - start) / 1_000_000;
                    store.finishCommand(cid, "OK", result, null, ms);
                    span.ok(command + " ok");
                } catch (RuntimeException e) {
                    long ms = (System.nanoTime() - start) / 1_000_000;
                    store.finishCommand(cid, "FAILED", null, e.getMessage(), ms);
                    span.fail(e);
                    if (!(e instanceof MobiusException se) || se.code() != ErrorCode.VALIDATION) {
                        drivers.disconnect(deviceId);
                        store.updateDevice(deviceId, "ERROR", null, Actor.SYSTEM);
                    }
                }
                return store.findCommand(cid).orElseThrow();
            } finally {
                lock.unlock();
            }
        }
    }

    /** Journal page of a device, newest first; {@code cursor} = seq of the last row seen (0 = start). */
    public List<DeviceCommand> commands(String deviceId, long cursor, int limit) {
        row(deviceId);
        return store.commands(deviceId, cursor, Math.max(1, Math.min(limit, 200)));
    }

    private SafetyGate gate() {
        SafetyGate g = safety.getIfAvailable();
        if (g == null) {
            throw new MobiusException(ErrorCode.SAFETY_DENIED, "No safety gate available for device actions");
        }
        return g;
    }

    private void emit(String agentId, EventType type, String summary) {
        monitor.emit(MonitorEvent.of(SourceKind.MODULE, "device", agentId, type, summary));
    }
}
