package ai.mobiuslab.llm;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A chat-completion request routed through the gateway.
 *
 * @param callerModule  module / node id making the call (for traffic accounting), e.g. "master.planner"
 * @param agentId       owning agent id, nullable for platform-level calls
 * @param modelId       model id / alias accepted by the local Claude CLI; null = gateway default for the caller
 * @param messages      stable prefix first, most volatile content last (prefix-cache friendly)
 * @param maxTokens     output budget incl. reasoning tokens; null = gateway default (>= 1024)
 * @param temperature   nullable
 * @param extraBody     model options merged over the catalog defaults, e.g. {@code reasoning.effort}
 * @param promptKey     prompt-library key used to build the messages, nullable
 * @param promptVersion prompt-library version, nullable
 * @param timeout       nullable; gateway default when null
 */
public record ChatRequest(
        String callerModule,
        String agentId,
        String modelId,
        List<ChatMessage> messages,
        Integer maxTokens,
        Double temperature,
        Map<String, Object> extraBody,
        String promptKey,
        Integer promptVersion,
        Duration timeout) {

    /** Output budget for reasoning roles (planner, council, evolution reflect/mutate) with thinking on. */
    public static final int REASONING_MAX_TOKENS = 8192;

    public ChatRequest {
        Objects.requireNonNull(callerModule, "callerModule");
        Objects.requireNonNull(messages, "messages");
        messages = List.copyOf(messages);
        extraBody = extraBody == null ? Map.of() : Map.copyOf(extraBody);
    }

    /** Minimal request with gateway defaults. */
    public static ChatRequest of(String callerModule, String agentId, List<ChatMessage> messages) {
        return new ChatRequest(callerModule, agentId, null, messages, null, null, null, null, null, null);
    }

    /** Copy with a specific model. */
    public ChatRequest withModel(String model) {
        return new ChatRequest(callerModule, agentId, model, messages, maxTokens, temperature, extraBody, promptKey, promptVersion, timeout);
    }

    /** Copy with a specific output budget (incl. reasoning tokens). */
    public ChatRequest withMaxTokens(int tokens) {
        return new ChatRequest(callerModule, agentId, modelId, messages, tokens, temperature, extraBody, promptKey, promptVersion, timeout);
    }

    /** Copy with reasoning on or off: on asks the CLI for high effort, off for low effort. */
    public ChatRequest withThinking(boolean enabled) {
        return withReasoning("thinking", enabled);
    }

    /**
     * Copy with an explicit CLI effort level ("low", "medium", "high", "xhigh", "max"); it wins over
     * {@link #withThinking(boolean)}. Null or blank leaves the request unchanged.
     */
    public ChatRequest withEffort(String effort) {
        return effort == null || effort.isBlank()
                ? this : withReasoning("effort", effort.strip().toLowerCase(java.util.Locale.ROOT));
    }

    private ChatRequest withReasoning(String key, Object value) {
        java.util.Map<String, Object> reasoning = new java.util.LinkedHashMap<>();
        if (extraBody.get("reasoning") instanceof Map<?, ?> m) {
            m.forEach((k, v) -> reasoning.put(String.valueOf(k), v));
        }
        reasoning.put(key, value);
        java.util.Map<String, Object> body = new java.util.LinkedHashMap<>(extraBody);
        body.put("reasoning", reasoning);
        return new ChatRequest(callerModule, agentId, modelId, messages, maxTokens, temperature, body, promptKey, promptVersion, timeout);
    }

    /** Copy with prompt provenance. */
    public ChatRequest withPrompt(String key, Integer version) {
        return new ChatRequest(callerModule, agentId, modelId, messages, maxTokens, temperature, extraBody, key, version, timeout);
    }

    /** Copy with extra messages appended (used for structured-output repair turns). */
    public ChatRequest appending(List<ChatMessage> more) {
        List<ChatMessage> all = new java.util.ArrayList<>(messages);
        all.addAll(more);
        return new ChatRequest(callerModule, agentId, modelId, all, maxTokens, temperature, extraBody, promptKey, promptVersion, timeout);
    }
}
