package ai.mobiuslab.training;

import ai.mobiuslab.common.Json;
import ai.mobiuslab.runtime.AgentInvocation;
import ai.mobiuslab.safety.rules.RuleSet;
import ai.mobiuslab.safety.rules.RuleSetLoader;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/** Secret redaction (safety secret rules) and sealed-run detection for exported traces; thread-safe. */
public final class TraceSanitizer {

    /** Replacement for redacted secrets. */
    public static final String REDACTED = "[REDACTED]";
    private static final Pattern PEM_BLOCK = Pattern.compile(
            "-----BEGIN [A-Z ]*PRIVATE KEY-----.*?(-----END [A-Z ]*PRIVATE KEY-----|$)", Pattern.DOTALL);

    private final List<Pattern> secrets;

    /** Sanitizer over the given secret rules. */
    public TraceSanitizer(List<RuleSet.PatternRule> secretRules) {
        this.secrets = secretRules == null ? List.of()
                : secretRules.stream().filter(Objects::nonNull).map(RuleSet.PatternRule::compiled).toList();
    }

    /** Sanitizer over the built-in {@code safety/default-rules.yml} secret rules. */
    public static TraceSanitizer defaults() {
        return new TraceSanitizer(RuleSetLoader.loadDefault().secretRules());
    }

    /** Replaces every secret-pattern match with {@link #REDACTED}. */
    public String redact(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String out = PEM_BLOCK.matcher(text).replaceAll(REDACTED);
        for (Pattern p : secrets) {
            out = p.matcher(out).replaceAll(REDACTED);
        }
        return out;
    }

    /** True when stored run JSON is the sealed placeholder or still carries the sealed input key. */
    public static boolean sealed(String json) {
        if (json == null || json.isBlank()) {
            return false;
        }
        try {
            JsonNode n = Json.tree(json);
            return n.path("sealed").asBoolean(false) || n.path(AgentInvocation.SEALED_KEY).asBoolean(false);
        } catch (RuntimeException e) {
            return json.contains(AgentInvocation.SEALED_KEY);
        }
    }
}
