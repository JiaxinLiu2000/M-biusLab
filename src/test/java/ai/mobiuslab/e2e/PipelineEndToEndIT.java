package ai.mobiuslab.e2e;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ai.mobiuslab.agent.AgentRecord;
import ai.mobiuslab.common.Actor;
import ai.mobiuslab.memory.index.QdrantIndex;
import ai.mobiuslab.evolution.EvolutionDecision;
import ai.mobiuslab.evolution.EvolutionEngine;
import ai.mobiuslab.evolution.EvolutionStatus;
import ai.mobiuslab.evolution.FinalComparison;
import ai.mobiuslab.evolution.RunStatus;
import ai.mobiuslab.llm.LlmGateway;
import ai.mobiuslab.master.DesignDoc;
import ai.mobiuslab.master.DesignVersion;
import ai.mobiuslab.master.MasterDeployer;
import ai.mobiuslab.master.MasterStore;
import ai.mobiuslab.master.Project;
import ai.mobiuslab.master.ProjectService;
import ai.mobiuslab.prompt.PromptLibrary;
import ai.mobiuslab.safety.referee.RefereeService;
import ai.mobiuslab.tasks.TaskBoard;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.context.event.SimpleApplicationEventMulticaster;
import org.springframework.core.ResolvableType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * End-to-end pipeline through the real Spring beans with only the model gateway scripted: project → upload →
 * goal message → design → approve → deploy → evolution (one KEEP expected) → final held-out comparison. Runs against
 * an isolated, freshly created {@code mobiuslab_e2e} schema, a temp MOBIUS_HOME and a temp Qdrant collection.
 * <p>The "improvement" is plumbing-only: {@link ScriptedLlmGateway} hard-codes a GC-content heuristic that it applies
 * once the scripted mutation adds its marker line, so a KEEP proves the loop wiring (mutate → evaluate → gate →
 * activate → held-out comparison), not that any real model improved.
 */
@Tag("integration")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "mobius.master.team-evolution-enabled=false",
        "mobius.memory.reindex-interval-ms=3600000"})
class PipelineEndToEndIT {

    @TempDir
    static Path home;
    static final String COLLECTION = E2eIsolation.collectionName("pipeline");

    /** Points the context at the isolated schema / home / collection. */
    @DynamicPropertySource
    static void isolate(DynamicPropertyRegistry r) {
        E2eIsolation.register(r, home, COLLECTION);
    }

    @AfterAll
    static void dropCollection() {
        E2eIsolation.dropCollection(COLLECTION);
    }

    /** Test beans: scripted gateway and a multicaster that suppresses ApplicationReadyEvent listeners. */
    @TestConfiguration
    static class Stubs {
        @Bean
        @Primary
        ScriptedLlmGateway scriptedLlmGateway(ObjectProvider<PromptLibrary> prompts) {
            return new ScriptedLlmGateway(prompts);
        }

        /** Drops ApplicationReadyEvent (recovery/device listeners); the test ensures the Qdrant collection itself. */
        @Bean(name = "applicationEventMulticaster")
        SimpleApplicationEventMulticaster applicationEventMulticaster() {
            return new SimpleApplicationEventMulticaster() {
                @Override
                public void multicastEvent(ApplicationEvent event, ResolvableType type) {
                    if (!(event instanceof ApplicationReadyEvent)) {
                        super.multicastEvent(event, type);
                    }
                }
            };
        }
    }

    @Autowired ProjectService projects;
    @Autowired MasterDeployer deployer;
    @Autowired MasterStore store;
    @Autowired EvolutionEngine evolution;
    @Autowired RefereeService referee;
    @Autowired TaskBoard board;
    @Autowired PromptLibrary prompts;
    @Autowired JdbcTemplate jdbc;
    @Autowired LlmGateway gateway;
    @Autowired ScriptedLlmGateway stub;
    @Autowired QdrantIndex qdrant;

    @Test
    void fullPipelineImprovesHeldOut() throws Exception {
        assertTrue(gateway instanceof ScriptedLlmGateway, "stub must replace the real gateway");
        String url = jdbc.queryForObject("SELECT DATABASE()", String.class);
        assertEquals(E2eIsolation.DB, url, "must run against the isolated schema");
        assertTrue(qdrant.ensureCollection(), "temp Qdrant collection " + COLLECTION + " could not be created");
        run();
    }

