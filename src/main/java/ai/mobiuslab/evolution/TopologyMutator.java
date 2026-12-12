package ai.mobiuslab.evolution;

import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.topology.ActivationPolicy;
import ai.mobiuslab.topology.TeamEdge;
import ai.mobiuslab.topology.TeamGroup;
import ai.mobiuslab.topology.TeamMember;
import ai.mobiuslab.topology.TeamRunner;
import ai.mobiuslab.topology.TeamTopology;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure function applying {@link TeamEdit}s to a topology. Validates every reference and refuses edits that would
 * disconnect the entry agent (an entry that reached other members must still reach at least one). Master params
 * are returned separately and also mirrored into the topology params as {@code master.<key>}.
 */
@Component
public class TopologyMutator {

    /** Mutated (unsaved) topology plus the master params requested by SET_MASTER_PARAM edits. */
    public record Result(TeamTopology topology, Map<String, Object> masterParams) {
    }

    /** Applies the edits in order; throws INVALID on any bad reference or entry disconnection. */
    public Result apply(TeamTopology parent, List<TeamEdit> edits, String entryAgentId) {
        List<TeamMember> members = new ArrayList<>(parent.members());
        List<TeamEdge> edges = new ArrayList<>(parent.edges());
        Map<String, Object> params = new LinkedHashMap<>(parent.params());
        Map<String, Object> master = new LinkedHashMap<>();
        Set<String> memberIds = new HashSet<>();
        members.forEach(m -> memberIds.add(m.agentId()));
        if (!memberIds.contains(entryAgentId)) {
            throw MobiusException.invalid("entry agent " + entryAgentId + " is not a member");
        }
        for (TeamEdit e : edits) {
            if (e == null || e.op() == null) {
                throw MobiusException.invalid("team edit needs op");
            }
            switch (e.op()) {
                case SET_ACTIVATION -> {
                    if (e.activation() == null) {
                        throw MobiusException.invalid("SET_ACTIVATION needs activation");
                    }
                    replace(edges, e.edgeId(), x -> copy(x, e.activation(), x.async(), x.transforms()));
                }
                case SET_ASYNC -> {
                    if (e.async() == null) {
                        throw MobiusException.invalid("SET_ASYNC needs async");
                    }
                    replace(edges, e.edgeId(), x -> copy(x, x.activation(), e.async(), x.transforms()));
                }
                case SET_TRANSFORMS -> replace(edges, e.edgeId(),
                        x -> copy(x, x.activation(), x.async(), e.transforms() == null ? List.of() : e.transforms()));
                case ADD_EDGE -> {
                    TeamEdge n = e.edge();
                    if (n == null || n.id() == null || n.id().isBlank()) {
                        throw MobiusException.invalid("ADD_EDGE needs edge with id");
                    }
                    if (edges.stream().anyMatch(x -> x.id().equals(n.id()))) {
                        throw MobiusException.invalid("edge " + n.id() + " already exists");
                    }
                    edges.add(n);
                }
                case REMOVE_EDGE -> {
                    if (!edges.removeIf(x -> x.id().equals(e.edgeId()))) {
                        throw MobiusException.invalid("unknown edge " + e.edgeId());
                    }
                }
                case SET_GROUP -> {
                    if (e.groupId() != null && parent.groups().stream().map(TeamGroup::id).noneMatch(e.groupId()::equals)) {
                        throw MobiusException.invalid("unknown group " + e.groupId());
                    }
                    replaceMember(members, e.agentId(), m -> new TeamMember(m.agentId(), m.role(), e.groupId(), m.managerAgentId()));
                }
                case SET_MANAGER -> {
                    if (e.managerAgentId() != null && (!memberIds.contains(e.managerAgentId())
                            || e.managerAgentId().equals(e.agentId()))) {
                        throw MobiusException.invalid("invalid manager " + e.managerAgentId());
                    }
                    replaceMember(members, e.agentId(), m -> new TeamMember(m.agentId(), m.role(), m.groupId(), e.managerAgentId()));
                }
                case SET_MASTER_PARAM -> {
                    if (e.key() == null || e.key().isBlank()) {
                        throw MobiusException.invalid("SET_MASTER_PARAM needs key");
                    }
                    master.put(e.key(), e.value());
                    params.put("master." + e.key(), e.value());
                }
            }
        }
        for (TeamEdge x : edges) {
            validateEdge(x, memberIds);
        }
        TeamTopology child = new TeamTopology(null, parent.teamId(), null, parent.id(), members, parent.groups(), edges, params);
        boolean wasConnected = !TeamRunner.reachableTerminals(parent, entryAgentId).equals(Set.of(entryAgentId));
        boolean isConnected = !TeamRunner.reachableTerminals(child, entryAgentId).equals(Set.of(entryAgentId));
        if (wasConnected && !isConnected) {
            throw MobiusException.invalid("edits would disconnect entry agent " + entryAgentId);
        }
        return new Result(child, master);
    }

    private static void validateEdge(TeamEdge x, Set<String> members) {
        if (x.from().isEmpty() || x.to().isEmpty()) {
            throw MobiusException.invalid("edge " + x.id() + " needs from and to");
        }
        for (String a : x.from()) {
            requireMember(x, a, members);
        }
        for (String a : x.to()) {
            requireMember(x, a, members);
        }
        if (x.fallbackAgentId() != null) {
            requireMember(x, x.fallbackAgentId(), members);
        }
        ActivationPolicy p = x.activation();
        if (p.kind() == ActivationPolicy.Kind.K_OF_N && (p.k() < 1 || p.k() > x.from().size())) {
            throw MobiusException.invalid("edge " + x.id() + " k must be in 1.." + x.from().size());
        }
        if (p.kind() == ActivationPolicy.Kind.BATCH && p.batchSize() < 1 && p.window() == null) {
            throw MobiusException.invalid("edge " + x.id() + " batch needs batchSize or window");
        }
    }

    private static void requireMember(TeamEdge x, String a, Set<String> members) {
        if (!members.contains(a)) {
            throw MobiusException.invalid("edge " + x.id() + " references non-member " + a);
        }
    }

    private static TeamEdge copy(TeamEdge x, ActivationPolicy p, boolean async, List<String> transforms) {
        return new TeamEdge(x.id(), x.from(), x.to(), x.payloadSchema(), transforms, p, async, x.timeout(),
                x.allowPartial(), x.fallbackAgentId());
    }

    private static void replace(List<TeamEdge> edges, String id, java.util.function.UnaryOperator<TeamEdge> f) {
        for (int i = 0; i < edges.size(); i++) {
            if (edges.get(i).id().equals(id)) {
                edges.set(i, f.apply(edges.get(i)));
                return;
            }
        }
        throw MobiusException.invalid("unknown edge " + id);
    }

    private static void replaceMember(List<TeamMember> members, String id, java.util.function.UnaryOperator<TeamMember> f) {
        for (int i = 0; i < members.size(); i++) {
            if (members.get(i).agentId().equals(id)) {
                members.set(i, f.apply(members.get(i)));
                return;
            }
        }
        throw MobiusException.invalid("unknown member " + id);
    }
}
