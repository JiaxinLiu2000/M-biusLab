package ai.mobiuslab.evolution;

import java.time.Instant;
import java.util.Map;

/** Evidence-chain row: why a candidate was kept or rolled back. */
public record EvolutionDecision(String id, String candidateId, String goalId, String runId, double parentScore,
                                double candidateScore, Map<String, Double> parentByCategory,
                                Map<String, Double> candidateByCategory, Double costRatio, Verdict decision,
                                String reason, String criteriaVersion, String advisoryId, Instant createdAt) {

    /** Gate verdict. */
    public enum Verdict { KEEP, ROLLBACK }
}
