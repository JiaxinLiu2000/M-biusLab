package ai.mobiuslab.device;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.Ids;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.device.DeviceSpec.ArgSpec;
import ai.mobiuslab.device.DeviceSpec.CommandSpec;
import ai.mobiuslab.device.driver.CliDriver;
import ai.mobiuslab.device.driver.DeviceDriver;
import ai.mobiuslab.device.driver.DriverRegistry;
import ai.mobiuslab.device.driver.SimulatedDriver;
import ai.mobiuslab.lab.LabRegistry;
import ai.mobiuslab.lab.LabRequest;
import ai.mobiuslab.lab.LabResult;
import ai.mobiuslab.lab.LabTool;
import ai.mobiuslab.safety.ActionProposal;
import ai.mobiuslab.safety.SafetyGate;
import ai.mobiuslab.safety.SafetyVerdict;
import ai.mobiuslab.tasks.DecisionService;
import ai.mobiuslab.tasks.DecisionStatus;
import ai.mobiuslab.tasks.UserDecision;
import ai.mobiuslab.visual.IconService;
import ai.mobiuslab.workspace.WorkspaceTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeviceServiceTest {

    /** In-memory store. */
    static final class MemStore implements DeviceStore {
        final Map<String, DeviceRow> devices = new ConcurrentHashMap<>();
        final Map<String, DeviceGrant> grants = new ConcurrentHashMap<>();
        final Map<String, DeviceCommand> cmds = new ConcurrentHashMap<>();
        final AtomicLong seq = new AtomicLong();

        public DeviceRow saveDevice(DeviceSpec spec, String status, String iconId, Actor actor) {
            DeviceRow r = new DeviceRow(spec, status, iconId);
            devices.put(spec.id(), r);
            return r;
        }

        public void updateDevice(String id, String status, String iconId, Actor actor) {
            devices.computeIfPresent(id, (k, r) -> new DeviceRow(r.spec(), status, iconId == null ? r.iconId() : iconId));
        }

        public Optional<DeviceRow> findDevice(String id) {
            return Optional.ofNullable(devices.get(id));
        }

        public List<DeviceRow> listDevices() {
            return new ArrayList<>(devices.values());
        }

        public synchronized boolean insertGrant(DeviceGrant g, Actor actor) {
            if (findOpenGrant(g.deviceId(), g.agentId()).isPresent()) {
                return false;
            }
            grants.put(g.id(), g);
            return true;
        }

        public Optional<DeviceGrant> findGrant(String id) {
            return Optional.ofNullable(grants.get(id));
        }

        public Optional<DeviceGrant> findOpenGrant(String d, String a) {
            return grants.values().stream().filter(g -> g.deviceId().equals(d) && g.agentId().equals(a))
                    .filter(g -> g.status() == DeviceGrant.Status.PENDING || g.status() == DeviceGrant.Status.GRANTED)
                    .findFirst();
        }

        public List<DeviceGrant> grantsByStatus(DeviceGrant.Status s) {
            return grants.values().stream().filter(g -> g.status() == s).toList();
        }

        public void setDecision(String id, String decisionId) {
            grants.computeIfPresent(id, (k, g) -> new DeviceGrant(g.id(), g.deviceId(), g.agentId(), g.scope(),
                    g.status(), g.reason(), decisionId, g.expiresAt(), g.createdAt()));
        }

        public synchronized boolean transition(String id, DeviceGrant.Status from, DeviceGrant.Status to, String reason,
                                               Instant exp, Actor actor) {
            DeviceGrant g = grants.get(id);
            if (g == null || g.status() != from) {
                return false;
            }
            grants.put(id, g.with(to, reason, exp));
            return true;
        }

        public boolean insertCommand(DeviceCommand c) {
            return cmds.putIfAbsent(c.commandId(), new DeviceCommand(seq.incrementAndGet(), c.commandId(), c.deviceId(),
                    c.agentId(), c.command(), c.args(), "RUNNING", null, null, 0, c.createdAt(), null)) == null;
        }

        public void finishCommand(String cid, String status, Map<String, Object> result, String error, long ms) {
            cmds.computeIfPresent(cid, (k, c) -> new DeviceCommand(c.seq(), cid, c.deviceId(), c.agentId(), c.command(),
                    c.args(), status, result, error, ms, c.createdAt(), Instant.now()));
        }

        public Optional<DeviceCommand> findCommand(String cid) {
            return Optional.ofNullable(cmds.get(cid));
        }

        public List<DeviceCommand> commands(String d, long cursor, int limit) {
            return cmds.values().stream().filter(c -> c.deviceId().equals(d) && (cursor == 0 || c.seq() < cursor))
                    .sorted(Comparator.comparingLong(DeviceCommand::seq).reversed()).limit(limit).toList();
        }
    }

    /** Safety gate with a fixed decision. */
    static final class FakeGate implements SafetyGate {
        volatile SafetyVerdict.Decision decision = SafetyVerdict.Decision.ALLOW;
        final List<ActionProposal> seen = new CopyOnWriteArrayList<>();

        public SafetyVerdict review(ActionProposal p) {
            seen.add(p);
            return new SafetyVerdict(p.id(), decision, 0.1, List.of(), List.of("fake"), List.of("fake"));
        }

        public List<SafetyVerdict> reviewAll(List<ActionProposal> ps) {
            return ps.stream().map(this::review).toList();
        }

        public SafetyVerdict require(ActionProposal p) {
            SafetyVerdict v = review(p);
            if (!v.allowed()) {
                throw new MobiusException(ErrorCode.SAFETY_DENIED, "denied");
            }
            return v;
        }
    }

    /** Decision service holding answers in memory. */
    static final class FakeDecisions implements DecisionService {
        final Map<String, UserDecision> map = new ConcurrentHashMap<>();

        public UserDecision request(String boardId, Actor requester, String question, List<String> options,
                                    Map<String, Object> context) {
            UserDecision d = new UserDecision(Ids.newId("dec"), boardId, requester.asString(), question, options,
                    context, DecisionStatus.OPEN, null, null, Instant.now());
            map.put(d.id(), d);
            return d;
        }

        public UserDecision answer(String id, String answer, Actor user) {
            UserDecision d = map.get(id);
            UserDecision a = new UserDecision(id, d.boardId(), d.requestedBy(), d.question(), d.options(), d.context(),
                    DecisionStatus.ANSWERED, answer, Instant.now(), d.createdAt());
            map.put(id, a);
            return a;
        }

        public Optional<UserDecision> await(String id, Duration timeout) {
            return Optional.ofNullable(map.get(id)).filter(d -> d.status() != DecisionStatus.OPEN);
        }

        public List<UserDecision> open() {
            return map.values().stream().filter(d -> d.status() == DecisionStatus.OPEN).toList();
        }
    }

    /** Lab registry recording registrations. */
    static final class FakeLabs implements LabRegistry {
        final Map<String, LabTool> tools = new ConcurrentHashMap<>();

        public void register(LabTool tool, Actor actor) {
            tools.put(tool.id(), tool);
        }

        public List<LabTool> list() {
            return List.copyOf(tools.values());
        }

        public LabResult invoke(String id, LabRequest r) {
            return tools.get(id).invoke(r);
        }

        public boolean unregister(String id, Actor actor) {
            return tools.remove(id) != null;
        }
    }

    /** Driver tracking overlap. */
    static final class OverlapDriver implements DeviceDriver {
        static final AtomicInteger active = new AtomicInteger();
        static final AtomicInteger maxActive = new AtomicInteger();
        static final AtomicInteger runs = new AtomicInteger();

        public String id() {
            return "overlap";
        }

        public void connect(DeviceSpec spec) {
        }

        public Map<String, Object> execute(String command, Map<String, Object> args, Duration timeout) {
            int now = active.incrementAndGet();
            maxActive.accumulateAndGet(now, Math::max);
            runs.incrementAndGet();
            try {
                Thread.sleep(40);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            active.decrementAndGet();
            return Map.of("ok", true);
        }

        public void disconnect() {
        }

        public boolean healthy() {
            return true;
        }
    }

    MemStore store;
    FakeGate gate;
    FakeDecisions decisions;
    FakeLabs labs;
    DeviceService svc;

    @BeforeEach
    void setUp() {
        store = new MemStore();
        gate = new FakeGate();
        decisions = new FakeDecisions();
        labs = new FakeLabs();
        StaticListableBeanFactory bf = new StaticListableBeanFactory();
        bf.addBean("gate", gate);
        ObjectProvider<SafetyGate> gp = bf.getBeanProvider(SafetyGate.class);
        ObjectProvider<IconService> ip = bf.getBeanProvider(IconService.class);
        Map<String, Supplier<DeviceDriver>> f = new ConcurrentHashMap<>();
        f.put(SimulatedDriver.ID, SimulatedDriver::new);
        f.put("overlap", OverlapDriver::new);
        svc = new DeviceService(store, new DriverRegistry(f), gp, decisions, labs, WorkspaceTestSupport.monitor(), ip,
                Duration.ofHours(8), Duration.ofSeconds(10), Duration.ofSeconds(5));
        DeviceBootstrap.demoDevices().forEach(s -> svc.register(s, Actor.SYSTEM));
        OverlapDriver.active.set(0);
        OverlapDriver.maxActive.set(0);
        OverlapDriver.runs.set(0);
    }

    private DeviceGrant grant(String deviceId, String agent) {
        DeviceGrant g = svc.requestAccess(deviceId, agent, DeviceGrant.Scope.CONTROL, "demo", Actor.agent(agent), null);
        decisions.answer(g.decisionId(), "approve", Actor.USER);
        return svc.resolve(g.id());
    }

    @Test
    void commandWithoutGrantIsForbidden() {
        MobiusException e = assertThrows(MobiusException.class, () -> svc.execute("sim-spectrophotometer", "a1",
                "measure_absorbance", Map.of("sample_id", "s1", "wavelength", 450), "c1"));
        assertEquals(ErrorCode.FORBIDDEN, e.code());
    }

    @Test
    void denyVerdictSkipsUserAndDenies() {
        gate.decision = SafetyVerdict.Decision.DENY;
        DeviceGrant g = svc.requestAccess("sim-pipette", "a1", DeviceGrant.Scope.CONTROL, "x", Actor.agent("a1"), null);
        assertEquals(DeviceGrant.Status.DENIED, g.status());
        assertTrue(decisions.map.isEmpty());
        assertTrue(labs.tools.isEmpty());
    }

    @Test
    void userApproveGrantsAndRegistersLabTool() {
        DeviceGrant pending = svc.requestAccess("sim-pipette", "a1", DeviceGrant.Scope.CONTROL, "x", Actor.agent("a1"), null);
        assertEquals(DeviceGrant.Status.PENDING, pending.status());
        assertEquals(1, decisions.map.size());
        assertEquals(pending.id(), svc.requestAccess("sim-pipette", "a1", null, "x", Actor.agent("a1"), null).id());
        decisions.answer(pending.decisionId(), "approve", Actor.USER);
        DeviceGrant g = svc.resolve(pending.id());
        assertEquals(DeviceGrant.Status.GRANTED, g.status());
        assertTrue(g.expiresAt().isAfter(Instant.now().plus(Duration.ofHours(7))));
        assertTrue(labs.tools.containsKey("device:sim-pipette"));
        assertEquals(g, svc.resolve(pending.id()));
        assertTrue(svc.get("sim-pipette").grantedAgentIds().contains("a1"));
        LabResult r = labs.invoke("device:sim-pipette",
                new LabRequest("r1", "a1", "aspirate", Map.of("volume_ul", 10), null));
        assertTrue(r.ok(), r.error());
        assertEquals(10.0, r.data().get("held_ul"));
    }

    @Test
    void userDenyDenies() {
        DeviceGrant p = svc.requestAccess("sim-pipette", "a1", DeviceGrant.Scope.CONTROL, "x", Actor.agent("a1"), null);
        decisions.answer(p.decisionId(), "deny", Actor.USER);
        assertEquals(DeviceGrant.Status.DENIED, svc.resolve(p.id()).status());
        assertTrue(labs.tools.isEmpty());
    }

    @Test
    void outOfRangeRejectedBeforeSafetyReview() {
        grant("sim-thermal-cycler", "a1");
        int before = gate.seen.size();
        MobiusException e = assertThrows(MobiusException.class, () -> svc.execute("sim-thermal-cycler", "a1",
                "set_temperature", Map.of("c", 150), "c1"));
        assertEquals(ErrorCode.VALIDATION, e.code());
        MobiusException unknown = assertThrows(MobiusException.class, () -> svc.execute("sim-thermal-cycler", "a1",
                "self_destruct", Map.of(), "c2"));
        assertEquals(ErrorCode.VALIDATION, unknown.code());
        assertEquals(before, gate.seen.size());
        DeviceCommand ok = svc.execute("sim-thermal-cycler", "a1", "set_temperature", Map.of("c", 95), "c3");
        assertEquals("OK", ok.status());
        assertEquals(before + 1, gate.seen.size());
    }

    @Test
    void concurrentCommandsNeverOverlapAndCommandIdIsIdempotent() throws Exception {
        svc.register(new DeviceSpec("ov", "HARDWARE", "ov", "overlap", "x", Map.of(),
                List.of(CommandSpec.of("go", "go", true, ArgSpec.number("n", 0, 100)))), Actor.SYSTEM);
        grant("ov", "a1");
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<DeviceCommand>> fs = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                int n = i;
                fs.add(pool.submit(() -> svc.execute("ov", "a1", "go", Map.of("n", n), "cmd-" + n)));
            }
            for (Future<DeviceCommand> f : fs) {
                assertEquals("OK", f.get().status());
            }
        }
        assertEquals(1, OverlapDriver.maxActive.get());
        assertEquals(8, OverlapDriver.runs.get());

        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<DeviceCommand>> fs = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                fs.add(pool.submit(() -> svc.execute("ov", "a1", "go", Map.of("n", 1), "same")));
            }
            for (Future<DeviceCommand> f : fs) {
                assertEquals("OK", f.get().status());
            }
        }
        assertEquals(9, OverlapDriver.runs.get());
        assertEquals(9, svc.commands("ov", 0, 50).size());
    }

    @Test
    void expirySweepRevokesAccess() {
        DeviceGrant g = grant("sim-pipette", "a1");
        store.grants.put(g.id(), g.with(DeviceGrant.Status.GRANTED, null, Instant.now().minusSeconds(1)));
        assertEquals(1, svc.sweep());
        assertEquals(DeviceGrant.Status.EXPIRED, svc.grant(g.id()).status());
        MobiusException e = assertThrows(MobiusException.class,
                () -> svc.execute("sim-pipette", "a1", "status", Map.of(), "s1"));
        assertEquals(ErrorCode.FORBIDDEN, e.code());
    }

    @Test
    void revokeBlocksCommands() {
        DeviceGrant g = grant("sim-pipette", "a1");
        assertEquals(DeviceGrant.Status.REVOKED, svc.revoke(g.id(), Actor.USER).status());
        assertFalse(svc.get("sim-pipette").grantedAgentIds().contains("a1"));
        assertFalse(labs.tools.containsKey(DeviceLabTool.toolId("sim-pipette")), "device tool unregistered after last grant revoked");
        assertThrows(MobiusException.class, () -> svc.execute("sim-pipette", "a1", "status", Map.of(), "s2"));
    }

    @Test
    void cliDriverRunsArgvOnlyAndRefusesShell() {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        DeviceSpec spec = new DeviceSpec("jv", "SOFTWARE", "java", "cli", "jvm", Map.of("executable", java),
                List.of(new CommandSpec("version", "java -version", List.of(), false, null, null, List.of("-version")),
                        new CommandSpec("prop", "print", List.of(new ArgSpec("v", "string", null, null, null, true)),
                                false, null, null, List.of("-D{v}", "-version"))));
        CliDriver d = new CliDriver(() -> null);
        d.connect(spec);
        Map<String, Object> out = d.execute("version", Map.of(), Duration.ofSeconds(30));
        assertEquals(0, out.get("exitCode"));
        assertTrue(String.valueOf(out.get("output")).toLowerCase().contains("version"));
        MobiusException meta = assertThrows(MobiusException.class,
                () -> d.execute("prop", Map.of("v", "x; rm -rf /"), Duration.ofSeconds(5)));
        assertEquals(ErrorCode.FORBIDDEN, meta.code());
        assertThrows(MobiusException.class, () -> d.execute("prop", Map.of("v", "a|b"), Duration.ofSeconds(5)));
        CliDriver shell = new CliDriver(() -> null);
        MobiusException sh = assertThrows(MobiusException.class, () -> shell.connect(new DeviceSpec("sh", "SOFTWARE", "sh",
                "cli", "shell", Map.of("executable", "cmd.exe"), List.of())));
        assertEquals(ErrorCode.FORBIDDEN, sh.code());
    }
}
