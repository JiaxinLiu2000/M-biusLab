package ai.mobiuslab.master;

import static org.assertj.core.api.Assertions.assertThat;

import ai.mobiuslab.genome.Genome;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MasterTestSpans;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Council aggregation rules on the same committee votes. */
class MasterCouncilTest {

    private final MasterFakes.Genomes genomes = new MasterFakes.Genomes();
    private final MasterFakes.Llm llm = new MasterFakes.Llm();
    private final InMemoryMasterStore store = new InMemoryMasterStore();
    private final MasterTestSpans bus = new MasterTestSpans();
    private final MasterProperties props = MasterProperties.defaults();
    private final MasterAgentBootstrap bootstrap =
            new MasterAgentBootstrap(new MasterFakes.Factory(genomes), genomes, bus, props);
    private final MasterCouncil council = new MasterCouncil(llm, new MasterFakes.Prompts(), genomes, store, bus, props);

    MasterCouncilTest() {
        // pragmatist and strict approve, red team rejects
        llm.structured = r -> MasterFakes.text(r).contains("red team")
                ? new MasterCouncil.Ballot(Vote.REJECT, "risky")
                : new MasterCouncil.Ballot(Vote.APPROVE, "fine");
    }

    private void useRule(String rule) {
        Genome g = bootstrap.initialGenome("p1");
        Map<String, Object> params = new LinkedHashMap<>(g.params());
        params.put("council.rule", rule);
        genomes.active.put("master-p1", new Genome(g.id(), g.agentId(), g.lineageId(), g.parentId(), g.generation(), g.role(),
                g.description(), g.models(), g.nodes(), g.edges(), g.trigger(), g.permissions(), g.memory(), g.workspace(),
                params, g.state()));
    }

    @Test
    void majorityApprovesTwoOfThree() {
        useRule("MAJORITY");
        CouncilDecision d = council.decide("p1", "CREATE_AGENT", Map.of("role", "x"));
        assertThat(d.approved()).isTrue();
        assertThat(d.votes()).hasSize(3);
        assertThat(store.decisions("p1")).hasSize(1);
        assertThat(bus.events).anyMatch(e -> e.type() == EventType.DECISION);
    }

    @Test
    void unanimousRejectsSameVotes() {
        useRule("UNANIMOUS");
        CouncilDecision d = council.decide("p1", "CREATE_AGENT", Map.of("role", "x"));
        assertThat(d.approved()).isFalse();
        assertThat(d.outcome()).isEqualTo("REJECTED");
    }

    @Test
    void weightedRuleUsesWeights() {
        List<CouncilVote> votes = List.of(new CouncilVote("a", Vote.APPROVE, ""), new CouncilVote("b", Vote.REJECT, ""),
                new CouncilVote("c", Vote.REJECT, ""));
        assertThat(MasterCouncil.tally(CouncilRule.WEIGHTED, Map.of("a", 3.0), votes)).isTrue();
        assertThat(MasterCouncil.tally(CouncilRule.WEIGHTED, Map.of(), votes)).isFalse();
    }
}
