package ai.mobiuslab.evolution;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.llm.ChatRequest;
import ai.mobiuslab.llm.ChatResult;
import ai.mobiuslab.llm.DecisionRequest;
import ai.mobiuslab.llm.DecisionResult;
import ai.mobiuslab.llm.LlmGateway;
import ai.mobiuslab.master.MasterAgent;
import ai.mobiuslab.monitor.RecordingMonitorBus;
import ai.mobiuslab.safety.referee.CandidateRunner;
import ai.mobiuslab.safety.referee.CriteriaSpec;
import ai.mobiuslab.safety.referee.EvaluationReport;
import ai.mobiuslab.safety.referee.RefereeAdvisory;
import ai.mobiuslab.safety.referee.RefereeService;
import ai.mobiuslab.safety.referee.Split;
import ai.mobiuslab.safety.referee.TaskCase;
import ai.mobiuslab.topology.ActivationPolicy;
import ai.mobiuslab.topology.TeamEdge;
import ai.mobiuslab.topology.TeamRunner;
import ai.mobiuslab.topology.TeamTopology;
import ai.mobiuslab.topology.TopologyEngine;
import ai.mobiuslab.topology.TopologyService;
import ai.mobiuslab.topology.TopologyState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;

/** Team evolution keeps better topologies, rolls back worse ones and concludes master self-edits. */
class TeamEvolutionEngineTest {

    EvolutionFakes.Store store;
    Topologies topologies;
    MasterAgent master;
    TeamRunner teamRunner;
    List<TeamEdit> proposal;

    /** In-memory versioned topology service. */
    static final class Topologies implements TopologyService {
        final Map<String, TeamTopology> byId = new LinkedHashMap<>();
        final Map<String, TopologyState> states = new LinkedHashMap<>();

        public synchronized TeamTopology save(TeamTopology draft, Actor actor, String reason) {
            TeamTopology t = draft.withIdentity("top_" + (byId.size() + 1), byId.size() + 1, draft.parentId());
            byId.put(t.id(), t);
            states.put(t.id(), TopologyState.DRAFT);
            return t;
        }
        public synchronized void activate(String id, Actor actor) {
            states.replaceAll((k, v) -> v == TopologyState.ACTIVE ? TopologyState.RETIRED : v);
            states.put(id, TopologyState.ACTIVE);
        }
        public TeamTopology rollback(String teamId, Actor actor, String reason) { throw new UnsupportedOperationException(); }
        public synchronized TeamTopology active(String teamId) {
            return states.entrySet().stream().filter(e -> e.getValue() == TopologyState.ACTIVE)
                    .map(e -> byId.get(e.getKey())).findFirst().orElse(null);
        }
        public List<TeamTopology> history(String teamId) { return new ArrayList<>(byId.values()); }
        public synchronized TeamTopology get(String id) { return byId.get(id); }
        public synchronized void discard(String id, Actor actor, String reason) { states.put(id, TopologyState.ROLLED_BACK); }
        public TeamTopology defaultStar(String teamId, String masterAgentId, List<String> subAgentIds) { return null; }
    }

    /** Referee scoring the candidate output's "quality". */
    static final class Referee implements RefereeService {
        public void lock(String goalId, CriteriaSpec spec, List<TaskCase> tasks, Actor actor) { }
        public boolean isLocked(String goalId) { return true; }
        public List<Map<String, Object>> visibleInputs(String goalId, Split split) { return List.of(); }
        public boolean isHeldOutSample(String sampleId, String sequence) { return false; }
        public EvaluationReport evaluate(String goalId, String subjectId, Split split, CandidateRunner runner) {
            double q = ((Number) runner.run("t1", Map.of("x", 1)).get("quality")).doubleValue();
            return new EvaluationReport(goalId, subjectId, split, q, Map.of("a", q), 1, 0, 0.0, Instant.now(), List.of());
        }
        public RefereeAdvisory checkSelfAssessment(String goalId, String genomeId, double claimed, double actual) { return null; }
        public List<RefereeAdvisory> advisories(String goalId) { return List.of(); }
    }

    /** LLM returning the scripted proposal. */
    final class Llm implements LlmGateway {
        public ChatResult chat(ChatRequest request) { throw new UnsupportedOperationException(); }
        @SuppressWarnings("unchecked")
        public <T> T chatStructured(ChatRequest request, String jsonSchema, Class<T> type) {
            return (T) new TeamEvolutionEngine.TeamProposal(proposal, "because");
        }
        public DecisionResult decide(DecisionRequest request) { throw new UnsupportedOperationException(); }
    }

    /** Quality: 0.5, +0.3 if d-a is an ALL edge, -0.2 if a dispatch edge is missing, -0.2 for council.rule ANY. */
    static double quality(TeamTopology t) {
        double q = 0.5;
        if (t.edges().stream().anyMatch(e -> e.id().equals("d-a") && e.activation().kind() == ActivationPolicy.Kind.ALL)) {
            q += 0.3;
        }
        if (t.edges().size() < 2) {
            q -= 0.2;
        }
        if ("ANY".equals(t.params().get("master.council.rule"))) {
            q -= 0.2;
        }
        return q;
    }

