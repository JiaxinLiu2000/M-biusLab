package ai.mobiuslab.e2e;

import ai.mobiuslab.common.Json;
import ai.mobiuslab.llm.ChatMessage;
import ai.mobiuslab.llm.ChatRequest;
import ai.mobiuslab.llm.ChatResult;
import ai.mobiuslab.llm.DecisionAnswer;
import ai.mobiuslab.llm.DecisionQuestion;
import ai.mobiuslab.llm.DecisionRequest;
import ai.mobiuslab.llm.DecisionResult;
import ai.mobiuslab.llm.LlmGateway;
import ai.mobiuslab.llm.TokenUsage;
import ai.mobiuslab.prompt.PromptLibrary;
import ai.mobiuslab.prompt.PromptSegment;
import ai.mobiuslab.prompt.PromptTemplate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;

/** Deterministic LlmGateway for the end-to-end test: scripted replies keyed by caller module / prompt key. */
public class ScriptedLlmGateway implements LlmGateway {

    /** Marker phrase the evolution edit adds to the sub-agent prompt. */
    public static final String MARKER = "GC-rich";
    /** System line appended by the scripted UPDATE_PROMPT edit. */
    public static final String GC_LINE = "GC-rich promoters: compute GC fraction of the sequence; GC fraction >= 0.5 suggests promoter.";

    private static final Logger log = LoggerFactory.getLogger(ScriptedLlmGateway.class);

    /** One recorded call. */
    public record Call(String kind, String callerModule, String promptKey) {
    }

    /** How sub-agent classification behaves; switched by the scripted team mutations (team E2E only). */
    public enum TeamMode { NORMAL, DEGRADED, ORACLE }

    private static final Pattern DNA = Pattern.compile("[ACGTacgt]{40,}");
    private static final Pattern DISPATCH_EDGE = Pattern.compile("\"id\"\\s*:\\s*\"(dispatch-[^\"]+)\"");
    private static final Pattern UPSTREAM_LABEL = Pattern.compile("\"label\"\\s*:\\s*\"(promoter|non_promoter)\"");

    private final ObjectProvider<PromptLibrary> prompts;
    private final List<Call> calls = new CopyOnWriteArrayList<>();
    private final Map<String, String> oracle = new ConcurrentHashMap<>();
    private final AtomicInteger teamProposals = new AtomicInteger();
    private volatile TeamMode teamMode = TeamMode.NORMAL;
    private volatile boolean teamScript;

    /** Creates the stub; the prompt library is resolved lazily to read the sub-agent prompt for mutations. */
    public ScriptedLlmGateway(ObjectProvider<PromptLibrary> prompts) {
        this.prompts = prompts;
    }

    /** Every call made so far. */
    public List<Call> calls() {
        return List.copyOf(calls);
    }

    /**
     * Enables the scripted team mutations: proposal 1 (activation + master param) switches classification to
     * DEGRADED (always wrong), proposal 2 (activation only) to ORACLE (labels looked up by sequence); later ones are empty.
     */
    public void scriptTeamEvolution(Map<String, String> labelsBySequence) {
        oracle.clear();
        labelsBySequence.forEach((k, v) -> oracle.put(k.toUpperCase(Locale.ROOT), v));
        teamScript = true;
    }

    /** Current classification mode. */
    public TeamMode teamMode() {
        return teamMode;
    }

    /** {@inheritDoc} */
    @Override
    public ChatResult chat(ChatRequest request) {
        calls.add(new Call("chat", request.callerModule(), request.promptKey()));
        String content;
        if ("agent.generic.task".equals(request.promptKey())) {
            content = Json.write(Map.of("label", classify(request)));
        } else if (teamScript && request.promptKey() != null && request.promptKey().startsWith("master.")) {
            // master as team entry: echo the task so the dispatched sub-agents can see the sequence
            content = "Scripted master reply. Task: " + lastUser(request);
        } else {
            content = "Understood. Scripted reply from " + request.callerModule() + ".";
        }
        log.debug("stub chat {} / {} -> {}", request.callerModule(), request.promptKey(), content);
        return new ChatResult(content, null, "stop", new TokenUsage(10, 0, 5), "stub", 1, 0.0, "stub");
    }

