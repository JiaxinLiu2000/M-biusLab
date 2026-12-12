package ai.mobiuslab.safety.referee;

import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.llm.ChatMessage;
import ai.mobiuslab.llm.ChatRequest;
import ai.mobiuslab.llm.LlmGateway;
import ai.mobiuslab.llm.ModelRegistry;
import ai.mobiuslab.safety.review.SafetyPrompts;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Scores one criterion on one task output (0..1). PANEL uses 3 blind judge calls and takes the median. */
final class CriterionScorer {

    private static final Logger log = LoggerFactory.getLogger(CriterionScorer.class);
    static final int PANEL_SIZE = 3;
    private static final String JUDGE_SCHEMA = """
            {"$schema":"https://json-schema.org/draft/2020-12/schema","type":"object","required":["score"],
             "properties":{"score":{"type":"number","minimum":0,"maximum":1},"reason":{"type":"string"}}}""";

    /** Judge answer. */
    record Judgement(double score, String reason) {
    }

    /** Judge output budget; leaves room for any reasoning tokens before the JSON verdict. */
    static final int JUDGE_MAX_TOKENS = 2048;

    private final LlmGateway gateway;
    private final RefereeProperties props;
    private final List<String> defaultJudges;

    CriterionScorer(LlmGateway gateway, RefereeProperties props, ModelRegistry models) {
        this.gateway = gateway;
        this.props = props;
        this.defaultJudges = props.panelModels().isEmpty() ? defaultJudges(models) : props.panelModels();
    }

    /** Distinct models of the judge, referee and structured roles (repeats only when fewer exist). */
    static List<String> defaultJudges(ModelRegistry models) {
        if (models == null) {
            return List.of();
        }
        java.util.LinkedHashSet<String> ids = new java.util.LinkedHashSet<>();
        for (String role : List.of("judge", "referee", "structured")) {
            try {
                String id = models.defaultFor(role);
                ids.add(id);
            } catch (MobiusException e) {
                log.debug("no model for role {}", role);
            }
        }
        for (ModelRegistry.ModelInfo m : models.all()) {
            if (ids.size() >= PANEL_SIZE) {
                break;
            }
            ids.add(m.id());
        }
        return List.copyOf(ids);
    }

    /** Score in [0,1]. */
    double score(Criterion c, TaskCase task, Map<String, Object> output) {
        Map<String, Object> cfg = c.config();
        String field = str(cfg.get("field"), "answer");
        Object actual = output.get(field);
        return switch (c.kind()) {
            case EXACT -> {
                Object exp = expected(c, task, field);
                if (actual == null || exp == null) {
                    yield 0;
                }
                String a = String.valueOf(actual).trim();
                String e = String.valueOf(exp).trim();
                yield (bool(cfg.get("ignoreCase")) ? a.equalsIgnoreCase(e) : a.equals(e)) ? 1 : 0;
            }
            case REGEX -> {
                Object pat = cfg.get("pattern") != null ? cfg.get("pattern") : task.expected().get(str(cfg.get("expectedKey"), "pattern"));
                yield actual != null && pat != null && Pattern.compile(String.valueOf(pat), Pattern.DOTALL)
                        .matcher(String.valueOf(actual)).find() ? 1 : 0;
            }
            case NUMERIC_TOLERANCE -> {
                Double a = num(actual);
                Double e = num(expected(c, task, field));
                if (a == null || e == null) {
                    yield 0;
                }
                double tol = num(cfg.get("tolerance")) == null ? 1e-6 : num(cfg.get("tolerance"));
                double allowed = bool(cfg.get("relative")) ? tol * Math.abs(e) : tol;
                yield Math.abs(a - e) <= allowed ? 1 : 0;
            }
            case JSON_FIELD -> {
                String path = str(cfg.get("path"), field);
                JsonNode root = Json.mapper().valueToTree(output);
                JsonNode node = root;
                for (String part : path.split("\\.")) {
                    node = node == null ? null : node.get(part);
                }
                Object exp = cfg.containsKey("value") ? cfg.get("value") : task.expected().get(str(cfg.get("expectedKey"), path));
                yield node != null && !node.isMissingNode() && node.equals(Json.mapper().valueToTree(exp)) ? 1 : 0;
            }
            case CONTAINS_ALL -> {
                Object vals = cfg.get("values") != null ? cfg.get("values") : task.expected().get(str(cfg.get("expectedKey"), field));
                if (!(vals instanceof Collection<?> list) || list.isEmpty() || actual == null) {
                    yield 0;
                }
                boolean ic = bool(cfg.get("ignoreCase"));
                String text = ic ? String.valueOf(actual).toLowerCase(Locale.ROOT) : String.valueOf(actual);
                long hit = list.stream().map(String::valueOf)
                        .filter(v -> text.contains(ic ? v.toLowerCase(Locale.ROOT) : v)).count();
                yield (double) hit / list.size();
            }
            case PANEL -> panel(c, task, actual == null ? output : actual);
        };
    }

    /** Median of {@link #PANEL_SIZE} blind judge scores; failed judges are dropped (all failed = 0). */
    double panel(Criterion c, TaskCase task, Object answer) {
        String rubric = str(c.config().get("rubric"), "Does the answer correctly and completely solve the task?");
        List<String> models = c.config().get("models") instanceof List<?> l
                ? l.stream().map(String::valueOf).toList() : defaultJudges;
        String user = "Rubric:\n" + rubric + "\n\nTask input:\n" + Json.write(task.input())
                + (task.expected().isEmpty() ? "" : "\n\nReference answer data:\n" + Json.write(task.expected()))
                + "\n\nAnswer to judge:\n" + (answer instanceof String s ? s : Json.write(answer));
        List<Double> scores = new ArrayList<>(PANEL_SIZE);
        for (int i = 0; i < PANEL_SIZE; i++) {
            String model = models.isEmpty() ? null : models.get(i % models.size());
            ChatRequest req = new ChatRequest("referee.panel", null, model,
                    List.of(ChatMessage.system(SafetyPrompts.get("panel-judge")),
                            ChatMessage.user(user + "\n\nJudge index: " + (i + 1) + " of " + PANEL_SIZE)),
                    JUDGE_MAX_TOKENS, 0.0, null, null, null, props.judgeTimeout()).withThinking(false);
            try {
                Judgement j = gateway.chatStructured(req, JUDGE_SCHEMA, Judgement.class);
                scores.add(Math.max(0, Math.min(1, j.score())));
            } catch (MobiusException e) {
                log.warn("Panel judge {} failed for criterion {}: {}", i, c.id(), e.getMessage());
            }
        }
        return median(scores);
    }

    /** Median of a list (0 when empty). */
    static double median(List<Double> values) {
        if (values.isEmpty()) {
            return 0;
        }
        List<Double> s = new ArrayList<>(values);
        s.sort(Double::compare);
        int n = s.size();
        return n % 2 == 1 ? s.get(n / 2) : (s.get(n / 2 - 1) + s.get(n / 2)) / 2;
    }

    private static Object expected(Criterion c, TaskCase t, String field) {
        if (c.config().containsKey("value")) {
            return c.config().get("value");
        }
        return t.expected().get(str(c.config().get("expectedKey"), field));
    }

    private static String str(Object o, String def) {
        return o == null ? def : String.valueOf(o);
    }

    private static boolean bool(Object o) {
        return o instanceof Boolean b ? b : o != null && Boolean.parseBoolean(String.valueOf(o));
    }

    private static Double num(Object o) {
        if (o instanceof Number n) {
            return n.doubleValue();
        }
        if (o == null) {
            return null;
        }
        try {
            return Double.parseDouble(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
