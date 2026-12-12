package ai.mobiuslab.topology;

import ai.mobiuslab.common.Actor;

import java.util.Map;

/** Shared per-team progress board where asynchronous results land. */
public interface ProgressBoard {

    /** Upserts one entry. */
    void put(String teamId, String key, Object value, Actor actor);

    /** All entries of a team keyed by entry key. */
    Map<String, Object> all(String teamId);
}
