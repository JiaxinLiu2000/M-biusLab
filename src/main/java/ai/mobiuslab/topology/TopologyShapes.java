package ai.mobiuslab.topology;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Pure builders for initial team topologies (no persistence; save through {@link TopologyService}). */
public final class TopologyShapes {

    private TopologyShapes() {
    }

    /**
     * Master dispatches to the first sub-agent; each sub-agent hands its output to the next (EACH, synchronous),
     * so one task flows through the whole team and the last member is the terminal. All sub-agents report to the
     * master in the hierarchy. With a single sub-agent this equals a one-edge star. Team evolution starts from
     * here (entry = first sub-agent) and may rewire it into fan-out, barriers or batches.
     */
    public static TeamTopology pipeline(String teamId, String masterAgentId, List<String> subAgentIds) {
        List<TeamMember> members = new ArrayList<>();
        members.add(new TeamMember(masterAgentId, "master", null, null));
        List<TeamEdge> edges = new ArrayList<>();
        for (int i = 0; i < subAgentIds.size(); i++) {
            String sub = subAgentIds.get(i);
            members.add(new TeamMember(sub, "worker", null, masterAgentId));
            if (i == 0) {
                edges.add(new TeamEdge("dispatch-" + sub, List.of(masterAgentId), List.of(sub), null, List.of(),
                        ActivationPolicy.each(), true, null, false, null));
            } else {
                String prev = subAgentIds.get(i - 1);
                edges.add(new TeamEdge("handoff-" + prev + "-" + sub, List.of(prev), List.of(sub), null, List.of(),
                        ActivationPolicy.each(), false, null, false, null));
            }
        }
        return new TeamTopology(null, teamId, null, null, members, List.of(), edges, Map.of("shape", "pipeline"));
    }
}
