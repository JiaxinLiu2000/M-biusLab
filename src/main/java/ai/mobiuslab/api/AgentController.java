package ai.mobiuslab.api;

import ai.mobiuslab.agent.AgentRecord;
import ai.mobiuslab.agent.AgentRepository;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.genome.Genome;
import ai.mobiuslab.genome.GenomeService;
import ai.mobiuslab.genome.NodeGene;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.MonitorEvent;
import ai.mobiuslab.monitor.MonitorStats;
import ai.mobiuslab.visual.IconAsset;
import ai.mobiuslab.visual.IconService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Agent detail aggregation for the UI: record, active genome, lineage, per-node live stats and icon. */
@RestController
@RequestMapping("/api/agents")
public class AgentController {

    private static final int RECENT_EVENTS = 2000;

    private final AgentRepository agents;
    private final GenomeService genomes;
    private final MonitorBus bus;
    private final ObjectProvider<IconService> icons;

    /** Creates the controller; the icon service is optional. */
    public AgentController(AgentRepository agents, GenomeService genomes, MonitorBus bus, ObjectProvider<IconService> icons) {
        this.agents = agents;
        this.genomes = genomes;
        this.bus = bus;
        this.icons = icons;
    }

    /** Agent record, active genome, lineage summary, per-node stats and icon. */
    @GetMapping("/{id}")
    public Map<String, Object> agent(@PathVariable String id) {
        AgentRecord rec = agents.find(id).orElseThrow(() -> MobiusException.notFound("agent", id));
        Genome g = activeOrNull(genomes, id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("agent", rec);
        out.put("status", status(bus.recent(RECENT_EVENTS), id));
        out.put("icon", icon(icons, "agent", id, "MASTER".equals(rec.kind()) ? "agent:master" : "agent:sub"));
        if (g != null) {
            Map<String, Object> genome = new LinkedHashMap<>();
            genome.put("id", g.id());
            genome.put("generation", g.generation());
            genome.put("role", g.role());
            genome.put("description", g.description());
            genome.put("nodes", g.nodes());
            genome.put("edges", g.edges());
            genome.put("models", g.models());
            genome.put("permissions", g.permissions());
            genome.put("trigger", g.trigger());
            genome.put("memory", g.memory());
            genome.put("workspace", g.workspace());
            genome.put("params", g.params());
            out.put("genome", genome);
            out.put("nodeStats", nodeStats(bus.stats(), id, g));
        } else {
            out.put("genome", null);
            out.put("nodeStats", List.of());
        }
        out.put("lineage", lineage(genomes.history(id)));
        return out;
    }

    /** Full genome history of the agent ordered by generation. */
    @GetMapping("/{id}/genomes")
    public List<Genome> genomes(@PathVariable String id) {
        agents.find(id).orElseThrow(() -> MobiusException.notFound("agent", id));
        return genomes.history(id);
    }

    /** Per-node stats keyed by {@code agentId/geneId}: calls/min, total, failures, average latency. */
    static List<Map<String, Object>> nodeStats(MonitorStats stats, String agentId, Genome g) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (NodeGene n : g.nodes()) {
            MonitorStats.Snapshot s = stats == null ? null : stats.get(agentId + "/" + n.geneId());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("geneId", n.geneId());
            m.put("kind", n.kind());
            m.put("callsPerMinute", s == null ? 0 : s.callsLastMinute());
            m.put("total", s == null ? 0 : s.total());
            m.put("failures", s == null ? 0 : s.failures());
            m.put("avgLatencyMs", s == null ? 0.0 : s.avgLatencyMs());
            out.add(m);
        }
        return out;
    }

    private static List<Map<String, Object>> lineage(List<Genome> history) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Genome h : history) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", h.id());
            m.put("parentId", h.parentId());
            m.put("generation", h.generation());
            m.put("state", h.state());
            m.put("lineageId", h.lineageId());
            out.add(m);
        }
        return out;
    }

    /** Active genome or null when the agent has none. */
    static Genome activeOrNull(GenomeService genomes, String agentId) {
        try {
            return genomes.active(agentId);
        } catch (MobiusException e) {
            return null;
        }
    }

    /** RUNNING when the agent's latest span event is an open start, FAILED when it failed, else IDLE. */
    static String status(List<MonitorEvent> recent, String agentId) {
        int open = 0;
        String last = "IDLE";
        for (MonitorEvent e : recent) {
            if (!agentId.equals(e.agentId())) {
                continue;
            }
            if (e.type() == EventType.TASK_START) {
                open++;
            } else if (e.type() == EventType.TASK_END) {
                open = Math.max(0, open - 1);
                last = "IDLE";
            } else if (e.type() == EventType.TASK_FAIL) {
                open = Math.max(0, open - 1);
                last = "FAILED";
            }
        }
        return open > 0 ? "RUNNING" : last;
    }

    /** Icon for an entity, or null when no icon service is deployed. */
    static IconAsset icon(ObjectProvider<IconService> icons, String type, String id, String hint) {
        IconService s = icons == null ? null : icons.getIfAvailable();
        if (s == null) {
            return null;
        }
        try {
            return s.iconFor(type, id, hint);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
