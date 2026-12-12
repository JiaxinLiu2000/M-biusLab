package ai.mobiuslab.tasks;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** A question escalated to the user, with optional choices and its answer once given. */
public record UserDecision(String id, String boardId, String requestedBy, String question, List<String> options,
                           Map<String, Object> context, DecisionStatus status, String answer, Instant answeredAt,
                           Instant createdAt) {
}
