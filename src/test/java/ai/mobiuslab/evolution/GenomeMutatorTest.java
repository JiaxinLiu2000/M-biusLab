package ai.mobiuslab.evolution;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.genome.EdgeGene;
import ai.mobiuslab.genome.Genome;
import ai.mobiuslab.genome.LifecycleState;
import ai.mobiuslab.genome.NodeGene;
import ai.mobiuslab.genome.NodeKind;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** GenomeMutator edit semantics. */
class GenomeMutatorTest {

    final GenomeMutator mutator = new GenomeMutator(new EvolutionFakes.Prompts(), new EvolutionFakes.Modules(),
            EvolutionProperties.defaults());
    final Genome parent = EvolutionFakes.genome("g0", Map.of());

    static Set<String> edges(Genome g) {
        return g.edges().stream().map(e -> e.from() + "->" + e.to()).collect(Collectors.toSet());
    }

    @Test
    void removeNodeRewiresEdges() {
        Genome child = mutator.apply(parent, List.of(Edit.removeNode("a")), Actor.SYSTEM);
        assertEquals(Set.of("in->b", "b->out"), edges(child));
        assertNull(child.id());
        assertEquals("g0", child.parentId());
        assertEquals(1, child.generation());
        assertEquals(LifecycleState.DRAFT, child.state());
    }

    @Test
    void removeInputOrOutputIsRefused() {
        MobiusException e = assertThrows(MobiusException.class,
                () -> mutator.apply(parent, List.of(Edit.setParam("x", 1), Edit.removeNode("out")), Actor.SYSTEM));
        assertTrue(e.getMessage().contains("edit[1]"));
        assertThrows(MobiusException.class, () -> mutator.apply(parent, List.of(Edit.removeNode("in")), Actor.SYSTEM));
    }

    @Test
    void addNodeInsertsAfter() {
        NodeGene v = new NodeGene("v", null, 0, NodeKind.LLM, null, null, null);
        Genome child = mutator.apply(parent, List.of(Edit.addNode(v, "a")), Actor.SYSTEM);
        assertEquals(Set.of("in->a", "a->v", "v->b", "b->out"), edges(child));
        assertEquals(List.of(new EdgeGene("in", "a", null)).get(0), child.edges().get(0));
    }
}
