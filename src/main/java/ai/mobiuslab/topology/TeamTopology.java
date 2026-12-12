package ai.mobiuslab.topology;

import java.util.List;
import java.util.Map;

/** One immutable version of a team's collaboration topology (members, groups, edges). */
public record TeamTopology(String id, String teamId, Integer version, String parentId, List<TeamMember> members,
                           List<TeamGroup> groups, List<TeamEdge> edges, Map<String, Object> params) {

    public TeamTopology {
        members = members == null ? List.of() : List.copyOf(members);
        groups = groups == null ? List.of() : List.copyOf(groups);
        edges = edges == null ? List.of() : List.copyOf(edges);
        params = params == null ? Map.of() : Map.copyOf(params);
    }

    /** Copy with persistence identity assigned. */
    public TeamTopology withIdentity(String newId, int newVersion, String newParentId) {
        return new TeamTopology(newId, teamId, newVersion, newParentId, members, groups, edges, params);
    }
}
