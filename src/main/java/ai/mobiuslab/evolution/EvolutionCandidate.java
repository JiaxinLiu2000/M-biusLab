package ai.mobiuslab.evolution;

import java.time.Instant;
import java.util.List;

/** One proposed edit set and its resulting candidate genome. */
public record EvolutionCandidate(String id, String runId, int generation, String parentGenomeId,
                                 String candidateGenomeId, List<Edit> edits, int editBudget, String editsHash,
                                 CandidateStatus status, Instant createdAt) {

    /** Returns a copy with another status and candidate genome id. */
    public EvolutionCandidate with(CandidateStatus s, String genomeId) {
        return new EvolutionCandidate(id, runId, generation, parentGenomeId, genomeId, edits, editBudget, editsHash, s,
                createdAt);
    }
}
