package ai.mobiuslab.evolution;

import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.topology.ActivationPolicy;
import ai.mobiuslab.topology.TeamEdge;
import ai.mobiuslab.topology.TeamMember;
import ai.mobiuslab.topology.TeamTopology;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Pure team mutation ops and their validation. */
class TopologyMutatorTest {

    private final TopologyMutator mutator = new TopologyMutator();

    static TeamTopology star() {
        return new TeamTopology("top_1", "team", 1, null,
                List.of(new TeamMember("m", "master", null, null), new TeamMember("a", "w", null, "m"),
                        new TeamMember("b", "w", null, "m")),
                List.of(),
                List.of(edge("d-a", List.of("m"), List.of("a")), edge("d-b", List.of("m"), List.of("b"))),
                Map.of("q", 0.5));
    }

    static TeamEdge edge(String id, List<String> from, List<String> to) {
        return new TeamEdge(id, from, to, null, List.of(), ActivationPolicy.each(), true, null, false, null);
    }

    static TeamEdit op(TeamEdit.Op op, String edgeId) {
        return new TeamEdit(op, edgeId, null, null, null, null, null, null, null, null, null);
    }

    @Test
    void appliesEdgeMemberAndMasterOps() {
        List<TeamEdit> edits = List.of(
                new TeamEdit(TeamEdit.Op.SET_ACTIVATION, "d-a", ActivationPolicy.all(), null, null, null, null, null, null, null, null),
                new TeamEdit(TeamEdit.Op.SET_ASYNC, "d-b", null, false, null, null, null, null, null, null, null),
                new TeamEdit(TeamEdit.Op.ADD_EDGE, null, null, null, edge("join", List.of("a", "b"), List.of("m")),
                        null, null, null, null, null, null),
                new TeamEdit(TeamEdit.Op.SET_TRANSFORMS, "join", null, null, null, List.of("identity"), null, null, null, null, null),
                new TeamEdit(TeamEdit.Op.SET_MANAGER, null, null, null, null, null, "b", null, "a", null, null),
                new TeamEdit(TeamEdit.Op.SET_MASTER_PARAM, null, null, null, null, null, null, null, null, "council.rule", "MAJORITY"));
        TopologyMutator.Result r = mutator.apply(star(), edits, "m");
        TeamTopology t = r.topology();
        assertEquals("top_1", t.parentId());
        assertEquals(ActivationPolicy.Kind.ALL, t.edges().get(0).activation().kind());
        assertFalse(t.edges().get(1).async());
        assertEquals(List.of("identity"), t.edges().get(2).transforms());
        assertEquals("a", t.members().get(2).managerAgentId());
        assertEquals(Map.of("council.rule", "MAJORITY"), r.masterParams());
        assertEquals("MAJORITY", t.params().get("master.council.rule"));
        assertTrue(r.topology().id() == null);
    }

    @Test
    void rejectsBadReferences() {
        assertThrows(MobiusException.class, () -> mutator.apply(star(), List.of(op(TeamEdit.Op.REMOVE_EDGE, "nope")), "m"));
        assertThrows(MobiusException.class, () -> mutator.apply(star(), List.of(new TeamEdit(TeamEdit.Op.ADD_EDGE, null,
                null, null, edge("x", List.of("m"), List.of("ghost")), null, null, null, null, null, null)), "m"));
        assertThrows(MobiusException.class, () -> mutator.apply(star(), List.of(new TeamEdit(TeamEdit.Op.ADD_EDGE, null,
                null, null, edge("d-a", List.of("m"), List.of("b")), null, null, null, null, null, null)), "m"));
        assertThrows(MobiusException.class, () -> mutator.apply(star(), List.of(new TeamEdit(TeamEdit.Op.SET_ACTIVATION,
                "d-a", ActivationPolicy.kOfN(3), null, null, null, null, null, null, null, null)), "m"));
        assertThrows(MobiusException.class, () -> mutator.apply(star(), List.of(new TeamEdit(TeamEdit.Op.SET_GROUP,
                null, null, null, null, null, "a", "nogroup", null, null, null)), "m"));
    }

    @Test
    void refusesToDisconnectEntry() {
        assertThrows(MobiusException.class, () -> mutator.apply(star(),
                List.of(op(TeamEdit.Op.REMOVE_EDGE, "d-a"), op(TeamEdit.Op.REMOVE_EDGE, "d-b")), "m"));
        // removing one branch keeps the entry connected
        assertEquals(1, mutator.apply(star(), List.of(op(TeamEdit.Op.REMOVE_EDGE, "d-a")), "m").topology().edges().size());
    }
}
