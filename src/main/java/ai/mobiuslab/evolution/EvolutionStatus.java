package ai.mobiuslab.evolution;

import java.time.Instant;

/** Snapshot of an evolution run. */
public record EvolutionStatus(String runId, String goalId, String projectId, String agentId, String objectiveId,
                              String lineageId, RunStatus status, int generation, String baselineGenomeId,
                              EvolutionRequest config, String message, Instant createdAt, Instant updatedAt) {

    /** Returns a copy with new status, generation and message. */
    public EvolutionStatus with(RunStatus s, int gen, String msg) {
        return new EvolutionStatus(runId, goalId, projectId, agentId, objectiveId, lineageId, s, gen, baselineGenomeId,
                config, msg, createdAt, Instant.now());
    }

    /** Returns a copy with the baseline genome set. */
    public EvolutionStatus withBaseline(String genomeId) {
        return new EvolutionStatus(runId, goalId, projectId, agentId, objectiveId, lineageId, status, generation,
                genomeId, config, message, createdAt, Instant.now());
    }
}
