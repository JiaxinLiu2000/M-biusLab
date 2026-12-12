package ai.mobiuslab.api;

import ai.mobiuslab.agent.AgentRecord;
import ai.mobiuslab.agent.AgentRepository;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.device.DeviceInfo;
import ai.mobiuslab.device.DeviceRegistry;
import ai.mobiuslab.genome.Access;
import ai.mobiuslab.genome.Genome;
import ai.mobiuslab.genome.GenomeService;
import ai.mobiuslab.genome.PermissionSet;
import ai.mobiuslab.lab.LabRegistry;
import ai.mobiuslab.lab.LabTool;
import ai.mobiuslab.master.MasterStore;
import ai.mobiuslab.master.Project;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.MonitorEvent;
import ai.mobiuslab.topology.AgentMessage;
import ai.mobiuslab.topology.AgentMessageStore;
import ai.mobiuslab.topology.TeamEdge;
import ai.mobiuslab.topology.TeamTopology;
import ai.mobiuslab.topology.TopologyService;
import ai.mobiuslab.visual.IconAsset;
import ai.mobiuslab.visual.IconService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Project canvas aggregation: agents, hierarchy and topology edges, resources, permissions and recent messages. */
@RestController
@RequestMapping("/api/canvas")
public class CanvasController {

    private static final int RECENT_MESSAGES = 50;
    private static final Duration MESSAGE_WINDOW = Duration.ofDays(7);
    private static final List<String[]> MEMORY_STORES = List.of(
            new String[]{"memory:obsidian", "Obsidian vault", "software:knowledge-vault"},
            new String[]{"memory:qdrant", "Qdrant vector index", "software:vector-db"},
            new String[]{"memory:episodic", "Episodic log", "software:database"});

    private final MasterStore projects;
    private final AgentRepository agents;
    private final GenomeService genomes;
    private final TopologyService topology;
    private final LabRegistry labs;
    private final AgentMessageStore messages;
    private final MonitorBus bus;
    private final ObjectProvider<DeviceRegistry> devices;
    private final ObjectProvider<IconService> icons;

    /** Creates the controller; devices and icons are optional. */
    public CanvasController(MasterStore projects, AgentRepository agents, GenomeService genomes, TopologyService topology,
                            LabRegistry labs, AgentMessageStore messages, MonitorBus bus,
                            ObjectProvider<DeviceRegistry> devices, ObjectProvider<IconService> icons) {
        this.projects = projects;
        this.agents = agents;
        this.genomes = genomes;
        this.topology = topology;
        this.labs = labs;
        this.messages = messages;
        this.bus = bus;
        this.devices = devices;
        this.icons = icons;
    }

