package ai.mobiuslab.evolution;

import ai.mobiuslab.common.MobiusException;

/** Parameters of a team-level evolution run (projectId defaults to teamId; it identifies the master for SET_MASTER_PARAM). */
public record TeamEvolutionRequest(String goalId, String projectId, String teamId, String entryAgentId, String boardId,
                                   int maxGenerations, int editBudget, double budgetDecay) {

    /** Validates ids; numeric defaults are filled by {@link EvolutionRequest}. */
    public TeamEvolutionRequest {
        if (goalId == null || goalId.isBlank() || teamId == null || teamId.isBlank()
                || entryAgentId == null || entryAgentId.isBlank()) {
            throw MobiusException.invalid("goalId, teamId and entryAgentId are required");
        }
        projectId = projectId == null || projectId.isBlank() ? teamId : projectId;
    }

    /** Equivalent individual-evolution config (agentId {@code team:<teamId>}) used for gate settings and run rows. */
    public EvolutionRequest toEvolutionRequest(String objectiveId) {
        return new EvolutionRequest(goalId, projectId, TeamEvolutionEngine.agentKey(teamId), objectiveId, boardId,
                maxGenerations, editBudget, budgetDecay, 0, 0);
    }
}
