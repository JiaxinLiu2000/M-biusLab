package ai.mobiuslab.evolution;

import ai.mobiuslab.topology.ActivationPolicy;
import ai.mobiuslab.topology.TeamEdge;

import java.util.List;

/** One atomic change to how a team collaborates (topology edges/members) or to the master's own params. */
public record TeamEdit(Op op, String edgeId, ActivationPolicy activation, Boolean async, TeamEdge edge,
                       List<String> transforms, String agentId, String groupId, String managerAgentId, String key,
                       Object value) {

    /** Team mutation operation. */
    public enum Op { SET_ACTIVATION, SET_ASYNC, ADD_EDGE, REMOVE_EDGE, SET_TRANSFORMS, SET_GROUP, SET_MANAGER, SET_MASTER_PARAM }

    /** Short human-readable description. */
    public String summary() {
        return switch (op == null ? Op.SET_MASTER_PARAM : op) {
            case SET_ACTIVATION -> "activation " + edgeId + " = " + (activation == null ? null : activation.kind());
            case SET_ASYNC -> "async " + edgeId + " = " + async;
            case ADD_EDGE -> "add edge " + (edge == null ? null : edge.id());
            case REMOVE_EDGE -> "remove edge " + edgeId;
            case SET_TRANSFORMS -> "transforms " + edgeId + " = " + transforms;
            case SET_GROUP -> "group " + agentId + " = " + groupId;
            case SET_MANAGER -> "manager " + agentId + " = " + managerAgentId;
            case SET_MASTER_PARAM -> "master param " + key + " = " + value;
        };
    }
}
