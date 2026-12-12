package ai.mobiuslab.llm;

import ai.mobiuslab.common.Backoff;
import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.Ids;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.common.MobiusProperties;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.SourceKind;
import ai.mobiuslab.monitor.Span;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Default {@link LlmGateway}: every call goes to the local Claude CLI ({@link ClaudeCliClient}) — chat through
 * the chat path, typed questions through {@link DecisionClient}. Adds backoff retries of transient failures,
 * circuit breakers, an idempotent result cache, the structured-output repair loop, usage accounting and
 * monitor reporting for every call.
 */
@Service
public class DefaultLlmGateway implements LlmGateway {

    private static final Logger log = LoggerFactory.getLogger(DefaultLlmGateway.class);

    private final ClaudeCliClient claude;
    private final DecisionClient decisions;
    private final ModelRegistry models;
    private final UsageMeter usage;
    private final MonitorBus monitor;
    private final LlmProperties props;
    private final Backoff chatBackoff;
    private final Backoff decisionBackoff;
    private final CircuitBreaker chatBreaker;
    private final CircuitBreaker decisionBreaker;
    private final Cache<String, ChatResult> resultCache;
    private final Map<String, JsonSchema> schemas = new ConcurrentHashMap<>();
    private final JsonSchemaFactory schemaFactory = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012);
    private volatile ai.mobiuslab.safety.incident.HaltGuard haltGuard;

    /** Injects the project-halt guard (lazy proxy: avoids a bean cycle); calls by halted project agents are refused. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setHaltGuard(@org.springframework.context.annotation.Lazy ai.mobiuslab.safety.incident.HaltGuard guard) {
        this.haltGuard = guard;
    }

    /** Wires the gateway. */
    public DefaultLlmGateway(ClaudeCliClient claude, DecisionClient decisions, ModelRegistry models, UsageMeter usage,
                             MonitorBus monitor, MobiusProperties mobius, LlmProperties props) {
        this.claude = claude;
        this.decisions = decisions;
        this.models = models;
        this.usage = usage;
        this.monitor = monitor;
        this.props = props;
        int attempts = mobius == null || mobius.claude() == null || mobius.claude().maxRetries() < 1
                ? 4 : mobius.claude().maxRetries();
        this.chatBackoff = new Backoff(attempts, props.backoffBase(), props.backoffCap());
        this.decisionBackoff = new Backoff(attempts, props.backoffBase(), props.backoffCap());
        CircuitBreakerConfig cfg = CircuitBreakerConfig.custom()
                .slidingWindowSize(20)
                .minimumNumberOfCalls(10)
                .failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofSeconds(30))
                .recordException(e -> !(e instanceof MobiusException s) || s.retryable())
                .build();
        this.chatBreaker = CircuitBreaker.of("claude-chat", cfg);
        this.decisionBreaker = CircuitBreaker.of("claude-decision", cfg);
        this.resultCache = Caffeine.newBuilder()
                .expireAfterWrite(props.resultCacheTtl())
                .maximumSize(props.resultCacheSize())
                .build();
    }

    @Override
    public ChatResult chat(ChatRequest request) {
        return execute(request, null);
    }

    @Override
    public <T> T chatStructured(ChatRequest request, String jsonSchema, Class<T> type) {
        JsonSchema schema = schemas.computeIfAbsent(jsonSchema, s -> {
            try {
                return schemaFactory.getSchema(s);
            } catch (RuntimeException e) {
                throw MobiusException.invalid("invalid JSON schema for " + type.getSimpleName() + ": " + e.getMessage());
            }
        });
        String model = resolveModel(request);
        ChatRequest base = request.withModel(model);
        List<ChatMessage> repairs = new ArrayList<>();
        int maxAttempts = 1 + props.structuredRetries();
        String lastErrors = "";
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            ChatResult result = execute(base.appending(repairs), jsonSchema);
            String content = result.content();
            List<String> errors = new ArrayList<>();
            T value = null;
            try {
                JsonNode node = Json.mapper().readTree(extractJson(content));
                if (node == null || node.isMissingNode()) {
                    errors.add("reply contains no JSON value");
                } else {
                    for (ValidationMessage m : schema.validate(node)) {
                        errors.add(m.getMessage());
                    }
                    if (errors.isEmpty()) {
                        value = Json.mapper().treeToValue(node, type);
                    }
                }
            } catch (JsonProcessingException | IllegalArgumentException e) {
                errors.add("not valid JSON for " + type.getSimpleName() + ": " + (e instanceof JsonProcessingException j
                        ? j.getOriginalMessage() : e.getMessage()));
            }
            if (errors.isEmpty()) {
                return value;
            }
            lastErrors = String.join("; ", errors);
            log.warn("structured output from {} for {} invalid (attempt {}/{}): {}", model, request.callerModule(),
                    attempt, maxAttempts, lastErrors);
            reportDecision(request, model, "structured output invalid (attempt " + attempt + ")", lastErrors);
            repairs.add(ChatMessage.assistant(content));
            repairs.add(ChatMessage.user("Your previous reply was not valid. Fix these problems and reply with only "
                    + "the corrected JSON:\n- " + String.join("\n- ", errors)));
        }
        throw new MobiusException(ErrorCode.LLM_BAD_OUTPUT, "structured output for " + type.getSimpleName() + " from "
                + model + " still invalid after " + maxAttempts + " attempts: " + lastErrors);
    }

    /** Extracts the JSON payload: strips ``` fences and surrounding prose. */
    static String extractJson(String content) {
        String s = content == null ? "" : content.strip();
        int fence = s.indexOf("```");
        if (fence >= 0) {
            int start = s.indexOf('\n', fence);
            int end = s.indexOf("```", fence + 3);
            if (start >= 0 && end > start) {
                s = s.substring(start + 1, end).strip();
            }
        }
        if (!s.isEmpty() && s.charAt(0) != '{' && s.charAt(0) != '[') {
            int obj = s.indexOf('{');
            int arr = s.indexOf('[');
            int i = obj < 0 ? arr : (arr < 0 ? obj : Math.min(obj, arr));
            if (i >= 0) {
                char close = s.charAt(i) == '{' ? '}' : ']';
                int j = s.lastIndexOf(close);
                if (j > i) {
                    s = s.substring(i, j + 1);
                }
            }
        }
        return s;
    }

    private String resolveModel(ChatRequest request) {
        return request.modelId() == null || request.modelId().isBlank()
                ? models.defaultFor(ModelRegistry.DEFAULT_ROLE) : request.modelId();
    }

    private ChatResult execute(ChatRequest request, String jsonSchema) {
        ai.mobiuslab.safety.incident.HaltGuard guard = haltGuard;
        if (guard != null) {
            guard.checkLlm(request.agentId());
        }
        String model = resolveModel(request);
        if (!claude.configured()) {
            throw new MobiusException(ErrorCode.LLM_UNAVAILABLE,
                    "local Claude CLI not found; install Claude Code or set mobius.claude.cli-path");
        }
        String cacheKey = request.temperature() != null && request.temperature() == 0.0
                ? Json.sha256(Map.of("request", request.withModel(model), "schema", jsonSchema == null ? "" : jsonSchema))
                : null;
        if (cacheKey != null) {
            ChatResult hit = resultCache.getIfPresent(cacheKey);
            if (hit != null) {
                monitor.emit(ai.mobiuslab.monitor.MonitorEvent.of(SourceKind.LLM, request.callerModule(), request.agentId(),
                        EventType.LLM_CALL, "result cache hit " + model).withTarget(model)
                        .withPayload(Json.write(Map.of("model", model, "resultCache", true))));
                return hit;
            }
        }
        int maxTokens = request.maxTokens() == null ? props.defaultMaxTokens() : request.maxTokens();
        String callId = Ids.newId("llm");
        long start = System.nanoTime();
        try (Span span = monitor.start(SourceKind.LLM, request.callerModule(), request.agentId(), "chat " + model)) {
            try {
                ClaudeCliClient.Reply reply = chatBackoff.call("claude " + model,
                        () -> guarded(chatBreaker, () -> completeWithLengthRetry(model, request, maxTokens, jsonSchema)));
                long latency = (System.nanoTime() - start) / 1_000_000;
                double cost = cost(model, reply.usage(), reply.costUsd());
                ChatResult result = new ChatResult(reply.content(), reply.reasoning(), reply.finishReason(),
                        reply.usage(), model, latency, cost, reply.requestId());
                usage.record(callRecord(callId, model, request.callerModule(),
                        request.agentId(), request.promptKey(), request.promptVersion(), reply.usage(), latency, cost,
                        "OK", null, reply.requestId()));
                span.event(EventType.LLM_CALL, model, "chat " + model + " " + reply.usage().promptTokens() + "+"
                        + reply.usage().completionTokens() + " tok", Json.write(payload(callId, model, request.promptKey(),
                        request.promptVersion(), reply.usage(), cost, latency, reply.finishReason(), reply.requestId())));
                span.ok(reply.finishReason());
                if (cacheKey != null) {
                    resultCache.put(cacheKey, result);
                }
                return result;
            } catch (RuntimeException e) {
                long latency = (System.nanoTime() - start) / 1_000_000;
                usage.record(callRecord(callId, model, request.callerModule(),
                        request.agentId(), request.promptKey(), request.promptVersion(), TokenUsage.ZERO, latency, 0,
                        "FAIL", e.getMessage(), null));
                span.fail(e);
                throw e;
            }
        }
    }

    /** The CLI's own list-price accounting, falling back to the catalog estimate when it reports nothing. */
    private double cost(String model, TokenUsage u, double reported) {
        return reported > 0 ? reported : models.cost(model, u);
    }

    private ClaudeCliClient.Reply completeWithLengthRetry(String model, ChatRequest r, int maxTokens, String jsonSchema) {
        Map<String, Object> extra = models.requestBody(model, r.extraBody());
        ClaudeCliClient.Reply reply = claude.complete(model, r.messages(), maxTokens, r.temperature(), extra,
                jsonSchema, r.timeout());
        if (reply.content().isBlank() && "length".equals(reply.finishReason())) {
            log.warn("{} returned empty content with finish reason length at a budget of {} tokens; retrying with {}",
                    model, maxTokens, maxTokens * 2);
            ClaudeCliClient.Reply second = claude.complete(model, r.messages(), maxTokens * 2, r.temperature(), extra,
                    jsonSchema, r.timeout());
            TokenUsage u = new TokenUsage(reply.usage().promptTokens() + second.usage().promptTokens(),
                    reply.usage().cachedTokens() + second.usage().cachedTokens(),
                    reply.usage().completionTokens() + second.usage().completionTokens());
            return new ClaudeCliClient.Reply(second.content(), second.reasoning(), second.finishReason(), u,
                    second.requestId(), reply.costUsd() + second.costUsd());
        }
        return reply;
    }

    @Override
    public DecisionResult decide(DecisionRequest request) {
        ai.mobiuslab.safety.incident.HaltGuard guard = haltGuard;
        if (guard != null) {
            guard.checkLlm(request.agentId());
        }
        if (!decisions.configured()) {
            throw new MobiusException(ErrorCode.LLM_UNAVAILABLE,
                    "local Claude CLI not found; install Claude Code or set mobius.claude.cli-path");
        }
        String model = request.modelId() == null || request.modelId().isBlank()
                ? DecisionClient.DEFAULT_MODEL : request.modelId();
        String callId = Ids.newId("dec");
        long start = System.nanoTime();
        try (Span span = monitor.start(SourceKind.LLM, request.callerModule(), request.agentId(),
                "decide " + request.questions().size() + " questions")) {
            try {
                DecisionClient.Reply reply = decisionBackoff.call("decision " + model, () -> guarded(decisionBreaker,
                        () -> decisions.decide(model, request.state(), request.questions())));
                long latency = (System.nanoTime() - start) / 1_000_000;
                double cost = cost(model, reply.usage(), reply.costUsd());
                DecisionResult result = new DecisionResult(reply.model() == null ? model : reply.model(), reply.answers(),
                        reply.usage(), latency, cost, reply.requestId());
                usage.record(callRecord(callId, model, request.callerModule(),
                        request.agentId(), null, null, reply.usage(), latency, cost, "OK", null, reply.requestId()));
                Map<String, Object> p = payload(callId, model, null, null, reply.usage(), cost, latency, null, reply.requestId());
                p.put("answers", reply.answers());
                span.event(EventType.DECISION, model, "decide " + reply.answers().keySet(), Json.write(p));
                span.ok("answered " + reply.answers().size());
                return result;
            } catch (RuntimeException e) {
                long latency = (System.nanoTime() - start) / 1_000_000;
                usage.record(callRecord(callId, model, request.callerModule(),
                        request.agentId(), null, null, TokenUsage.ZERO, latency, 0, "FAIL", e.getMessage(), null));
                span.fail(e);
                throw e;
            }
        }
    }

    private static <T> T guarded(CircuitBreaker breaker, Supplier<T> call) {
        try {
            return breaker.executeSupplier(call);
        } catch (CallNotPermittedException e) {
            throw new MobiusException(ErrorCode.LLM_UNAVAILABLE, "circuit breaker '" + breaker.getName() + "' is open", e);
        }
    }

    private void reportDecision(ChatRequest r, String model, String summary, String detail) {
        monitor.emit(ai.mobiuslab.monitor.MonitorEvent.of(SourceKind.LLM, r.callerModule(), r.agentId(), EventType.LOG, summary)
                .withTarget(model).withMetrics("FAIL", 0, 0).withPayload(Json.write(Map.of("errors", detail))));
    }

    private static Map<String, Object> payload(String callId, String model, String promptKey, Integer promptVersion,
                                               TokenUsage u, double cost, long latency, String finish, String requestId) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("callId", callId);
        p.put("model", model);
        p.put("promptKey", promptKey);
        p.put("promptVersion", promptVersion);
        p.put("promptTokens", u.promptTokens());
        p.put("cachedTokens", u.cachedTokens());
        p.put("completionTokens", u.completionTokens());
        p.put("cacheHitRatio", u.cacheHitRatio());
        p.put("costUsd", cost);
        p.put("latencyMs", latency);
        p.put("finishReason", finish);
        p.put("requestId", requestId);
        return p;
    }

    private static LlmCallRepository.CallRecord callRecord(String callId, String model,
                                                           String module, String agentId, String promptKey,
                                                           Integer promptVersion, TokenUsage u, long latency,
                                                           double cost, String status, String error, String requestId) {
        return new LlmCallRepository.CallRecord(callId, Instant.now(), ModelRegistry.Provider.CLAUDE_LOCAL.name(), model,
                module, agentId, promptKey, promptVersion, u, latency, cost, status, error, requestId);
    }
}
