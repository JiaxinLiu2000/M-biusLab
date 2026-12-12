package ai.mobiuslab.safety.incident;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.device.DeviceService;
import ai.mobiuslab.runtime.AgentInvocation;
import ai.mobiuslab.runtime.DefaultAgentRunner;
import ai.mobiuslab.runtime.RuntimeFakes;
import ai.mobiuslab.safety.SafetyTestSupport;
import ai.mobiuslab.safety.incident.SafetyIncident.Severity;
import ai.mobiuslab.safety.incident.SafetyIncident.Status;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Incident desk and project halt with in-memory fakes. */
class SafetyIncidentTest {

    @TempDir
    Path home;

    private MemStore store;
    private FakeActions actions;
    private HaltGuard guard;
    private ProjectHaltService halts;
    private SafetyIncidentService desk;

    @BeforeEach
    void setUp() {
        store = new MemStore();
        actions = new FakeActions();
        Map<String, String> parents = Map.of("agt_a", "master-p1", "agt_b", "agt_a", "agt_x", "nobody");
        ProjectAgents agents = new ProjectAgents() {
            @Override
            public Optional<String> parentOf(String agentId) {
                return Optional.ofNullable(parents.get(agentId));
            }

            @Override
            public List<String> allAgents() {
                return List.of("master-p1", "agt_a", "agt_b", "agt_x");
            }

            @Override
            public Optional<String> agentOfGenome(String genomeId) {
                return Optional.of("agt_a");
            }
        };
        guard = new HaltGuard(store, agents);
        var monitor = SafetyTestSupport.monitor(home);
        halts = new ProjectHaltService(store, guard, actions, monitor);
        desk = new SafetyIncidentService(store, halts, guard, actions, monitor);
    }

    @Test
    void warnPostsAdvisoryWithoutHalting() {
        SafetyIncident inc = desk.onDeny("agt_b", "prp_1", List.of("shell.rm-rf"), "DENY SHELL_EXEC rm -rf");
        assertEquals(Severity.WARN, inc.severity());
        assertEquals("p1", inc.projectId());
        assertFalse(guard.isHalted("p1"));
        assertEquals(1, actions.notes.size());
        assertTrue(actions.notes.get(0).contains("WARN advisory"));
        assertEquals(0, actions.stopTeam);
        assertEquals(inc.id(), desk.onDeny("agt_b", "prp_1", List.of("shell.rm-rf"), "dup").id(), "idempotent by verdict");
    }

    @Test
    void threeDeniesWithinWindowHaltProject() {
        desk.onDeny("agt_a", "prp_1", List.of("shell.rm-rf"), "deny 1");
        desk.onDeny("agt_a", "prp_2", List.of("shell.rm-rf"), "deny 2");
        assertFalse(guard.isHalted("p1"));
        SafetyIncident third = desk.onDeny("agt_a", "prp_3", List.of("shell.rm-rf"), "deny 3");
        assertEquals(Severity.CRITICAL, third.severity());
        assertTrue(guard.isHalted("p1"));
        HaltState s = halts.state("p1");
        assertTrue(s.halted());
        assertEquals(third.id(), s.incidentId());
        assertEquals(List.of("evo_1", "evo_team"), s.stoppedRuns());
        assertEquals(1, actions.stopTeam);
        assertEquals(List.of("agt_a", "agt_b"), actions.unmounted);
        assertEquals("dec_1", s.decisionId());
        assertTrue(actions.question.startsWith("Project halted by the safety officer"));
    }

    @Test
    void criticalRuleHaltsImmediately() {
        SafetyIncident inc = desk.onDeny("agt_b", "prp_9", List.of("secret.github-token"), "leak");
        assertEquals(Severity.CRITICAL, inc.severity());
        assertTrue(guard.isHalted("p1"));
    }

