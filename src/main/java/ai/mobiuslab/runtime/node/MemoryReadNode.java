package ai.mobiuslab.runtime.node;

import ai.mobiuslab.genome.NodeGene;
import ai.mobiuslab.genome.NodeKind;
import ai.mobiuslab.memory.MemoryHit;
import ai.mobiuslab.memory.MemoryQuery;
import ai.mobiuslab.memory.MemoryScope;
import ai.mobiuslab.memory.MemoryService;
import ai.mobiuslab.runtime.Node;
import ai.mobiuslab.runtime.NodeContext;
import ai.mobiuslab.runtime.NodeOutput;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MEMORY_READ: searches memory with text = input[config.queryKey|"query"] (or config.text; with
 * config.queryFromInput=true and no such key, the joined string values of the input); scopes, groups, kinds and
 * limit from config. Output {outputKey|"memories": [{id,title,body,scope,score}]}; with config.compact=true the
 * output is one Markdown line per hit ("- [KIND] title (note id): excerpt", "(none)" when empty) and search failures
 * degrade to "(unavailable)" so retrieval never blocks the agent.
 */
@Component
public class MemoryReadNode implements Node {

    private final MemoryService memory;

    public MemoryReadNode(MemoryService memory) {
        this.memory = memory;
    }

    /** {@inheritDoc} */
    @Override
    public NodeKind kind() {
        return NodeKind.MEMORY_READ;
    }

    /** {@inheritDoc} */
    @Override
    public NodeOutput execute(NodeContext ctx, NodeGene gene, Map<String, Object> input) {
        Object q = input.get(Cfg.str(gene.config(), "queryKey", "query"));
        String text = q != null ? String.valueOf(q) : Cfg.str(gene.config(), "text", "");
        if (q == null && Boolean.parseBoolean(Cfg.str(gene.config(), "queryFromInput", "false"))) {
            // sealed (held-out) inputs must never reach monitor payloads: the memory search event logs the query
            text = ctx.invocation() != null && ctx.invocation().sealed() ? roleQuery(ctx) : queryFrom(input);
        }
        boolean compact = Boolean.parseBoolean(Cfg.str(gene.config(), "compact", "false"));
        String outputKey = Cfg.str(gene.config(), "outputKey", "memories");
        List<String> scopeNames = Cfg.strings(gene.config(), "scopes");
        List<MemoryScope> scopes = scopeNames.isEmpty() ? List.of(MemoryScope.PRIVATE, MemoryScope.GROUP, MemoryScope.PUBLIC)
                : scopeNames.stream().map(MemoryScope::valueOf).toList();
        MemoryQuery query = new MemoryQuery(text, scopes, Cfg.strings(gene.config(), "groupIds"),
                Cfg.strings(gene.config(), "kinds"), Cfg.num(gene.config(), "limit", 5), false);
        Map<String, Object> values = new LinkedHashMap<>(input);
        if (compact) {
            values.put(outputKey, compactSearch(ctx.agentId(), query, Cfg.num(gene.config(), "excerpt", 240)));
            return NodeOutput.of(values);
        }
        List<MemoryHit> hits = memory.search(ctx.agentId(), query);
        List<Map<String, Object>> out = hits.stream().map(h -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", h.note().id());
            m.put("title", h.note().title());
            m.put("body", h.note().body());
            m.put("scope", h.note().scope().name());
            m.put("score", h.score());
            return m;
        }).toList();
        values.put(outputKey, out);
        return NodeOutput.of(values);
    }

    private String compactSearch(String agentId, MemoryQuery query, int excerpt) {
        List<MemoryHit> hits;
        try {
            hits = memory.search(agentId, query);
        } catch (RuntimeException e) {
            return "(unavailable)";
        }
        if (hits.isEmpty()) {
            return "(none)";
        }
        StringBuilder sb = new StringBuilder();
        for (MemoryHit h : hits) {
            String body = h.note().body() == null ? "" : h.note().body().replaceAll("\\s+", " ").strip();
            if (body.length() > excerpt) {
                body = body.substring(0, excerpt) + "...";
            }
            sb.append("- [").append(h.note().kind()).append("] ").append(h.note().title()).append(" (")
                    .append(h.note().id()).append("): ").append(body).append('\n');
        }
        return sb.toString().strip();
    }

    /** Joins the string values of the input (task text, question, ...) into a search query. */
    private static String queryFrom(Map<String, Object> input) {
        StringBuilder sb = new StringBuilder();
        input.values().forEach(v -> {
            if (v instanceof CharSequence s && !s.isEmpty()) {
                sb.append(sb.isEmpty() ? "" : " ").append(s);
            }
        });
        String s = sb.toString();
        return s.length() > 2000 ? s.substring(0, 2000) : s;
    }

    /** Input-free query (role + description) used for sealed runs. */
    private static String roleQuery(NodeContext ctx) {
        String role = ctx.genome() == null || ctx.genome().role() == null ? "" : ctx.genome().role();
        String desc = ctx.genome() == null || ctx.genome().description() == null ? "" : ctx.genome().description();
        String s = (role + " " + desc).strip();
        return s.length() > 2000 ? s.substring(0, 2000) : s;
    }
}
