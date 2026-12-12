package ai.mobiuslab.safety.referee;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Result of evaluating a genome on one split; {@code feedback} is non-empty only for TRAIN. */
public record EvaluationReport(String goalId, String genomeId, Split split, double overall, Map<String, Double> byCategory,
                               int tasks, int failures, double costUsd, Instant judgedAt, List<TaskFeedback> feedback) {
}
