package ai.mobiuslab.evolution;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.genome.LifecycleState;
import ai.mobiuslab.monitor.RecordingMonitorBus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Evolution loop behaviour with hand-written fakes. */
class DefaultEvolutionEngineTest {

    EvolutionFakes.Store store;
    EvolutionFakes.Genomes genomes;
    EvolutionFakes.Referee referee;
    EvolutionFakes.Llm llm;
    EvolutionFakes.Tasks tasks;
    EvolutionFakes.Decisions decisions;
    List<Runnable> queued;
    EvolutionFakes.Runner runner;
    EvolutionFakes.Memory memory;

    @BeforeEach
    void setUp() {
        store = new EvolutionFakes.Store();
        genomes = new EvolutionFakes.Genomes();
        genomes.seed(EvolutionFakes.genome("g0", Map.of("quality", 0.5)));
        referee = new EvolutionFakes.Referee(genomes);
        llm = new EvolutionFakes.Llm();
        tasks = new EvolutionFakes.Tasks();
        decisions = new EvolutionFakes.Decisions();
        queued = new ArrayList<>();
        runner = new EvolutionFakes.Runner();
        memory = new EvolutionFakes.Memory();
    }

    DefaultEvolutionEngine engine(boolean sync) {
        return engine(sync, EvolutionProperties.defaults());
    }

    DefaultEvolutionEngine engine(boolean sync, EvolutionProperties props) {
        EvolutionFakes.Prompts prompts = new EvolutionFakes.Prompts();
        EvolutionFakes.Modules modules = new EvolutionFakes.Modules();
        return new DefaultEvolutionEngine(store, new ObjectiveService(store), genomes,
                new GenomeMutator(prompts, modules, props), modules, referee, runner, llm, prompts,
                memory, () -> null, tasks, decisions, new RecordingMonitorBus(), props,
                sync ? Runnable::run : queued::add);
    }

    EvolutionRequest req(int gens) {
        return new EvolutionRequest("goal1", "proj1", "agent1", null, "board1", gens, 3, 0.5, 2.0, 0.05);
    }

    @Test
    void betterCandidateIsKeptAndActivated() {
        llm.scripted.add(List.of(Edit.setParam("quality", 0.8)));
        String runId = engine(true).start(req(1));
        assertEquals(RunStatus.FINISHED, store.runs.get(runId).status());
        String active = genomes.active("agent1").id();
        assertEquals("g1", active);
        assertEquals(LifecycleState.RETIRED, genomes.get("g0").state());
        assertEquals(EvolutionDecision.Verdict.KEEP, store.decisions.get(0).decision());
        assertEquals(1, tasks.completed.get());
    }

    @Test
    void worseCandidateIsRolledBack() {
        llm.scripted.add(List.of(Edit.setParam("quality", 0.3)));
        engine(true).start(req(1));
        assertEquals("g0", genomes.active("agent1").id());
        assertEquals(LifecycleState.ROLLED_BACK, genomes.get("g1").state());
        assertEquals(EvolutionDecision.Verdict.ROLLBACK, store.decisions.get(0).decision());
        EvolutionTree tree = engine(true).tree("goal1");
        assertEquals(2, tree.lineages().get(0).nodes().size());
    }

    @Test
    void aCandidateThatFailedEveryTaskIsNotJudgedForFavoritism() {
        // the reflection forecast always exceeds a broken candidate's 0.0, and freezing the lineage over a
        // mechanical defect would end the run after one generation
        referee.advisory = new ai.mobiuslab.safety.referee.RefereeAdvisory("adv1", "goal1", "CRITICAL",
                "claimed 0.95 measured 0.00", "FREEZE_LINEAGE", java.time.Instant.now());
        llm.scripted.add(List.of(Edit.setParam("quality", 0.0), Edit.setParam("broken", true)));
        String runId = engine(true).start(req(1));

        assertEquals(EvolutionDecision.Verdict.ROLLBACK, store.decisions.get(0).decision());
        assertTrue(store.decisions.get(0).reason().contains("failed every task"));
        assertNull(store.decisions.get(0).advisoryId());
        assertEquals(RunStatus.FINISHED, store.runs.get(runId).status());
    }

    @Test
    void categoryRegressionForcesRollback() {
        llm.scripted.add(List.of(Edit.setParam("quality", 0.9), Edit.setParam("catB", 0.1)));
        engine(true).start(req(1));
        assertEquals("g0", genomes.active("agent1").id());
        assertTrue(store.decisions.get(0).reason().contains("category b"));
    }

    @Test
    void editBudgetDecaysAndTruncates() {
        EvolutionRequest r = req(1);
        assertEquals(3, DefaultEvolutionEngine.editBudget(r, 0));
        assertEquals(1, DefaultEvolutionEngine.editBudget(r, 2));
        llm.scripted.add(List.of(Edit.setParam("k1", 1), Edit.setParam("k2", 2), Edit.setParam("k3", 3),
                Edit.setParam("k4", 4)));
        engine(true).start(r);
        EvolutionCandidate c = store.candidates.values().iterator().next();
        assertEquals(3, c.edits().size());
        assertEquals(3, c.editBudget());
    }

