package ai.mobiuslab.evolution;

import java.util.Map;

/**
 * HELD_OUT comparison of the run baseline vs the agent's current active genome (aggregates only), with the
 * lineage's held-out check count and whether evolution produced new KEEPs since an earlier check.
 */
public record FinalComparison(String goalId, String agentId, String baselineGenomeId, String currentGenomeId,
                              double baselineHeldOut, double currentHeldOut, Map<String, Double> baselineByCategory,
                              Map<String, Double> currentByCategory, int heldOutChecks,
                              boolean reusedAfterEvolution) {

    /** Copy with updated accountability fields; scores unchanged. */
    public FinalComparison withAccounting(int heldOutChecks, boolean reusedAfterEvolution) {
        return new FinalComparison(goalId, agentId, baselineGenomeId, currentGenomeId, baselineHeldOut,
                currentHeldOut, baselineByCategory, currentByCategory, heldOutChecks, reusedAfterEvolution);
    }
}
