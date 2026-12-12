package ai.mobiuslab.llm;

import java.util.Map;

/** Result of a Decision decision request; answers keyed by the caller's question ids. */
public record DecisionResult(String model, Map<String, DecisionAnswer> answers, TokenUsage usage, long latencyMs,
                        double costUsd, String requestId) {

    /** Answer for one question id; throws if missing. */
    public DecisionAnswer answer(String questionId) {
        DecisionAnswer a = answers.get(questionId);
        if (a == null) {
            throw new IllegalStateException("Decision answer missing for question " + questionId);
        }
        return a;
    }
}
