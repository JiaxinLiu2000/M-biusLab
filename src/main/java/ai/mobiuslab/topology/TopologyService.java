package ai.mobiuslab.topology;

import ai.mobiuslab.common.Actor;

import java.util.List;

/** Versioned storage of team topologies: every change is a new safety-reviewed version and can be rolled back. */
public interface TopologyService {

    /** Stores a new DRAFT version (requires TOPOLOGY_CHANGE approval). */
    TeamTopology save(TeamTopology draft, Actor actor, String reason);

    /** Makes a version ACTIVE; the previously active version becomes RETIRED. */
    void activate(String topologyId, Actor actor);

    /** Marks the active version ROLLED_BACK and re-activates its parent (or the previous version). */
    TeamTopology rollback(String teamId, Actor actor, String reason);

    /** Active topology of a team, or null. */
    TeamTopology active(String teamId);

    /** Versions of a team, newest first. */
    List<TeamTopology> history(String teamId);

    /** Any stored version by id (any state), or null. */
    TeamTopology get(String topologyId);

    /** Marks a DRAFT version ROLLED_BACK (rejected candidate); idempotent. */
    void discard(String topologyId, Actor actor, String reason);

    /** Builds (does not save) a star: master dispatches each sub-agent asynchronously; results land on the progress board. */
    TeamTopology defaultStar(String teamId, String masterAgentId, List<String> subAgentIds);
}