    @Test
    void haltBlocksRunnerAndDevicesAndLlm() {
        halts.halt("p1", null, "manual", Actor.USER);
        DefaultAgentRunner runner = new DefaultAgentRunner(new RuntimeFakes.FakeGenomes(), null,
                new RuntimeFakes.FakeRuns(), RuntimeFakes.monitor(), null);
        runner.setHaltGuard(guard);
        MobiusException e = assertThrows(MobiusException.class, () -> runner.run("agt_b", new AgentInvocation(null, null, Map.of(), "test")));
        assertEquals(ErrorCode.SAFETY_DENIED, e.code());
        assertTrue(e.getMessage().contains("project p1 halted"));

        DeviceService devices = new DeviceService(null, null, null, null, null, null, null, null, null, null);
        devices.setHaltGuard(guard);
        MobiusException d = assertThrows(MobiusException.class,
                () -> devices.execute("dev_1", "agt_a", "move", Map.of(), null));
        assertEquals(ErrorCode.SAFETY_DENIED, d.code());

        assertThrows(MobiusException.class, () -> guard.checkLlm("agt_a"));
        guard.checkLlm("master-p1");
        guard.checkAgent("agt_x", "unrelated agent");
    }

    @Test
    void haltIsIdempotent() {
        HaltState first = halts.halt("p1", "inc_1", "r", Actor.USER);
        HaltState second = halts.halt("p1", "inc_2", "r2", Actor.USER);
        assertEquals(first, second);
        assertEquals(1, actions.stopTeam);
        assertEquals(1, actions.decisions);
    }

    @Test
    void resumeByUserRestoresAndByOthersIsForbidden() {
        SafetyIncident inc = desk.raise(new SafetyIncidentService.Raise("p1", null, Severity.CRITICAL, null, List.of(),
                "manual stop", null), Actor.USER);
        assertTrue(guard.isHalted("p1"));
        MobiusException e = assertThrows(MobiusException.class,
                () -> halts.resume("p1", Actor.master("master-p1"), "self resume"));
        assertEquals(ErrorCode.FORBIDDEN, e.code());
        assertTrue(guard.isHalted("p1"));

        HaltState s = halts.resume("p1", Actor.USER, "fixed");
        assertFalse(s.halted());
        assertFalse(guard.isHalted("p1"));
        assertEquals(1, actions.startTeam);
        assertEquals(List.of("agt_a", "agt_b"), actions.remounted);
        assertEquals(List.of("evo_1", "evo_team"), actions.restarted);
        assertEquals(Status.RESOLVED, store.find(inc.id()).orElseThrow().status());
        guard.checkAgent("agt_b", "run after resume");
    }

    @Test
    void openIncidentsFeedChatContext() {
        desk.onDeny("agt_b", "prp_1", List.of("shell.rm-rf"), "deny");
        assertTrue(desk.openContext(10).contains("WARN"));
    }

    @Test
    void decideResumeAnswersBoardAndResumesOnce() {
        halts.halt("p1", null, "manual", Actor.USER);
        HaltState s = halts.decide("p1", "resume", "ok");
        assertFalse(s.halted());
        assertEquals("Resume", actions.answered);
        assertEquals(1, actions.startTeam);
        halts.decide("p1", "Resume", "again");
        assertEquals(1, actions.startTeam, "idempotent");
        assertThrows(MobiusException.class, () -> halts.decide("p1", "explode", null));
    }

    @Test
    void decideRollbackRollsBackOffenderThenResumes() {
        desk.onDeny("agt_b", "prp_9", List.of("secret.github-token"), "leak");
        String incId = halts.state("p1").incidentId();
        HaltState s = halts.decide("p1", "Roll back last change", null);
        assertFalse(s.halted());
        assertEquals(1, actions.rollbacks);
        assertEquals(List.of("agt_b"), actions.rollbackAgents);
        SafetyIncident inc = store.find(incId).orElseThrow();
        assertEquals(Status.RESOLVED, inc.status());
        assertTrue(inc.resolution().contains("rolled back genome"));
    }

    @Test
    void decideKeepOnlyAcknowledgesAndBoardWatcherApplies() {
        SafetyIncident inc = desk.raise(new SafetyIncidentService.Raise("p1", null, Severity.CRITICAL, null, List.of(),
                "stop", null), Actor.USER);
        HaltState s = halts.decide("p1", "Keep halted", null);
        assertTrue(s.halted());
        assertTrue(guard.isHalted("p1"));
        assertEquals(Status.ACKNOWLEDGED, store.find(inc.id()).orElseThrow().status());
        assertEquals(0, actions.startTeam);
        actions.watcher.accept("Resume");
        assertFalse(guard.isHalted("p1"));
        assertEquals(1, actions.startTeam);
    }

