package ai.mobiuslab.master;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.evolution.EvolutionEngine;
import ai.mobiuslab.monitor.MasterTestSpans;
import ai.mobiuslab.topology.TopologyProperties;
import ai.mobiuslab.topology.TriggerScheduler;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** Deploy validation, ordering, failure recovery and idempotency. */
class MasterDeployerTest {

    private final InMemoryMasterStore store = new InMemoryMasterStore();
    private final MasterFakes.Genomes genomes = new MasterFakes.Genomes();
    private final MasterFakes.Factory factory = new MasterFakes.Factory(genomes);
    private final MasterFakes.Llm llm = new MasterFakes.Llm();
    private final MasterFakes.Referee referee = new MasterFakes.Referee();
    private final MasterFakes.Board board = new MasterFakes.Board();
    private final MasterFakes.Decisions decisions = new MasterFakes.Decisions();
    private final MasterFakes.Topology topology = new MasterFakes.Topology();
    private final MasterFakes.Evolution evolution = new MasterFakes.Evolution();
    private final MasterTestSpans bus = new MasterTestSpans();
    private final MasterProperties props = MasterProperties.defaults();
    private MasterDeployer deployer;

    @BeforeEach
    void setUp() {
        MasterFakes.CALLS.clear();
        llm.structured = r -> new MasterCouncil.Ballot(Vote.APPROVE, "ok");
        MasterAgentBootstrap bootstrap = new MasterAgentBootstrap(factory, genomes, bus, props);
        MasterCouncil council = new MasterCouncil(llm, new MasterFakes.Prompts(), genomes, store, bus, props);
        MasterAgent master = new MasterAgent(factory, genomes, council, llm, new MasterFakes.Prompts(), bus, props);
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("evolution", evolution);
        deployer = new MasterDeployer(store, bootstrap, master, council, referee, board, decisions, factory, topology,
                new MasterFakes.Engine(), new TriggerScheduler(null, null, bus, TopologyProperties.defaults()),
                beans.getBeanProvider(EvolutionEngine.class),
                beans.getBeanProvider(ai.mobiuslab.evolution.TeamEvolutionEngine.class), bus, props, new MasterFakes.Prompts());
        store.insertProject(new Project("p1", "P", null, ProjectPhase.DESIGN_REVIEW, "goal", "p1", null, null, null, null,
                Instant.now(), Instant.now()), Actor.USER);
    }

    private static DesignDoc design() {
        return new DesignDoc("goal", "approach", "results",
                List.of(new DesignDoc.TeamRole("solver", "solves", "ON_DEMAND", Map.of("PUBLIC", "READ")),
                        new DesignDoc.TeamRole("critic", "checks", "ON_DEMAND", Map.of("PUBLIC", "READ_WRITE"))),
                new DesignDoc.Criteria("exact answers", 0.02,
                        List.of(new DesignDoc.CriterionDef("c1", "*", "EXACT", Map.of("field", "value"), 1.0))),
                List.of(new DesignDoc.Task("t1", "TRAIN", "a", Map.of("q", "1"), Map.of("value", "1")),
                        new DesignDoc.Task("t2", "VALIDATION", "a", Map.of("q", "2"), Map.of("value", "2")),
                        new DesignDoc.Task("t3", "HELD_OUT", "a", Map.of("q", "3"), Map.of("value", "3"))));
    }

    private void approve() {
        store.addDesign("p1", design(), Actor.USER);
        store.approveDesign("p1", 1, Actor.USER);
    }

