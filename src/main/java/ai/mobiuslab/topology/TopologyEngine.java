package ai.mobiuslab.topology;

import java.util.Map;

/** Executes a team's active topology: routes completions along edges according to activation policies. */
public interface TopologyEngine {

    /** Loads the team's active topology and starts routing. */
    void start(String teamId);

    /** Stops routing and cancels pending timers for the team. */
    void stop(String teamId);

    /** Reports that an agent finished within a trace; fires matching outgoing edges. */
    void onAgentCompleted(String teamId, String agentId, String traceId, Map<String, Object> output);

    /** Snapshot of the team's progress board. */
    Map<String, Object> progress(String teamId);
}
