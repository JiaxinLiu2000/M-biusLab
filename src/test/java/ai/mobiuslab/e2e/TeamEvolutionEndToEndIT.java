package ai.mobiuslab.e2e;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.evolution.CandidateStatus;
import ai.mobiuslab.evolution.EvolutionDecision;
import ai.mobiuslab.evolution.EvolutionStatus;
import ai.mobiuslab.evolution.EvolutionStore;
import ai.mobiuslab.evolution.RunStatus;
import ai.mobiuslab.evolution.TeamCandidate;
import ai.mobiuslab.evolution.TeamEdit;
import ai.mobiuslab.evolution.TeamEvolutionEngine;
import ai.mobiuslab.genome.Genome;
import ai.mobiuslab.genome.GenomeService;
import ai.mobiuslab.genome.LifecycleState;
import ai.mobiuslab.master.DesignVersion;
import ai.mobiuslab.master.MasterDeployer;
import ai.mobiuslab.master.Project;
import ai.mobiuslab.master.ProjectService;
import ai.mobiuslab.memory.index.QdrantIndex;
import ai.mobiuslab.prompt.PromptLibrary;
import ai.mobiuslab.evolution.TeamEvolutionStore;
import ai.mobiuslab.topology.TopologyService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
 * Team evolution end to end as deployed (started after the individual run ends, entry = first sub-agent): the scripted
 * team mutation proposes a worse candidate (activation + master self-edit → ROLLBACK, topology ROLLED_BACK, self-edit
 * rolled back), a better one (activation → KEEP, topology activated) and a no-op master param (must not fail the run).
 * Scores are steered by the stub, so this checks gate/rollback plumbing, not real improvement. Same isolation as
 * {@link PipelineEndToEndIT}.
 */
@Tag("integration")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "mobius.master.team-evolution-enabled=true",
        "mobius.memory.reindex-interval-ms=3600000"})
class TeamEvolutionEndToEndIT {

    @TempDir
    static Path home;
    static final String COLLECTION = E2eIsolation.collectionName("team");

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
    @Autowired TeamEvolutionEngine team;
    @Autowired EvolutionStore evolutionStore;
    @Autowired TeamEvolutionStore teamStore;
    @Autowired TopologyService topologies;
    @Autowired GenomeService genomes;
    @Autowired JdbcTemplate jdbc;
    @Autowired ScriptedLlmGateway stub;
    @Autowired QdrantIndex qdrant;

