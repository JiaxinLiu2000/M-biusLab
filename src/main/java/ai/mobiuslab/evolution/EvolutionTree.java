package ai.mobiuslab.evolution;

import java.util.List;
import java.util.Map;

/** All lineages (one per run) of a goal, including discarded drafts. */
public record EvolutionTree(String goalId, List<Lineage> lineages) {

    /** One lineage = goalId:objectiveId:agentId. */
    public record Lineage(String lineageId, String runId, String agentId, String objectiveId, RunStatus status,
                          List<Node> nodes) {
    }

    /** One genome in the tree; scores are VALIDATION fitness per objective id. */
    public record Node(String genomeId, String parentId, int generation, String state,
                       Map<String, Double> scores, String decision, String editsSummary) {
    }
}