    @Test
    void rejectsShortHold() {
        approve();
        assertThatThrownBy(() -> deployer.deploy("p1", 1000, Actor.USER))
                .isInstanceOfSatisfying(MobiusException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION));
        assertThat(factory.creates).isZero();
    }

    @Test
    void rejectsUnapprovedDesign() {
        store.addDesign("p1", design(), Actor.USER);
        assertThatThrownBy(() -> deployer.deploy("p1", 2000, Actor.USER))
                .isInstanceOfSatisfying(MobiusException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION));
        assertThat(referee.locks).isZero();
    }

    @Test
    void deployLocksRefereeBeforeAgentsAndStartsEvolutionOnce() {
        approve();
        MasterDeployer.DeployResult r = deployer.deploy("p1", 2000, Actor.USER);
        assertThat(r.deployed()).isTrue();
        assertThat(store.project("p1").phase()).isEqualTo(ProjectPhase.DEPLOYED);
        assertThat(MasterFakes.CALLS).containsExactly("lock", "create:solver", "create:critic");
        assertThat(referee.locked.get("p1")).hasSize(3);
        assertThat(evolution.starts).hasSize(1);
        assertThat(evolution.starts.get(0).agentId()).startsWith("agt_").hasSizeLessThan(30);

        MasterDeployer.DeployResult again = deployer.deploy("p1", 2000, Actor.USER);
        assertThat(again.deployed()).isTrue();
        assertThat(factory.creates).isEqualTo(2);
        assertThat(evolution.starts).hasSize(1);
    }

    @Test
    void failedDeployCanBeRetriedWithoutDuplicateAgents() {
        approve();
        topology.failOnSave = new IllegalStateException("topology store down");
        MasterDeployer.DeployResult failed = deployer.deploy("p1", 2000, Actor.USER);
        assertThat(failed.deployed()).isFalse();
        assertThat(failed.failedStep()).isEqualTo("Wire team topology");
        assertThat(store.project("p1").phase()).isEqualTo(ProjectPhase.DESIGN_REVIEW);
        assertThat(board.failed).contains("Wire team topology");
        assertThat(decisions.requests).hasSize(1);
        assertThat(evolution.starts).isEmpty();

        topology.failOnSave = null;
        MasterDeployer.DeployResult ok = deployer.deploy("p1", 2000, Actor.USER);
        assertThat(ok.deployed()).isTrue();
        assertThat(factory.creates).isEqualTo(2);
        assertThat(referee.locks).isEqualTo(1);
        assertThat(evolution.starts).hasSize(1);
    }

    @Test
    void concurrentDeployLosesThePhaseClaim() {
        approve();
        assertThat(store.claimPhase("p1", ProjectPhase.DESIGN_REVIEW, ProjectPhase.DEPLOYING, Actor.USER)).isTrue();
        assertThatThrownBy(() -> deployer.deploy("p1", 2000, Actor.USER))
                .isInstanceOfSatisfying(MobiusException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(referee.locks).isZero();
        assertThat(factory.creates).isZero();
    }

    @Test
    void deployRedactsHeldOutAndDerivesOutputSchema() {
        approve();
        assertThat(deployer.deploy("p1", 2000, Actor.USER).deployed()).isTrue();
        DesignDoc stored = store.approvedDesign("p1").body();
        assertThat(stored.heldOutCount()).isEqualTo(1);
        DesignDoc.Task held = stored.tasks().stream().filter(t -> t.id().equals("t3")).findFirst().orElseThrow();
        assertThat(held.input()).isNull();
        assertThat(held.expected()).isNull();
        assertThat(held.category()).isEqualTo("a");
        assertThat(stored.tasks().get(0).expected()).containsEntry("value", "1");
        assertThat(referee.locked.get("p1")).hasSize(3);
        int locks = referee.locks;
        assertThat(deployer.deploy("p1", 2000, Actor.USER).deployed()).isTrue();
        assertThat(referee.locks).isEqualTo(locks);
        assertThat(store.approvedDesign("p1").body().heldOutCount()).isEqualTo(1);
    }

    @Test
    void outputSchemaFromTrainTasks() {
        Map<String, Object> schema = MasterDeployer.outputSchema(design());
        assertThat(schema).containsEntry("required", List.of("value")).containsEntry("additionalProperties", true);
        assertThat(schema.get("properties").toString()).contains("enum=[1]");
        org.assertj.core.api.Assertions.assertThat(deployer.subAgentGenome("p1", design().teamPlan().get(0), "", schema).params())
                .containsKey("outputSchema");
        assertThat(deployer.subAgentGenome("p1", design().teamPlan().get(0), "", schema).permissions().tools())
                .contains(ProjectFolders.PROJECT_READ);
    }

    @Test
    void permissionsFollowTheApprovedDesign() {
        DesignDoc.TeamRole asked = new DesignDoc.TeamRole("solver", "solves", "ON_DEMAND",
                Map.of("PUBLIC", "READ", "GROUP", "READ"), List.of("python-runner"));
        var granted = deployer.subAgentGenome("p1", asked, "").permissions();
        assertThat(granted.labs()).containsExactly("python-runner");
        assertThat(granted.memory()).containsEntry("GROUP:p1", ai.mobiuslab.genome.Access.READ);

        // a role that names no labs keeps the configured defaults
        var fallback = deployer.subAgentGenome("p1", design().teamPlan().get(0), "").permissions();
        assertThat(fallback.labs()).contains("python-runner", "dataset-store", "web-search");
        assertThat(fallback.memory()).containsEntry("GROUP:p1", ai.mobiuslab.genome.Access.READ_WRITE);
    }
}
