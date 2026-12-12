package ai.mobiuslab.safety.referee;

import java.util.List;

/** Per-task feedback (TRAIN only). */
public record TaskFeedback(String taskId, double score, List<String> failedCriteria) {
}
