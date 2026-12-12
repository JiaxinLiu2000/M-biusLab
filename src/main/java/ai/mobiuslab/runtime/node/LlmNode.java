package ai.mobiuslab.runtime.node;

import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.genome.EdgeGene;
import ai.mobiuslab.genome.Genome;
import ai.mobiuslab.genome.NodeGene;
import ai.mobiuslab.genome.NodeKind;
import ai.mobiuslab.llm.ChatMessage;
import ai.mobiuslab.llm.ChatRequest;
import ai.mobiuslab.llm.ChatResult;
import ai.mobiuslab.llm.LlmGateway;
import ai.mobiuslab.prompt.PromptLibrary;
import ai.mobiuslab.runtime.Node;
import ai.mobiuslab.runtime.NodeContext;
import ai.mobiuslab.runtime.NodeOutput;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * LLM: renders the gene's prompt (pinned or latest version) with input + config.vars and calls the gateway;
 * defaults {@code role}, {@code description} (from the genome), {@code skills} ("(none)", filled by an upstream
 * compact MEMORY_READ) and {@code input} (canonical JSON of the node input minus config.inputExclude keys) are
 * provided unless the input or config.vars set them. Inside a team pipeline the topology carries the original task
 * as {@code _input}: {@code input} then renders {@code {"task": <_input>, "upstream": {<agentId>: output, ...}}}
 * (just the task when nothing else arrived) and the task's top-level fields are also exposed as variables (upstream
 * keys win on clashes). With config.jsonSchema the structured reply map is the
 * output; else when the genome declares params.outputSchema and this is the last LLM node before OUTPUT the reply is
 * validated against it via chatStructured; else {outputKey|text: content} plus the fields of a JSON-object reply.
 */
@Component
public class LlmNode implements Node {

    private final PromptLibrary prompts;
    private final LlmGateway llm;

    public LlmNode(PromptLibrary prompts, LlmGateway llm) {
        this.prompts = prompts;
        this.llm = llm;
    }

    /** {@inheritDoc} */
    @Override
    public NodeKind kind() {
        return NodeKind.LLM;
    }

    /** {@inheritDoc} */
    @Override
    @SuppressWarnings("unchecked")
    public NodeOutput execute(NodeContext ctx, NodeGene gene, Map<String, Object> input) {
        if (gene.promptKey() == null) {
            throw MobiusException.invalid("LLM node " + gene.geneId() + " has no promptKey");
        }
        int version = gene.promptVersion() != null ? gene.promptVersion() : prompts.latest(gene.promptKey()).version();
        Map<String, Object> vars = new HashMap<>();
        vars.put("role", ctx.genome().role() == null ? "" : ctx.genome().role());
        vars.put("description", ctx.genome().description() == null ? "" : ctx.genome().description());
        vars.put("skills", "(none)");
        Map<String, Object> view = inputView(input);
        List<String> exclude = Cfg.strings(gene.config(), "inputExclude");
        if (exclude.isEmpty()) {
            vars.put("input", Json.write(view));
        } else {
            Map<String, Object> shown = new LinkedHashMap<>(view);
            exclude.forEach(shown::remove);
            vars.put("input", Json.write(shown));
        }
        if (input.get(ROOT_INPUT_KEY) instanceof Map<?, ?> task) {
            task.forEach((k, v) -> vars.put(String.valueOf(k), v));
        }
        vars.putAll(input);
        vars.putAll(Cfg.map(gene.config(), "vars"));
        List<ChatMessage> messages = prompts.render(gene.promptKey(), version, vars);
        String model = ctx.genome().models() == null ? null : ctx.genome().models().chatModelFor(gene.geneId());
        Object maxTokens = gene.config().get("maxTokens");
        Object temperature = gene.config().get("temperature");
        Duration timeout = ctx.deadline() == null ? null : Duration.between(Instant.now(), ctx.deadline());
        ChatRequest req = new ChatRequest(ctx.agentId() + "/" + gene.geneId(), ctx.agentId(), model, messages,
                maxTokens instanceof Number n ? n.intValue() : null,
                temperature instanceof Number t ? t.doubleValue() : null, null, gene.promptKey(), version,
                timeout != null && !timeout.isNegative() ? timeout : null)
                .withThinking(Boolean.TRUE.equals(gene.config().get("thinking")))
                .withEffort(gene.config().get("effort") instanceof String e ? e : null);
        Object schema = gene.config().get("jsonSchema");
        if (schema != null) {
            String schemaJson = schema instanceof String s ? s : Json.write(schema);
            Map<String, Object> out = llm.chatStructured(req, schemaJson, Map.class);
            return NodeOutput.of(new LinkedHashMap<>(out));
        }
        Object contract = ctx.genome().params().get("outputSchema");
        if (contract != null && isLastLlmBeforeOutput(ctx.genome(), gene.geneId())) {
            String schemaJson = contract instanceof String s ? s : Json.write(contract);
            Map<String, Object> fields = llm.chatStructured(req, schemaJson, Map.class);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put(Cfg.str(gene.config(), "outputKey", "text"), Json.write(fields));
            out.putAll(fields);
            return NodeOutput.of(out);
        }
        ChatResult r = llm.chat(req);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(Cfg.str(gene.config(), "outputKey", "text"), r.content());
        mergeJsonObject(r.content(), out);
        return new NodeOutput(out, r.costUsd());
    }

