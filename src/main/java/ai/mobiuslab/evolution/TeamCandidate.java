package ai.mobiuslab.evolution;

import java.time.Instant;
import java.util.List;

/** One proposed team edit set, its candidate topology version and (for master params) the master self-edit genome. */
public record TeamCandidate(String id, String runId, int generation, String parentTopologyId, String candidateTopologyId,
                            String masterGenomeId, List<TeamEdit> edits, int editBudget, String editsHash,
                            CandidateStatus status, Instant createdAt) {

    /** Returns a copy with another status, candidate topology and master genome. */
    public TeamCandidate with(CandidateStatus s, String topologyId, String genomeId) {
        return new TeamCandidate(id, runId, generation, parentTopologyId, topologyId, genomeId, edits, editBudget,
                editsHash, s, createdAt);
    }
}