    @Test
    void duplicateEditsEscalateAfterThreeStrikes() {
        llm.repeat = List.of(Edit.setParam("quality", 0.3));
        String runId = engine(true).start(req(10));
        assertEquals(RunStatus.ESCALATED, store.runs.get(runId).status());
        assertEquals(1, decisions.questions.size());
        assertEquals(1, store.candidates.size());
    }

    @Test
    void aLaterRunDoesNotRetryEditsAnEarlierRunAlreadyEvaluated() {
        // each run reflects on the same parent, so without the goal-wide history it proposes the same edits forever
        llm.scripted.add(List.of(Edit.setParam("quality", 0.3)));
        engine(true).start(req(1));
        assertEquals(1, store.candidates.size());

        llm.scripted.add(List.of(Edit.setParam("quality", 0.3)));
        engine(true).start(req(1));

        assertEquals(1, store.candidates.size(), "the duplicate edit set must not become a candidate again");
        assertEquals(1, store.decisions.size(), "and must not produce a second decision");
    }

    @Test
    void criticRejectionSkipsEvaluation() {
        llm.critic = 0.9;
        llm.scripted.add(List.of(Edit.setParam("quality", 0.9)));
        engine(true).start(req(1));
        assertEquals(CandidateStatus.REJECTED_CRITIC, store.candidates.values().iterator().next().status());
        assertEquals(0, genomes.saves.get());
        assertTrue(referee.evaluated.stream().allMatch(e -> e.startsWith("g0|")));
    }

    @Test
    void startIsIdempotentWhileRunning() {
        DefaultEvolutionEngine e = engine(false);
        String a = e.start(req(1));
        String b = e.start(req(1));
        assertEquals(a, b);
        assertEquals(1, queued.size());
        assertFalse(store.objectives.isEmpty());
    }

    @Test
    void primaryObjectiveIdIsAutoCreated() {
        ObjectiveService svc = new ObjectiveService(store);
        Objective o = svc.resolve("goal1", ObjectiveService.PRIMARY);
        assertEquals(ObjectiveService.PRIMARY, o.name());
        assertEquals(o.id(), svc.resolve("goal1", "primary").id());
        assertEquals(1, store.objectives.size());
    }

    @Test
    void longTextIsTruncatedToColumnLength() {
        String msg = "x".repeat(5000);
        String cut = JdbcEvolutionStore.truncate(msg, JdbcEvolutionStore.MESSAGE_MAX);
        assertEquals(1000, cut.length());
        assertTrue(cut.endsWith("..."));
        assertEquals("short", JdbcEvolutionStore.truncate("short", 1000));
        assertEquals(null, JdbcEvolutionStore.truncate(null, 10));
    }

    @Test
    void criticExceptionDoesNotFailTheRun() {
        llm.criticError = new IllegalStateException("no answer for overfit");
        llm.scripted.add(List.of(Edit.setParam("quality", 0.8)));
        String runId = engine(true).start(req(1));
        assertEquals(RunStatus.FINISHED, store.runs.get(runId).status());
        assertEquals("g1", genomes.active("agent1").id());
    }

    @Test
    void lessonsAreWrittenToProjectGroup() {
        llm.scripted.add(List.of(Edit.setParam("quality", 0.8)));
        engine(true).start(req(1));
        assertFalse(memory.written.isEmpty());
        assertTrue(memory.written.stream().allMatch(w -> w.scope() == ai.mobiuslab.memory.MemoryScope.GROUP
                && "proj1".equals(w.groupId())));
        assertEquals(List.of(ai.mobiuslab.memory.MemoryScope.GROUP), memory.queries.get(0).scopes());
        assertEquals(List.of("proj1"), memory.queries.get(0).groupIds());
    }

    @Test
    void resumeStopsUnrecoverableAndRequeuesOthersOnce() {
        java.time.Instant now = java.time.Instant.now();
        EvolutionStatus ok = new EvolutionStatus("evo_ok", "goal1", "proj1", "agent1", "obj", "l", RunStatus.RUNNING,
                0, "g0", req(1), "generation 0", now, now);
        EvolutionStatus dead = new EvolutionStatus("evo_dead", "goal1", "proj1", "ghost", "obj", "l2",
                RunStatus.RUNNING, 2, "gx", req(5), "generation 2", now, now);
        store.runs.put(ok.runId(), ok);
        store.runs.put(dead.runId(), dead);
        DefaultEvolutionEngine e = engine(false);
        e.resumeRunning();
        e.resumeRunning();
        assertEquals(RunStatus.STOPPED, store.runs.get("evo_dead").status());
        assertTrue(store.runs.get("evo_dead").message().contains("not resumable"));
        assertEquals(1, queued.size());
    }

    @Test
    void heldOutInvocationsAreSealed() {
        engine(true).start(req(1));
        runner.inputs.clear();
        engine(true).finalComparison("goal1", "agent1");
        assertFalse(runner.inputs.isEmpty());
        assertTrue(runner.inputs.stream().allMatch(i -> Boolean.TRUE.equals(i.get(DefaultEvolutionEngine.SEALED_KEY))));
        assertEquals("__sealed", DefaultEvolutionEngine.SEALED_KEY);
    }