    @BeforeEach
    void setUp() {
        store = new EvolutionFakes.Store();
        topologies = new Topologies();
        TeamTopology base = topologies.save(TopologyMutatorTest.star().withIdentity(null, 0, null), Actor.SYSTEM, "seed");
        topologies.activate(base.id(), Actor.SYSTEM);
        master = Mockito.mock(MasterAgent.class);
        Mockito.when(master.wouldChange(anyString(), anyMap())).thenReturn(true);
        teamRunner = Mockito.mock(TeamRunner.class);
        Mockito.when(teamRunner.runOnce(anyString(), eq("m"), anyMap(), any())).thenAnswer(inv -> {
            TeamTopology t = topologies.get(inv.getArgument(0));
            return Map.of("a", Map.of("quality", quality(t)));
        });
    }

    TeamEvolutionEngine engine() {
        EvolutionFakes.Prompts prompts = new EvolutionFakes.Prompts();
        return new TeamEvolutionEngine(store, new MemTeamStore(), new ObjectiveService(store), topologies,
                Mockito.mock(TopologyEngine.class), new TopologyMutator(), teamRunner, new Referee(), master,
                new EvolutionFakes.Genomes(), new Llm(), prompts, new EvolutionFakes.Tasks(),
                new EvolutionFakes.Decisions(), new RecordingMonitorBus(), EvolutionProperties.defaults(), Runnable::run);
    }

    TeamEvolutionRequest req() {
        return new TeamEvolutionRequest("goal1", "proj1", "team", "m", "board1", 1, 2, 0.7);
    }

    @Test
    void resumeStopsTeamRunWithoutBinding() {
        Instant now = Instant.now();
        store.runs.put("evo_t", new EvolutionStatus("evo_t", "goal1", "proj1", "team:ghost", "obj", "l",
                RunStatus.RUNNING, 1, "top_1", req().toEvolutionRequest("obj"), "generation 1", now, now));
        engine().resumeRunning();
        assertEquals(RunStatus.STOPPED, store.runs.get("evo_t").status());
    }

    @Test
    void betterTopologyIsKeptAndActivated() {
        proposal = List.of(new TeamEdit(TeamEdit.Op.SET_ACTIVATION, "d-a", ActivationPolicy.all(), null, null, null,
                null, null, null, null, null));
        TeamEvolutionEngine engine = engine();
        engine.start(req());
        assertEquals("top_2", topologies.active("team").id());
        assertEquals(TopologyState.RETIRED, topologies.states.get("top_1"));
        assertEquals(EvolutionDecision.Verdict.KEEP, engine.decisions("goal1").get(0).decision());
    }

    @Test
    void worseTopologyIsRolledBack() {
        proposal = List.of(new TeamEdit(TeamEdit.Op.REMOVE_EDGE, "d-b", null, null, null, null, null, null, null, null, null));
        TeamEvolutionEngine engine = engine();
        engine.start(req());
        assertEquals("top_1", topologies.active("team").id());
        assertEquals(TopologyState.ROLLED_BACK, topologies.states.get("top_2"));
        assertEquals(EvolutionDecision.Verdict.ROLLBACK, store.decisions.get(0).decision());
    }

    @Test
    void losingMasterParamIsRolledBackViaConcludeSelfEdit() {
        proposal = List.of(new TeamEdit(TeamEdit.Op.SET_MASTER_PARAM, null, null, null, null, null, null, null, null,
                "council.rule", "ANY"));
        Mockito.when(master.applySelfEditParams(eq("proj1"), eq(Map.of("council.rule", "ANY")), anyString()))
                .thenReturn(EvolutionFakes.genome("mg1", Map.of()));
        engine().start(req());
        assertEquals("top_1", topologies.active("team").id());
        assertEquals(TopologyState.ROLLED_BACK, topologies.states.get("top_2"));
        Mockito.verify(master).concludeSelfEdit(eq("proj1"), eq("mg1"), anyString(), isNull(), eq(0.5));
    }

    /** In-memory team store. */
    static final class MemTeamStore implements TeamEvolutionStore {
        final Map<String, TeamRun> runs = new LinkedHashMap<>();
        final Map<String, TeamCandidate> candidates = new LinkedHashMap<>();

        public void insertTeamRun(TeamRun run, Actor actor) { runs.put(run.runId(), run); }
        public Optional<TeamRun> teamRun(String runId) { return Optional.ofNullable(runs.get(runId)); }
        public void insertCandidate(TeamCandidate c, Actor actor) { candidates.put(c.id(), c); }
        public void updateCandidate(TeamCandidate c, Actor actor) { candidates.put(c.id(), c); }
        public List<TeamCandidate> candidates(String runId) {
            return candidates.values().stream().filter(c -> c.runId().equals(runId)).toList();
        }
    }
}