    @Test
    void teamEvolutionRollsBackWorseAndKeepsBetter() throws Exception {
        assertEquals(E2eIsolation.DB, jdbc.queryForObject("SELECT DATABASE()", String.class));
        assertTrue(qdrant.ensureCollection(), "temp Qdrant collection " + COLLECTION + " could not be created");
        stub.scriptTeamEvolution(oracle());

        Project p = projects.create("e2e-team-" + System.nanoTime(), null);
        String pid = p.id();
        projects.upload(pid, "tasks.jsonl", Files.readAllBytes(Path.of("demo/promoters/tasks.jsonl")));
        projects.postUserMessage(pid, "Goal: classify DNA sequences in tasks.jsonl as promoter or non_promoter.", "user");
        DesignVersion draft = projects.draftDesign(pid);
        projects.approveDesign(pid, draft.version());
        MasterDeployer.DeployResult r = deployer.deploy(pid, 2000, Actor.USER);
        assertTrue(r.deployed(), "deploy failed at " + r.failedStep() + ": " + r.error());
        assertEquals(2, r.agentIds().size());

        // Deploy starts team evolution (entry = first sub-agent) once the individual run is terminal (10 s poll).
        String entry = r.agentIds().get(0);
        String teamId = pid;
        long deadline = System.currentTimeMillis() + 300_000;
        EvolutionStatus teamRun = null;
        while (teamRun == null && System.currentTimeMillis() < deadline) {
            teamRun = evolutionStore.runs(pid).stream().filter(x -> x.agentId().startsWith("team:"))
                    .findFirst().orElse(null);
            if (teamRun == null) {
                Thread.sleep(1000);
            }
        }
        assertNotNull(teamRun, "deploy did not start team evolution after the individual run finished");
        assertEquals(RunStatus.RUNNING == evolution(r).status() ? "RUNNING" : "TERMINAL", "TERMINAL",
                "team evolution must start only after the individual run is terminal");
        String runId = teamRun.runId();
        assertEquals(entry, teamStore.teamRun(runId).orElseThrow().entryAgentId(), "entry must be the first sub-agent");

        List<EvolutionDecision> decisions = runDecisions(pid, runId);
        while (System.currentTimeMillis() < deadline && team.status(runId).status() == RunStatus.RUNNING) {
            Thread.sleep(1000);
            decisions = runDecisions(pid, runId);
        }
        decisions = runDecisions(pid, runId);
        EvolutionStatus st = team.status(runId);
        System.out.println("E2E team status=" + st.status() + " gen=" + st.generation() + " msg=" + st.message());
        List<TeamCandidate> cands = team.candidates(runId).stream()
                .sorted(Comparator.comparingInt(TeamCandidate::generation)).toList();
        cands.forEach(c -> System.out.println("E2E team candidate gen=" + c.generation() + " " + c.status()
                + " topo=" + c.candidateTopologyId() + " master=" + c.masterGenomeId() + " edits="
                + c.edits().stream().map(TeamEdit::summary).toList()));
        decisions.forEach(d -> System.out.println("E2E team decision " + d.decision() + " parent=" + d.parentScore()
                + " candidate=" + d.candidateScore() + " reason=" + d.reason()));
        assertTrue(decisions.size() >= 3, "expected 3 team decisions; run " + st.status() + ": " + st.message());
        assertNotEquals(RunStatus.FAILED, st.status(), "team run failed: " + st.message());

        Map<String, EvolutionDecision> byCandidate = new HashMap<>();
        decisions.forEach(d -> byCandidate.put(d.candidateId(), d));
        assertTrue(cands.size() >= 2, "expected 2 team candidates, got " + cands.size());
        // (a) worse candidate: activation + master self-edit → ROLLBACK
        TeamCandidate worse = cands.get(0);
        EvolutionDecision dWorse = byCandidate.get(worse.id());
        assertNotNull(dWorse, "no decision for worse candidate");
        assertEquals(EvolutionDecision.Verdict.ROLLBACK, dWorse.decision());
        assertTrue(dWorse.candidateScore() < dWorse.parentScore(), "scripted worse candidate must score lower");
        assertEquals(CandidateStatus.ROLLED_BACK, worse.status());
        assertEquals("ROLLED_BACK", topologyState(worse.candidateTopologyId()));
        assertNotNull(worse.masterGenomeId(), "SET_MASTER_PARAM must create a master self-edit candidate");
        Genome masterCand = genomes.get(worse.masterGenomeId());
        assertEquals(LifecycleState.ROLLED_BACK, masterCand.state());
        Genome masterActive = genomes.active(masterCand.agentId());
        assertNotEquals(masterCand.id(), masterActive.id(), "rolled-back self-edit must not stay active");
        assertEquals("MAJORITY", masterActive.params().get("council.rule"), "master params must be restored");

        // (b) better candidate: activation only → KEEP + activated
        TeamCandidate better = cands.get(1);
        EvolutionDecision dBetter = byCandidate.get(better.id());
        assertNotNull(dBetter, "no decision for better candidate");
        assertEquals(EvolutionDecision.Verdict.KEEP, dBetter.decision());
        assertTrue(dBetter.candidateScore() > dBetter.parentScore());
        assertEquals(CandidateStatus.KEPT, better.status());
        assertEquals("ACTIVE", topologyState(better.candidateTopologyId()));
        assertEquals(better.candidateTopologyId(), topologies.active(teamId).id());

        // (c) no-op master param (council.rule=MAJORITY, already active) must not fail the run nor create a self-edit
        TeamCandidate noop = cands.get(2);
        assertTrue(noop.edits().stream().anyMatch(e -> e.op() == TeamEdit.Op.SET_MASTER_PARAM));
        assertNotNull(byCandidate.get(noop.id()), "no decision for no-op master param candidate");
        assertEquals(null, noop.masterGenomeId(), "no-op master param must not store a self-edit");
        assertEquals("MAJORITY", genomes.active("master-" + pid).params().get("council.rule"));
        System.out.println("E2E team active topology=" + Json.write(topologies.active(teamId).edges()));
    }

    private EvolutionStatus evolution(MasterDeployer.DeployResult r) {
        return evolutionStore.run(r.evolutionRunId()).orElseThrow();
    }

    private List<EvolutionDecision> runDecisions(String goalId, String runId) {
        return team.decisions(goalId).stream().filter(d -> runId.equals(d.runId())).toList();
    }

    private String topologyState(String topologyId) {
        return jdbc.queryForObject("SELECT state FROM team_topology WHERE id = ?", String.class, topologyId);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> oracle() throws Exception {
        Map<String, String> m = new HashMap<>();
        for (String line : Files.readAllLines(Path.of("demo/promoters/tasks.jsonl"))) {
            if (line.isBlank()) {
                continue;
            }
            Map<String, Object> t = Json.read(line, Map.class);
            String seq = String.valueOf(((Map<String, Object>) t.get("input")).get("sequence"));
            m.put(seq, String.valueOf(((Map<String, Object>) t.get("expected")).get("label")));
        }
        return m;
    }
}
