package ai.mobiuslab.evolution;

import ai.mobiuslab.common.MobiusException;

/** Parameters for one evolution run of an agent lineage against a locked goal. */
public record EvolutionRequest(String goalId, String projectId, String agentId, String objectiveId, String boardId,
                               int maxGenerations, int editBudget, double budgetDecay, double maxCostMultiplier,
                               double categoryRegressionTolerance) {

    /** Validates ids and fills defaults for unset numeric fields. */
    public EvolutionRequest {
        if (goalId == null || goalId.isBlank() || agentId == null || agentId.isBlank()) {
            throw MobiusException.invalid("goalId and agentId are required");
        }
        maxGenerations = maxGenerations <= 0 ? 5 : maxGenerations;
        editBudget = editBudget <= 0 ? 3 : editBudget;
        budgetDecay = budgetDecay <= 0 || budgetDecay > 1 ? 0.7 : budgetDecay;
        maxCostMultiplier = maxCostMultiplier <= 0 ? 2.0 : maxCostMultiplier;
        categoryRegressionTolerance = categoryRegressionTolerance <= 0 ? 0.05 : categoryRegressionTolerance;
    }

    /** Returns a copy bound to the given objective. */
    public EvolutionRequest withObjective(String objective) {
        return new EvolutionRequest(goalId, projectId, agentId, objective, boardId, maxGenerations, editBudget,
                budgetDecay, maxCostMultiplier, categoryRegressionTolerance);
    }
}