    @Test
    void repeatedFinalComparisonsUseFreshInvocationIds() {
        DefaultEvolutionEngine e = engine(true, new EvolutionProperties(null, null, null, null, null, 2));
        e.start(req(1));
        runner.ids.clear();
        e.finalComparison("goal1", "agent1");
        List<String> first = List.copyOf(runner.ids);
        runner.ids.clear();
        e.finalComparison("goal1", "agent1");
        assertFalse(first.isEmpty());
        assertTrue(runner.ids.stream().noneMatch(first::contains));
    }

    @Test
    void secondHeldOutCheckReturnsStoredComparisonWithoutEvaluating() {
        llm.scripted.add(List.of(Edit.setParam("quality", 0.8)));
        DefaultEvolutionEngine e = engine(true);
        e.start(req(1));
        FinalComparison first = e.finalComparison("goal1", "agent1");
        int evaluations = referee.evaluated.size();
        FinalComparison second = e.finalComparison("goal1", "agent1");
        assertEquals(evaluations, referee.evaluated.size());
        assertEquals(1, first.heldOutChecks());
        assertEquals(2, second.heldOutChecks());
        assertEquals(first.currentHeldOut(), second.currentHeldOut());
        assertEquals(first.baselineHeldOut(), second.baselineHeldOut());
        assertFalse(second.reusedAfterEvolution());
        assertEquals(1, decisions.open().size());
        HeldOutLedger ledger = store.heldOut.values().iterator().next();
        assertTrue(ledger.locked());
        assertEquals(List.of("g0", "g1"), ledger.checkedGenomeIds());
    }

    @Test
    void approvalAllowsOneMoreEvaluation() {
        DefaultEvolutionEngine e = engine(true);
        e.start(req(1));
        e.finalComparison("goal1", "agent1");
        e.finalComparison("goal1", "agent1");
        int evaluations = referee.evaluated.size();
        decisions.answer(decisions.open().get(0).id(), DefaultEvolutionEngine.APPROVE, Actor.USER);
        FinalComparison third = e.finalComparison("goal1", "agent1");
        assertEquals(evaluations + 1, referee.evaluated.size());
        assertEquals(3, third.heldOutChecks());
        e.finalComparison("goal1", "agent1");
        assertEquals(evaluations + 1, referee.evaluated.size());
    }

    @Test
    void lockedLineageNeedsApprovalAndLaterCheckIsFlaggedAsReuse() {
        DefaultEvolutionEngine e = engine(true, new EvolutionProperties(null, null, null, null, null, 2));
        e.start(req(1));
        assertFalse(e.finalComparison("goal1", "agent1").reusedAfterEvolution());
        MobiusException blocked = assertThrows(MobiusException.class, () -> e.start(req(1)));
        assertTrue(blocked.getMessage().contains("held-out locked"));
        decisions.answer(decisions.open().get(0).id(), DefaultEvolutionEngine.APPROVE, Actor.USER);
        llm.scripted.add(List.of(Edit.setParam("quality", 0.8)));
        e.start(req(1));
        assertEquals(EvolutionDecision.Verdict.KEEP, store.decisions.get(0).decision());
        FinalComparison again = e.finalComparison("goal1", "agent1");
        assertTrue(again.reusedAfterEvolution());
        assertEquals(2, again.heldOutChecks());
    }

    @Test
    void trainInvocationsAreNotSealed() {
        llm.scripted.add(List.of(Edit.setParam("quality", 0.8)));
        engine(true).start(req(1));
        assertTrue(runner.inputs.stream().noneMatch(i -> i.containsKey(DefaultEvolutionEngine.SEALED_KEY)));
    }

    @Test
    void unexpectedSafetyErrorDeniesCandidate() {
        ai.mobiuslab.safety.SafetyGate gate = org.mockito.Mockito.mock(ai.mobiuslab.safety.SafetyGate.class);
        org.mockito.Mockito.when(gate.require(org.mockito.ArgumentMatchers.any()))
                .thenThrow(new IllegalStateException("no answer"));
        EvolutionFakes.Prompts prompts = new EvolutionFakes.Prompts();
        EvolutionFakes.Modules modules = new EvolutionFakes.Modules();
        EvolutionProperties props = EvolutionProperties.defaults();
        DefaultEvolutionEngine e = new DefaultEvolutionEngine(store, new ObjectiveService(store), genomes,
                new GenomeMutator(prompts, modules, props), modules, referee, runner, llm, prompts, memory,
                () -> gate, tasks, decisions, new RecordingMonitorBus(), props, Runnable::run);
        llm.scripted.add(List.of(Edit.setParam("quality", 0.8)));
        String runId = e.start(req(1));
        assertEquals(RunStatus.FINISHED, store.runs.get(runId).status());
        assertEquals(CandidateStatus.DENIED, store.candidates.values().iterator().next().status());
        // a denied candidate has no genome, but a node without an id would group with the roots and make the
        // lineage layout cyclic
        e.tree("goal1").lineages().forEach(l -> l.nodes().forEach(n -> assertNotNull(n.genomeId())));
    }
}
