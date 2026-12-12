package ai.mobiuslab.safety.incident;

import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;

/** Side effects of incidents and halts on other modules (topology, triggers, evolution, conversation, decisions). */
public interface HaltActions {

    /** Posts a SYSTEM/SAFETY message into the project conversation (seen by the master inbox). */
    void notifyProject(String projectId, String text);

    /** Stops the topology engine of the project's team. */
    void stopTeam(String projectId);

    /** Starts the topology engine of the project's team. */
    void startTeam(String projectId);

    /** Unmounts the triggers of the given agents. */
    void unmountTriggers(List<String> agentIds);

    /** Re-mounts the triggers of the given agents from their active genomes. */
    void remountTriggers(List<String> agentIds);

    /** Requests a stop of every RUNNING evolution run (individual and team) of the project; returns their ids. */
    List<String> stopEvolution(String projectId);

    /** Restarts the given evolution runs (same request) and returns the new run ids. */
    List<String> restartEvolution(List<String> runIds);

    /** Opens a user decision on the project board; returns its id or null. */
    String openDecision(String projectId, String question, List<String> options, String incidentId);

    /** Records the user's answer on a decision; no-op when it is no longer OPEN. */
    void answerDecision(String decisionId, String answer);

    /** Waits (virtual thread) for the decision to be answered and passes the answer to {@code onAnswer}. */
    void watchDecision(String decisionId, Consumer<String> onAnswer);

    /**
     * Rolls back the latest genome activation of {@code agentIds} and the latest topology activation of the project's
     * team that happened within [from, to]; returns a human-readable note of what was rolled back (or that nothing was).
     */
    String rollbackLast(String projectId, List<String> agentIds, Instant from, Instant to);
}
