package ai.mobiuslab.evolution;

import java.util.List;

/** Runs the reflect, mutate, critic, safety, evaluate, gate loop for agent lineages. */
public interface EvolutionEngine {

    /** Starts (or returns the RUNNING) run for (goal, agent, objective); returns the run id. */
    String start(EvolutionRequest req);

    /** Requests a cooperative stop. */
    void stop(String runId);

    /** Current run snapshot. */
    EvolutionStatus status(String runId);

    /** HELD_OUT comparison of the latest run baseline vs the current active genome. */
    FinalComparison finalComparison(String goalId, String agentId);

    /** Decision evidence chain for a goal, newest first. */
    List<EvolutionDecision> decisions(String goalId);

    /** Evolution trees of a goal. */
    EvolutionTree tree(String goalId);
}
