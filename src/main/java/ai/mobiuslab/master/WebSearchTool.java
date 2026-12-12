package ai.mobiuslab.master;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.lab.ConcurrencyPolicy;
import ai.mobiuslab.lab.LabResult;
import ai.mobiuslab.lab.LabRequest;
import ai.mobiuslab.lab.LabTool;
import ai.mobiuslab.llm.ClaudeCliClient;
import ai.mobiuslab.memory.MemoryScope;
import ai.mobiuslab.memory.MemoryService;
import ai.mobiuslab.memory.MemoryWrite;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.safety.ActionKind;
import ai.mobiuslab.safety.ActionProposal;
import ai.mobiuslab.safety.SafetyGate;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;

/**
 * Built-in {@code web-search} lab tool: the local Claude CLI's own WebSearch tool, safety-gated, with every
 * result stored as a cited PUBLIC SOURCE note in the calling agent's memory.
 */
public final class WebSearchTool implements LabTool {

    /** Tool id. */
    public static final String ID = "web-search";
    /** Error code returned when the local Claude CLI is not installed. */
    public static final String UNAVAILABLE = "UNAVAILABLE";
    private static final int MAX_RESULTS = 10;
    /** Safety target of a search: the tool, not a host, since the CLI owns the connection. */
    static final String TARGET = "claude-cli://web-search";

    private final ObjectProvider<SafetyGate> safety;
    private final MemoryService memory;
    private final MonitorBus bus;
    private final ClaudeCliClient claude;
    private final String model;
    private final Duration timeout;
    private final int capChars;

    /** Creates the tool on the shared local CLI transport. */
    public WebSearchTool(ObjectProvider<SafetyGate> safety, MemoryService memory, MonitorBus bus,
                         ClaudeCliClient claude, String model, Duration timeout, int capChars) {
        this.safety = safety;
        this.memory = memory;
        this.bus = bus;
        this.claude = claude;
        this.model = model;
        this.timeout = timeout;
        this.capChars = capChars;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String description() {
        return "Web search through the local Claude CLI. Operation: search {query, count (1-10, default 5)}. Returns "
                + "results [{url, title, snippet}]; each result is saved to your memory as a PUBLIC SOURCE note citing "
                + "its URL. Returns error UNAVAILABLE when the local Claude CLI is not installed.";
    }

    @Override
    public ConcurrencyPolicy policy() {
        return new ConcurrencyPolicy(ConcurrencyPolicy.Kind.POOLED, 4);
    }

    @Override
    public LabResult invoke(LabRequest request) {
        long start = System.nanoTime();
        Map<String, Object> args = request.args() == null ? Map.of() : request.args();
        String op = request.operation() == null || request.operation().isBlank() ? "search" : request.operation();
        Object q = args.get("query");
        if (!"search".equals(op) || !(q instanceof String query) || query.isBlank()) {
            return fail(start, "web-search needs operation 'search' and a non-blank query");
        }
        if (!claude.configured()) {
            emit(request.agentId(), TARGET, "web-search unavailable: local Claude CLI not found");
            return fail(start, UNAVAILABLE + ": local Claude CLI not found");
        }
        int count = Math.max(1, Math.min(MAX_RESULTS, args.get("count") instanceof Number n ? n.intValue() : 5));
        String capped = MasterSupport.cap(query, 400);
        Actor actor = request.agentId() == null ? Actor.SYSTEM : Actor.agent(request.agentId());
        safety.getObject().require(ActionProposal.of(actor, ActionKind.NETWORK, TARGET,
                "web-search: " + capped, null));
        try {
            List<Map<String, Object>> results = new ArrayList<>();
            for (ClaudeCliClient.SearchHit hit : claude.webSearch(model, capped, count, timeout)) {
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("url", hit.url());
                r.put("title", hit.title());
                r.put("snippet", MasterSupport.cap(hit.snippet(), Math.min(capChars, 2000)));
                results.add(r);
                if (request.agentId() != null) {
                    memory.write(actor, request.agentId(), new MemoryWrite(MemoryScope.PUBLIC, null, "SOURCE",
                            MasterSupport.cap(hit.title(), 200),
                            MasterSupport.cap(hit.snippet() + "\n\nSource: " + hit.url(), 8000),
                            List.of("web", "search"), List.of(), hit.url(), 0.6));
                }
            }
            emit(request.agentId(), TARGET, "web-search " + results.size() + " results");
            return new LabResult(true, Map.of("query", query, "results", results), null, elapsed(start), null);
        } catch (RuntimeException e) {
            emit(request.agentId(), TARGET, "web-search failed: " + e.getMessage());
            return fail(start, "search failed: " + e.getMessage());
        }
    }

    private void emit(String agentId, String target, String summary) {
        MasterSupport.emit(bus, ID, agentId, EventType.TOOL_CALL, target, summary, null);
    }

    private static LabResult fail(long start, String error) {
        return new LabResult(false, Map.of(), null, elapsed(start), error);
    }

    private static long elapsed(long start) {
        return (System.nanoTime() - start) / 1_000_000;
    }
}