    /** {@inheritDoc} */
    @Override
    public <T> T chatStructured(ChatRequest request, String jsonSchema, Class<T> type) {
        calls.add(new Call("structured", request.callerModule(), request.promptKey()));
        Object reply = structured(request);
        log.debug("stub structured {} / {} -> {}", request.callerModule(), request.promptKey(), reply);
        return Json.read(Json.write(reply), type);
    }

    private Object structured(ChatRequest r) {
        String m = r.callerModule();
        String key = r.promptKey() == null ? "" : r.promptKey();
        if ("agent.generic.task".equals(key)) {
            return Map.of("label", classify(r));
        }
        if (m.equals("master.design") || key.equals("master.design.draft")) {
            return design();
        }
        if (m.equals("master.council") || key.equals("master.council.vote")) {
            return Map.of("vote", "APPROVE", "rationale", "scripted approval: proposal is consistent with the goal");
        }
        if (key.equals("evolution.team.mutate")) {
            return teamMutation(r);
        }
        if (m.equals("safety.llm-review")) {
            return Map.of("decision", "ALLOW", "risk", 0.1, "reasons", List.of("scripted review"));
        }
        if (m.equals("referee.panel")) {
            return Map.of("score", 0.5, "reason", "scripted judge");
        }
        if (key.equals("evolution.reflect")) {
            return Map.of("lessons", List.of("Always answering promoter ignores sequence composition."),
                    "hypotheses", List.of("GC content separates promoters from non-promoters."),
                    "expectedImprovement", 0.05);
        }
        if (key.equals("evolution.mutate")) {
            return mutation();
        }
        throw new IllegalStateException("ScriptedLlmGateway: unscripted structured call " + m + " / " + key);
    }

    private Map<String, Object> design() {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("goal", "Classify DNA sequences as promoter or non_promoter");
        d.put("approach", "A classifier agent labels sequences, a reviewer checks the labels");
        d.put("expectedResults", "Held-out accuracy above the always-promoter baseline");
        d.put("teamPlan", List.of(
                Map.of("role", "classifier", "description", "labels each sequence as promoter or non_promoter", "trigger", "ON_DEMAND"),
                Map.of("role", "reviewer", "description", "reviews classifier labels", "trigger", "ON_DEMAND")));
        d.put("criteria", Map.of("description", "exact label match", "noiseThreshold", 0.02,
                "criteria", List.of(Map.of("id", "label", "category", "accuracy", "kind", "EXACT",
                        "config", Map.of("field", "label"), "weight", 1.0))));
        d.put("tasks", List.of(Map.of("id", "x1", "split", "TRAIN", "category", "promoter",
                "input", Map.of("sequence", "ACGT"), "expected", Map.of("label", "promoter"))));
        return d;
    }

    private Map<String, Object> mutation() {
        PromptTemplate t = prompts.getObject().latest("agent.generic.task");
        boolean already = t.segments().stream().anyMatch(s -> s.text().contains(MARKER));
        if (already) {
            return Map.of("rationale", "no further prompt change", "edits",
                    List.of(Map.of("op", "SET_PARAM", "key", "note", "value", "steady")));
        }
        List<PromptSegment> segs = new ArrayList<>(t.segments());
        segs.add(new PromptSegment(ChatMessage.Role.SYSTEM, GC_LINE, 1));
        Map<String, Object> edit = new LinkedHashMap<>();
        edit.put("op", "UPDATE_PROMPT");
        edit.put("geneId", "llm");
        edit.put("segments", segs);
        return Map.of("rationale", "teach the classifier a general GC-content heuristic", "edits", List.of(edit));
    }

