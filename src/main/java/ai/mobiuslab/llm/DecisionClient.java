package ai.mobiuslab.llm;

import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.MobiusException;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Typed decision client: asks the local Claude CLI one fast, schema-constrained question batch about a
 * single state. Many independent questions share one call, and every answer comes back as a calibrated
 * probability (noul), a choice or a rubric level, never as prose.
 */
@Component
public class DecisionClient {

    /** Default model alias for decisions (the cheapest local model). */
    public static final String DEFAULT_MODEL = "haiku";

    private static final String SYSTEM = """
            You are a decision engine. You are given one state and a set of independent questions.
            Answer every question only from the state, independently of the others, and reply with JSON only.
            - noul: the calibrated probability (0..1) that the statement is true.
            - choice: exactly one of the listed option keys.
            - score: the index (0-based) of the matching rubric level.
            Always include a confidence in 0..1. Never add prose, explanations or extra keys.""";

    /** Parsed decision reply. */
    public record Reply(String model, Map<String, DecisionAnswer> answers, TokenUsage usage, String requestId,
                        double costUsd) {
    }

    private final ClaudeCliClient claude;
    private final Duration timeout;

    /** Creates the client on the shared local CLI transport. */
    @org.springframework.beans.factory.annotation.Autowired
    public DecisionClient(ClaudeCliClient claude, ai.mobiuslab.common.MobiusProperties mobius) {
        this(claude, mobius == null || mobius.claude() == null ? Duration.ofSeconds(90)
                : mobius.claude().decisionTimeout());
    }

    /** Creates the client with an explicit timeout (tests). */
    public DecisionClient(ClaudeCliClient claude, Duration timeout) {
        this.claude = claude;
        this.timeout = timeout == null ? Duration.ofSeconds(90) : timeout;
    }

    /** True when the local CLI is installed. */
    public boolean configured() {
        return claude != null && claude.configured();
    }

    /** Sends one decision request: every question is answered in the same call. */
    public Reply decide(String model, Object state, Map<String, DecisionQuestion> questions) {
        String user = "State:\n" + (state instanceof String s ? s : Json.write(state))
                + "\n\nQuestions:\n" + Json.write(wire(questions));
        ClaudeCliClient.Reply reply = claude.complete(model,
                List.of(ChatMessage.system(SYSTEM), ChatMessage.user(user)),
                1024, 0.0, Map.of("reasoning", Map.of("effort", "low")), schema(questions), timeout);
        return parse(reply, model, questions);
    }

    /** Question payload sent to the model: type, instructions and optional criteria per id. */
    static Map<String, Object> wire(Map<String, DecisionQuestion> questions) {
        Map<String, Object> qs = new LinkedHashMap<>();
        questions.forEach((id, q) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", q.type());
            m.put("instructions", q.instructions());
            Object criteria = criteria(q);
            if (criteria != null) {
                m.put("criteria", criteria);
            }
            qs.put(id, m);
        });
        return qs;
    }

    private static Object criteria(DecisionQuestion q) {
        return switch (q) {
            case DecisionQuestion.Noul n -> n.criteria();
            case DecisionQuestion.Choice c -> c.criteria();
            case DecisionQuestion.Score s -> s.criteria();
        };
    }

    /** JSON Schema that pins one typed answer object per question id. */
    static String schema(Map<String, DecisionQuestion> questions) {
        Map<String, Object> answers = new LinkedHashMap<>();
        List<String> ids = new ArrayList<>(questions.keySet());
        questions.forEach((id, q) -> answers.put(id, answerSchema(q)));
        Map<String, Object> root = Map.of(
                "type", "object",
                "properties", Map.of("answers", Map.of(
                        "type", "object",
                        "properties", answers,
                        "required", ids,
                        "additionalProperties", false)),
                "required", List.of("answers"),
                "additionalProperties", false);
        return Json.write(root);
    }

    private static Map<String, Object> answerSchema(DecisionQuestion q) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("type", Map.of("const", q.type()));
        props.put("confidence", Map.of("type", "number", "minimum", 0, "maximum", 1));
        List<String> required = new ArrayList<>(List.of("type", q.type(), "confidence"));
        switch (q) {
            case DecisionQuestion.Noul ignored ->
                    props.put("noul", Map.of("type", "number", "minimum", 0, "maximum", 1));
            case DecisionQuestion.Choice c ->
                    props.put("choice", Map.of("type", "string", "enum", List.copyOf(c.criteria().keySet())));
            case DecisionQuestion.Score s ->
                    props.put("score", Map.of("type", "integer", "minimum", 0, "maximum", s.criteria().size() - 1));
        }
        return Map.of("type", "object", "properties", props, "required", required, "additionalProperties", false);
    }

    /** Parses the model's answer envelope into typed answers. */
    static Reply parse(ClaudeCliClient.Reply reply, String model, Map<String, DecisionQuestion> questions) {
        JsonNode root;
        try {
            root = Json.tree(DefaultLlmGateway.extractJson(reply.content()));
        } catch (MobiusException e) {
            throw new MobiusException(ErrorCode.LLM_BAD_OUTPUT, "decision reply is not JSON", true, e);
        }
        Map<String, DecisionAnswer> answers = new LinkedHashMap<>();
        Iterator<Map.Entry<String, JsonNode>> it = root.path("answers").fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            answers.put(e.getKey(), answer(e.getValue()));
        }
        for (String id : questions.keySet()) {
            if (!answers.containsKey(id)) {
                throw new MobiusException(ErrorCode.LLM_BAD_OUTPUT, "decision answer missing for question " + id);
            }
        }
        return new Reply(model, answers, reply.usage(), reply.requestId(), reply.costUsd());
    }

    private static DecisionAnswer answer(JsonNode a) {
        String type = a.path("type").asText("");
        Map<String, Double> probs = null;
        if (a.has("probabilities")) {
            probs = new LinkedHashMap<>();
            Iterator<Map.Entry<String, JsonNode>> it = a.get("probabilities").fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> p = it.next();
                probs.put(p.getKey(), p.getValue().asDouble());
            }
        }
        Double confidence = num(a, "confidence");
        return switch (type) {
            case "noul" -> new DecisionAnswer(type, num(a, "noul"), null, null, probs, confidence);
            case "choice" -> new DecisionAnswer(type, null, a.path("choice").asText(null), null, probs, confidence);
            case "score" -> new DecisionAnswer(type, null, null, num(a, "score"), probs, confidence);
            default -> throw new MobiusException(ErrorCode.LLM_BAD_OUTPUT, "unknown decision answer type '" + type + "'");
        };
    }

    private static Double num(JsonNode a, String field) {
        JsonNode n = a.get(field);
        return n == null || !n.isNumber() ? null : n.asDouble();
    }
}