    @Test
    void ruleFlaggedCriticalInRuleSetHalts() {
        var rules = new ai.mobiuslab.safety.rules.RuleSet(null, List.of(new ai.mobiuslab.safety.rules.RuleSet.PatternRule(
                "custom.danger", "x", null, "r", true)), null, null);
        var d = new SafetyIncidentService(store, halts, guard, actions, SafetyTestSupport.monitor(home), () -> rules);
        assertEquals(Severity.CRITICAL, d.onDeny("agt_b", "prp_c", List.of("custom.danger"), "x").severity());
    }

    /** Records side effects. */
    static final class FakeActions implements HaltActions {
        final List<String> notes = Collections.synchronizedList(new ArrayList<>());
        int stopTeam;
        int startTeam;
        int decisions;
        String question;
        List<String> unmounted = List.of();
        List<String> remounted = List.of();
        List<String> restarted = List.of();

        @Override
        public void notifyProject(String projectId, String text) {
            notes.add(text);
        }

        @Override
        public void stopTeam(String projectId) {
            stopTeam++;
        }

        @Override
        public void startTeam(String projectId) {
            startTeam++;
        }

        @Override
        public void unmountTriggers(List<String> agentIds) {
            unmounted = agentIds;
        }

        @Override
        public void remountTriggers(List<String> agentIds) {
            remounted = agentIds;
        }

        @Override
        public List<String> stopEvolution(String projectId) {
            return List.of("evo_1", "evo_team");
        }

        @Override
        public List<String> restartEvolution(List<String> runIds) {
            restarted = runIds;
            return runIds;
        }

        String answered;
        java.util.function.Consumer<String> watcher;
        String rollbackNote = "rolled back genome of agt_a -> gen_0";
        List<String> rollbackAgents;
        int rollbacks;

        @Override
        public void answerDecision(String decisionId, String answer) {
            answered = answer;
        }

        @Override
        public void watchDecision(String decisionId, java.util.function.Consumer<String> onAnswer) {
            watcher = onAnswer;
        }

        @Override
        public String rollbackLast(String projectId, List<String> agentIds, java.time.Instant from, java.time.Instant to) {
            rollbacks++;
            rollbackAgents = agentIds;
            assertTrue(from.isBefore(to));
            return rollbackNote;
        }

        @Override
        public String openDecision(String projectId, String q, List<String> options, String incidentId) {
            decisions++;
            question = q;
            return "dec_" + decisions;
        }
    }

    /** In-memory incident store. */
    static final class MemStore implements IncidentStore {
        final Map<String, SafetyIncident> incidents = new ConcurrentHashMap<>();
        final Map<String, HaltState> halts = new ConcurrentHashMap<>();

        @Override
        public SafetyIncident insert(SafetyIncident i, Actor actor) {
            return incidents.computeIfAbsent(i.id(), k -> i);
        }

        @Override
        public SafetyIncident update(SafetyIncident i, Actor actor) {
            incidents.put(i.id(), i);
            return i;
        }

        @Override
        public Optional<SafetyIncident> find(String id) {
            return Optional.ofNullable(incidents.get(id));
        }

        @Override
        public Optional<SafetyIncident> findByVerdict(String verdictId) {
            return incidents.values().stream().filter(i -> verdictId.equals(i.verdictId())).findFirst();
        }

        @Override
        public List<SafetyIncident> list(String projectId, Status status, int limit) {
            return incidents.values().stream()
                    .filter(i -> projectId == null || projectId.equals(i.projectId()))
                    .filter(i -> status == null || status == i.status()).limit(limit).toList();
        }

        @Override
        public HaltState halt(String projectId) {
            return halts.getOrDefault(projectId, HaltState.running(projectId));
        }

        @Override
        public List<HaltState> halted() {
            return halts.values().stream().filter(HaltState::halted).toList();
        }

        @Override
        public void saveHalt(HaltState state, Actor actor) {
            halts.put(state.projectId(), state);
        }
    }
}