    private Map<String, Object> teamMutation(ChatRequest r) {
        String edge = null;
        for (ChatMessage msg : r.messages()) {
            Matcher mt = DISPATCH_EDGE.matcher(msg.content() == null ? "" : msg.content());
            if (mt.find()) {
                edge = mt.group(1);
                break;
            }
        }
        int n = teamScript && edge != null ? teamProposals.incrementAndGet() : 99;
        if (n == 1) {
            teamMode = TeamMode.DEGRADED;
            return Map.of("rationale", "scripted worse candidate: k-of-n dispatch plus council rule change", "edits", List.of(
                    Map.of("op", "SET_ACTIVATION", "edgeId", edge, "activation", Map.of("kind", "K_OF_N", "k", 1)),
                    // UNANIMOUS differs from the bootstrap default (MAJORITY); a no-op value would dedup to the active genome
                    Map.of("op", "SET_MASTER_PARAM", "key", "council.rule", "value", "UNANIMOUS")));
        }
        if (n == 2) {
            teamMode = TeamMode.ORACLE;
            return Map.of("rationale", "scripted better candidate: barrier dispatch", "edits", List.of(
                    Map.of("op", "SET_ACTIVATION", "edgeId", edge, "activation", Map.of("kind", "ALL"))));
        }
        if (n == 3) {
            // no-op master self-edit: MAJORITY is already the active council rule
            return Map.of("rationale", "scripted no-op master param", "edits", List.of(
                    Map.of("op", "SET_MASTER_PARAM", "key", "council.rule", "value", "MAJORITY")));
        }
        return Map.of("rationale", "no further team change", "edits", List.of());
    }

    private static String lastUser(ChatRequest r) {
        String last = "";
        for (ChatMessage m : r.messages()) {
            if (m.role() == ChatMessage.Role.USER && m.content() != null) {
                last = m.content();
            }
        }
        return last;
    }

    /** The scripted 'model': GC heuristic when the prompt carries the marker, else always promoter (team modes aside). */
    private String classify(ChatRequest r) {
        if (teamMode == TeamMode.DEGRADED) {
            return "unknown";
        }
        if (teamMode == TeamMode.ORACLE) {
            for (ChatMessage m : r.messages()) {
                Matcher mt = DNA.matcher(m.content() == null ? "" : m.content());
                while (mt.find()) {
                    String label = oracle.get(mt.group().toUpperCase(Locale.ROOT));
                    if (label != null) {
                        return label;
                    }
                }
            }
            // downstream reviewer: echo the upstream classifier label carried in the edge payload
            for (ChatMessage m : r.messages()) {
                Matcher lm = UPSTREAM_LABEL.matcher(m.content() == null ? "" : m.content());
                if (lm.find()) {
                    return lm.group(1);
                }
            }
        }
        boolean skilled = r.messages().stream().anyMatch(m -> m.content() != null && m.content().contains(MARKER));
        if (!skilled) {
            return "promoter";
        }
        String seq = "";
        for (ChatMessage m : r.messages()) {
            if (m.role() == ChatMessage.Role.USER && m.content() != null && m.content().strip().startsWith("{")) {
                try {
                    Object s = Json.read(m.content(), Map.class).get("sequence");
                    if (s != null) {
                        seq = String.valueOf(s);
                    }
                } catch (RuntimeException ignored) {
                    // not JSON
                }
            }
        }
        String u = seq.toUpperCase(Locale.ROOT);
        if (u.isEmpty()) {
            return "promoter";
        }
        long gc = u.chars().filter(c -> c == 'G' || c == 'C').count();
        return (double) gc / u.length() >= 0.5 ? "promoter" : "non_promoter";
    }

    /** {@inheritDoc} */
    @Override
    public DecisionResult decide(DecisionRequest request) {
        calls.add(new Call("decide", request.callerModule(), null));
        Map<String, DecisionAnswer> answers = new LinkedHashMap<>();
        request.questions().forEach((id, q) -> answers.put(id, switch (q) {
            case DecisionQuestion.Noul n -> new DecisionAnswer("noul", 0.05, null, null, null, 0.95);
            case DecisionQuestion.Choice c -> new DecisionAnswer("choice", null,
                    c.criteria().containsKey("progress") ? "progress" : c.criteria().keySet().iterator().next(),
                    null, null, 0.95);
            case DecisionQuestion.Score s -> new DecisionAnswer("score", null, null, 0.0, null, 0.95);
        }));
        return new DecisionResult("stub-decision", answers, TokenUsage.ZERO, 1, 0.0, "stub");
    }
}