    /** Topology payload key holding the trace's original task input (see DefaultTopologyEngine.ROOT_INPUT_KEY). */
    static final String ROOT_INPUT_KEY = "_input";

    /** The node input as shown to the model: the task plus upstream outputs when a root input is present. */
    static Map<String, Object> inputView(Map<String, Object> input) {
        if (!(input.get(ROOT_INPUT_KEY) instanceof Map<?, ?> task)) {
            return input;
        }
        Map<String, Object> upstream = new LinkedHashMap<>(input);
        upstream.remove(ROOT_INPUT_KEY);
        if (upstream.isEmpty()) {
            return (Map<String, Object>) task;
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("task", task);
        view.put("upstream", upstream);
        return view;
    }

    /** True when an OUTPUT node is reachable from the gene and no other LLM node lies downstream of it. */
    static boolean isLastLlmBeforeOutput(Genome genome, String geneId) {
        Map<String, NodeKind> kinds = new HashMap<>();
        genome.nodes().forEach(n -> kinds.put(n.geneId(), n.kind()));
        Set<String> seen = new HashSet<>();
        Deque<String> todo = new ArrayDeque<>(List.of(geneId));
        boolean reachesOutput = false;
        while (!todo.isEmpty()) {
            String cur = todo.pop();
            for (EdgeGene e : genome.edges()) {
                if (!e.from().equals(cur) || !seen.add(e.to())) {
                    continue;
                }
                NodeKind k = kinds.get(e.to());
                if (k == NodeKind.LLM) {
                    return false;
                }
                if (k == NodeKind.OUTPUT) {
                    reachesOutput = true;
                }
                todo.push(e.to());
            }
        }
        return reachesOutput;
    }

    /** Adds the fields of a JSON-object reply (optionally fenced) without overwriting existing keys. */
    @SuppressWarnings("unchecked")
    static void mergeJsonObject(String content, Map<String, Object> out) {
        if (content == null) {
            return;
        }
        String s = content.strip();
        if (s.startsWith("```")) {
            int nl = s.indexOf('\n');
            int end = s.lastIndexOf("```");
            s = nl > 0 && end > nl ? s.substring(nl + 1, end).strip() : s;
        }
        if (!s.startsWith("{") || !s.endsWith("}")) {
            return;
        }
        try {
            Map<String, Object> parsed = Json.read(s, Map.class);
            parsed.forEach(out::putIfAbsent);
        } catch (RuntimeException ignored) {
            // not a JSON object: keep the plain text output only
        }
    }
}