    /** Full canvas of a project. */
    @GetMapping("/{projectId}")
    public Map<String, Object> canvas(@PathVariable String projectId) {
        Project p = projects.project(projectId);
        if (p == null) {
            throw MobiusException.notFound("project", projectId);
        }
        String masterId = p.masterAgentId() != null ? p.masterAgentId() : "master-" + projectId;
        List<AgentRecord> team = agents.list().stream()
                .filter(a -> masterId.equals(a.id()) || masterId.equals(a.parentAgentId())).toList();
        List<MonitorEvent> recent = bus.recent(2000);

        List<Map<String, Object>> agentNodes = new ArrayList<>();
        List<Map<String, Object>> edges = new ArrayList<>();
        List<Map<String, Object>> permissions = new ArrayList<>();
        for (AgentRecord a : team) {
            Map<String, Object> n = new LinkedHashMap<>();
            n.put("id", a.id());
            n.put("role", a.role());
            n.put("kind", a.kind());
            n.put("lifecycle", a.lifecycle());
            n.put("status", AgentController.status(recent, a.id()));
            n.put("iconId", iconId("agent", a.id(), "MASTER".equals(a.kind()) ? "agent:master" : "agent:sub"));
            n.put("parentAgentId", a.parentAgentId());
            agentNodes.add(n);
            if (a.parentAgentId() != null) {
                edges.add(edge("hier:" + a.parentAgentId() + "->" + a.id(), "HIERARCHY", List.of(a.parentAgentId()),
                        List.of(a.id()), null, false));
            }
            Genome g = AgentController.activeOrNull(genomes, a.id());
            if (g != null) {
                permissions.addAll(permissionEdges(a.id(), g.permissions()));
            }
            permissions.add(perm(a.id(), "workspace:" + a.id(), "READ_WRITE"));
        }
        TeamTopology topo = activeTopology(p.teamId() != null ? p.teamId() : projectId);
        if (topo != null) {
            for (TeamEdge e : topo.edges()) {
                edges.add(edge(e.id(), "TOPOLOGY", e.from(), e.to(), e.activation(), e.async()));
            }
        }

        List<Map<String, Object>> resources = new ArrayList<>();
        for (LabTool t : labs.list()) {
            Map<String, Object> r = resource(t.id(), "LAB_TOOL", t.id(), iconId("lab", t.id(), labIconHint(t.id())));
            r.put("description", t.description());
            resources.add(r);
        }
        DeviceRegistry reg = devices == null ? null : devices.getIfAvailable();
        if (reg != null) {
            for (DeviceInfo d : reg.list()) {
                Map<String, Object> r = resource("device:" + d.id(), "DEVICE", d.name(),
                        d.iconId() != null ? d.iconId() : iconId("device", d.id(), d.kind() == null ? "hardware" : d.kind().toLowerCase() + ":" + d.driver()));
                r.put("deviceKind", d.kind());
                r.put("status", d.status());
                resources.add(r);
                for (String agentId : d.grantedAgentIds()) {
                    if (team.stream().anyMatch(a -> a.id().equals(agentId))) {
                        permissions.add(perm(agentId, "device:" + d.id(), "USE"));
                    }
                }
            }
        }
        for (String[] m : MEMORY_STORES) {
            resources.add(resource(m[0], "MEMORY", m[1], iconId("memory", m[0], m[2])));
        }
        resources.add(resource("workspace:shared", "WORKSPACE", "Shared workspace", iconId("workspace", "shared", "software:folder")));
        resources.add(resource("workspace:project", "WORKSPACE", "Project folder", iconId("workspace", "project:" + projectId, "software:folder")));
        for (AgentRecord a : team) {
            resources.add(resource("workspace:" + a.id(), "WORKSPACE", "Workspace of " + a.role(),
                    iconId("workspace", a.id(), "software:folder")));
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("projectId", projectId);
        out.put("agents", agentNodes);
        out.put("edges", edges);
        out.put("resources", resources);
        out.put("permissions", permissions);
        out.put("recentMessages", recentMessages(team));
        return out;
    }

    /** Permission edges from a genome: memory scopes, lab/tool grants, shared workspace and project folder. */
    static List<Map<String, Object>> permissionEdges(String agentId, PermissionSet ps) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (ps == null) {
            return out;
        }
        ps.memory().forEach((scope, access) -> {
            if (access != Access.NONE) {
                out.add(perm(agentId, "memory-scope:" + scope, access.name()));
            }
        });
        ps.labs().forEach(t -> out.add(perm(agentId, t, "USE")));
        ps.tools().forEach(t -> out.add("project-read".equals(t)
                ? perm(agentId, "workspace:project", "READ") : perm(agentId, t, "USE")));
        if (ps.sharedWorkspace() != Access.NONE) {
            out.add(perm(agentId, "workspace:shared", ps.sharedWorkspace().name()));
        }
        return out;
    }

    private List<AgentMessage> recentMessages(List<AgentRecord> team) {
        Instant since = Instant.now().minus(MESSAGE_WINDOW);
        Map<String, AgentMessage> byId = new LinkedHashMap<>();
        for (AgentRecord a : team) {
            try {
                for (AgentMessage m : messages.inbox(a.id(), since, 500)) {
                    byId.putIfAbsent(m.messageId(), m);
                }
            } catch (RuntimeException ignored) {
                // one unreadable inbox must not break the canvas
            }
        }
        List<AgentMessage> all = new ArrayList<>(byId.values());
        all.sort(Comparator.comparing(AgentMessage::createdAt));
        return all.subList(Math.max(0, all.size() - RECENT_MESSAGES), all.size());
    }

    private TeamTopology activeTopology(String teamId) {
        try {
            return topology.active(teamId);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private String iconId(String type, String id, String hint) {
        IconAsset a = AgentController.icon(icons, type, id, hint);
        return a == null ? null : a.iconId();
    }

    /** Icon kind hint for a lab tool id (built-ins map to their software presets). */
    static String labIconHint(String toolId) {
        if (toolId.startsWith("device:")) {
            return "hardware:serial-device";
        }
        return switch (toolId) {
            case "python-runner" -> "software:python";
            case "dataset-store" -> "software:database";
            default -> "software:terminal";
        };
    }

    private static Map<String, Object> edge(String id, String type, List<String> from, List<String> to, Object activation,
                                            boolean async) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("type", type);
        m.put("from", from);
        m.put("to", to);
        m.put("activation", activation);
        m.put("async", async);
        return m;
    }

    private static Map<String, Object> resource(String id, String type, String name, String iconId) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("type", type);
        m.put("name", name);
        m.put("iconId", iconId);
        return m;
    }

    private static Map<String, Object> perm(String agentId, String resourceId, String access) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("agentId", agentId);
        m.put("resourceId", resourceId);
        m.put("access", access);
        return m;
    }
}