    private void run() throws Exception {
        Project p = projects.create("e2e-" + System.nanoTime(), null);
        String pid = p.id();
        byte[] data = Files.readAllBytes(Path.of("demo/promoters/tasks.jsonl"));
        projects.upload(pid, "tasks.jsonl", data);
        projects.postUserMessage(pid, "Goal: classify DNA sequences in tasks.jsonl as promoter or non_promoter.", "user");
        DesignVersion draft = projects.draftDesign(pid);
        List<DesignDoc.Task> tasks = draft.body().tasks();
        assertEquals(150, tasks.size(), "tasks must come from the uploaded dataset, not the LLM examples");
        assertFalse(tasks.stream().anyMatch(t -> t.id().equals("x1")));
        projects.approveDesign(pid, draft.version());

        MasterDeployer.DeployResult r = deployer.deploy(pid, 2000, Actor.USER);
        assertTrue(r.deployed(), "deploy failed at " + r.failedStep() + ": " + r.error());
        assertNotNull(r.evolutionRunId(), "evolution did not start: " + r.error());
        assertTrue(referee.isLocked(pid), "referee must lock the goal");
        List<AgentRecord> agents = projects.agents(pid);
        Set<String> subIds = Set.copyOf(r.agentIds());
        assertEquals(2, subIds.size());
        assertTrue(agents.stream().map(AgentRecord::id).collect(Collectors.toSet()).containsAll(subIds));

        long deadline = System.currentTimeMillis() + 120_000;
        EvolutionStatus st = evolution.status(r.evolutionRunId());
        while (st.status() == RunStatus.RUNNING && System.currentTimeMillis() < deadline) {
            Thread.sleep(1000);
            st = evolution.status(r.evolutionRunId());
        }
        System.out.println("E2E run status=" + st.status() + " gen=" + st.generation() + " msg=" + st.message());
        List<EvolutionDecision> decisions = evolution.decisions(pid);
        decisions.forEach(d -> System.out.println("E2E decision " + d.decision() + " parent=" + d.parentScore()
                + " candidate=" + d.candidateScore() + " reason=" + d.reason()));
        assertFalse(decisions.isEmpty(), "no evolution decision; run " + st.status() + ": " + st.message());
        EvolutionDecision keep = decisions.stream().filter(d -> d.decision() == EvolutionDecision.Verdict.KEEP)
                .findFirst().orElseThrow(() -> new AssertionError("no KEEP decision: " + decisions));
        assertTrue(keep.parentScore() > 0, "baseline scored 0: pipeline broken");
        assertTrue(keep.candidateScore() > keep.parentScore());
        String primary = r.agentIds().get(0);
        AgentRecord primaryRec = projects.agents(pid).stream().filter(a -> a.id().equals(primary)).findFirst().orElseThrow();
        String activeGenome = primaryRec.activeGenomeId();

        FinalComparison fc = evolution.finalComparison(pid, primary);
        System.out.println("E2E final baseline=" + fc.baselineHeldOut() + " current=" + fc.currentHeldOut()
                + " baselineGenome=" + fc.baselineGenomeId() + " currentGenome=" + fc.currentGenomeId()
                + " active=" + activeGenome);
        assertTrue(fc.baselineHeldOut() > 0);
        assertTrue(fc.currentHeldOut() > 0);
        assertTrue(fc.currentHeldOut() >= fc.baselineHeldOut());
        assertFalse(fc.baselineGenomeId().equals(fc.currentGenomeId()), "KEEP must activate a new genome");
        assertEquals(activeGenome, fc.currentGenomeId());

        assertFalse(board.board(p.boardId(), false).isEmpty(), "task board must have entries");

        Thread.sleep(2000); // monitor bus flushes asynchronously
        String in = subIds.stream().map(s -> "'" + s + "'").collect(Collectors.joining(","));
        Integer nodeEvents = jdbc.queryForObject("SELECT COUNT(*) FROM monitor_event WHERE agent_id IN (" + in + ")",
                Integer.class);
        assertTrue(nodeEvents != null && nodeEvents > 0, "no monitor events from sub-agent runs");
        // the approved design is redacted after the referee locks (HELD_OUT keeps id/split/category only)
        assertTrue(store.approvedDesign(pid).body().tasks().stream()
                .filter(t -> "HELD_OUT".equalsIgnoreCase(t.split())).allMatch(t -> t.input() == null),
                "HELD_OUT inputs must be redacted from the approved design");
        List<String> heldOut = tasks.stream()
                .filter(t -> "HELD_OUT".equalsIgnoreCase(t.split()))
                .map(t -> String.valueOf(t.input().get("sequence"))).toList();
        assertFalse(heldOut.isEmpty());
        for (String seq : heldOut) {
            Integer leaks = jdbc.queryForObject("SELECT COUNT(*) FROM monitor_event WHERE agent_id IN (" + in
                    + ") AND payload LIKE ?", Integer.class, "%" + seq.substring(0, 60) + "%");
            assertEquals(0, leaks, "HELD_OUT input leaked to monitor payload");
        }
        Set<String> modules = stub.calls().stream().map(ScriptedLlmGateway.Call::callerModule)
                .collect(Collectors.toSet());
        System.out.println("E2E stub modules=" + modules + " calls=" + stub.calls().size());
        assertTrue(modules.contains("master.design"));
        assertTrue(modules.contains("master.council"));
        assertTrue(modules.contains("evolution"));

        Integer notes = jdbc.queryForObject("SELECT COUNT(*) FROM memory_note WHERE deleted = 0", Integer.class);
        Integer pending = jdbc.queryForObject("SELECT COUNT(*) FROM memory_note WHERE index_pending = 1", Integer.class);
        System.out.println("E2E memory notes=" + notes + " pending=" + pending + " collection=" + COLLECTION);
        assertEquals(0, pending, "memory notes left index_pending: Qdrant indexing failed");
    }
}
