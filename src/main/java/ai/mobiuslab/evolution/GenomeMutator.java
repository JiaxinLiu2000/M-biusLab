package ai.mobiuslab.evolution;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.genome.EdgeGene;
import ai.mobiuslab.genome.Genome;
import ai.mobiuslab.genome.LifecycleState;
import ai.mobiuslab.genome.MemorySpec;
import ai.mobiuslab.genome.ModelAssignment;
import ai.mobiuslab.genome.ModuleCatalog;
import ai.mobiuslab.genome.NodeGene;
import ai.mobiuslab.genome.NodeKind;
import ai.mobiuslab.genome.ModuleDef;
import ai.mobiuslab.genome.PermissionSet;
import ai.mobiuslab.lab.AgentToolRegistrar;
import ai.mobiuslab.prompt.PromptLibrary;
import ai.mobiuslab.safety.ActionKind;
import ai.mobiuslab.safety.ActionProposal;
import ai.mobiuslab.safety.SafetyGate;
import ai.mobiuslab.workspace.WorkspaceArea;
import ai.mobiuslab.workspace.WorkspaceManager;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import ai.mobiuslab.prompt.PromptTemplate;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Applies {@link Edit}s to a parent genome, producing a new DRAFT child (prompt edits create new prompt versions). */
@Component
public class GenomeMutator {

    private final PromptLibrary prompts;
    private final ModuleCatalog modules;
    private final EvolutionProperties props;
    private final WorkspaceManager workspaces;
    private final ObjectProvider<SafetyGate> safety;
    private final ObjectProvider<AgentToolRegistrar> registrar;
    private static final Pattern MODULE_NAME = Pattern.compile("[a-z][a-z0-9_]{1,47}");
    private static final int MAX_SOURCE = 64_000;

    /** Constructor without code-module support (CREATE_CODE_MODULE edits fail validation). */
    public GenomeMutator(PromptLibrary prompts, ModuleCatalog modules, EvolutionProperties props) {
        this(prompts, modules, props, null, null, null);
    }

    /** Spring constructor; workspace, safety gate and tool registrar enable CREATE_CODE_MODULE. */
    @Autowired
    public GenomeMutator(PromptLibrary prompts, ModuleCatalog modules, EvolutionProperties props, WorkspaceManager workspaces,
                         ObjectProvider<SafetyGate> safety, ObjectProvider<AgentToolRegistrar> registrar) {
        this.prompts = prompts;
        this.modules = modules;
        this.props = props;
        this.workspaces = workspaces;
        this.safety = safety;
        this.registrar = registrar;
    }

    /** Applies edits in order; throws VALIDATION naming the failing edit index. */
    public Genome apply(Genome parent, List<Edit> edits, Actor actor) {
        List<NodeGene> nodes = new ArrayList<>(parent.nodes());
        List<EdgeGene> edges = new ArrayList<>(parent.edges());
        Map<String, Object> params = new HashMap<>(parent.params());
        ModelAssignment models = parent.models() == null ? new ModelAssignment(null, null, null) : parent.models();
        MemorySpec memory = parent.memory();
        PermissionSet perms = parent.permissions();
        List<String> reused = new ArrayList<>();
        for (int i = 0; i < edits.size(); i++) {
            Edit e = edits.get(i);
            try {
                if (e == null || e.op() == null) {
                    throw new IllegalArgumentException("missing op");
                }
                switch (e.op()) {
                    case UPDATE_PROMPT -> {
                        int idx = indexOf(nodes, e.geneId());
                        NodeGene n = nodes.get(idx);
                        if (n.promptKey() == null) {
                            throw new IllegalArgumentException("node has no prompt: " + e.geneId());
                        }
                        if (e.segments() == null || e.segments().isEmpty()) {
                            throw new IllegalArgumentException("segments required");
                        }
                        int base = n.promptVersion() != null ? n.promptVersion() : prompts.latest(n.promptKey()).version();
                        PromptTemplate t = prompts.propose(n.promptKey(), base, e.segments(), actor,
                                "evolution edit of " + parent.id());
                        nodes.set(idx, new NodeGene(n.geneId(), n.moduleId(), n.moduleVersion(), n.kind(), n.promptKey(),
                                t.version(), n.config()));
                    }
                    case SET_NODE_CONFIG -> {
                        int idx = indexOf(nodes, e.geneId());
                        NodeGene n = nodes.get(idx);
                        requireText(e.key(), "key");
                        Map<String, Object> cfg = new HashMap<>(n.config());
                        if (e.value() == null) {
                            cfg.remove(e.key());
                        } else {
                            cfg.put(e.key(), e.value());
                        }
                        nodes.set(idx, new NodeGene(n.geneId(), n.moduleId(), n.moduleVersion(), n.kind(), n.promptKey(),
                                n.promptVersion(), cfg));
                    }
                    case ADD_NODE -> {
                        NodeGene n = e.node();
                        if (n == null || n.geneId() == null || n.kind() == null) {
                            throw new IllegalArgumentException("node with geneId and kind required");
                        }
                        if (n.kind() == NodeKind.INPUT || n.kind() == NodeKind.OUTPUT) {
                            throw new IllegalArgumentException("cannot add INPUT/OUTPUT nodes");
                        }
                        insertAfter(nodes, edges, n, e.afterGeneId());
                    }
                    case REMOVE_NODE -> {
                        int idx = indexOf(nodes, e.geneId());
                        NodeKind kind = nodes.get(idx).kind();
                        if (kind == NodeKind.INPUT || kind == NodeKind.OUTPUT) {
                            throw new IllegalArgumentException(kind + " node is not removable");
                        }
                        nodes.remove(idx);
                        rewireAround(edges, e.geneId());
                    }
                    case CHANGE_MODEL -> {
                        requireText(e.model(), "model");
                        if (!props.allowedModels().isEmpty() && !props.allowedModels().contains(e.model())) {
                            throw new IllegalArgumentException("model not allowed: " + e.model());
                        }
                        if (e.geneId() == null) {
                            models = new ModelAssignment(e.model(), models.decisionModel(), models.perNode());
                        } else {
                            indexOf(nodes, e.geneId());
                            Map<String, String> per = new HashMap<>(models.perNode());
                            per.put(e.geneId(), e.model());
                            models = new ModelAssignment(models.chatModel(), models.decisionModel(), per);
                        }
                    }
                    case SET_PARAM -> {
                        requireText(e.key(), "key");
                        if (e.value() == null) {
                            params.remove(e.key());
                        } else {
                            params.put(e.key(), e.value());
                        }
                    }
                    case SET_MEMORY_BACKEND -> {
                        requireText(e.backend(), "backend");
                        memory = new MemorySpec(e.backend(), memory.groups(), memory.config());
                    }
                    case REUSE_MODULE -> {
                        requireText(e.moduleId(), "moduleId");
                        if (e.version() == null) {
                            throw new IllegalArgumentException("version required");
                        }
                        ai.mobiuslab.genome.ModuleDef def = modules.get(e.moduleId(), e.version());
                        String geneId = uniqueGeneId(nodes, "m-" + def.moduleId());
                        Object pk = def.config().get("promptKey");
                        Object pv = def.config().get("promptVersion");
                        NodeGene n = new NodeGene(geneId, def.moduleId(), def.version(), def.kind(),
                                pk == null ? null : pk.toString(), pv instanceof Number num ? num.intValue() : null,
                                def.config());
                        insertAfter(nodes, edges, n, e.afterGeneId());
                        // A reused LAB/TOOL module is useless without its tool, so the candidate grants it the same
                        // way CREATE_CODE_MODULE does; the tool itself was safety-reviewed when it was created.
                        Object reusedTool = def.config().get("toolId");
                        if (reusedTool instanceof String tid && !tid.isBlank()) {
                            Set<String> labs = new LinkedHashSet<>(perms == null ? Set.of() : perms.labs());
                            labs.add(tid);
                            perms = perms == null ? new PermissionSet(null, null, labs, null, false)
                                    : new PermissionSet(perms.memory(), perms.tools(), labs, perms.sharedWorkspace(), perms.network());
                        }
                        reused.add(def.moduleId() + "@" + def.version());
                    }
                    case CREATE_CODE_MODULE -> {
                        String toolId = createCodeModule(parent, e, actor);
                        ModuleDef def = modules.register(new ModuleDef("code-" + parent.agentId() + "-" + e.name(), 0, NodeKind.LAB, e.name(), e.description(),
                                labConfig(toolId, e.operation()), parent.id(), 0, 0), actor);
                        NodeGene n = new NodeGene(uniqueGeneId(nodes, "lab-" + e.name()), def.moduleId(), def.version(),
                                NodeKind.LAB, null, null, labConfig(toolId, e.operation()));
                        insertAfter(nodes, edges, n, e.afterGeneId());
                        Set<String> labs = new LinkedHashSet<>(perms == null ? Set.of() : perms.labs());
                        labs.add(toolId);
                        perms = perms == null ? new PermissionSet(null, null, labs, null, false)
                                : new PermissionSet(perms.memory(), perms.tools(), labs, perms.sharedWorkspace(), perms.network());
                    }
                }
            } catch (MobiusException | IllegalArgumentException ex) {
                throw MobiusException.invalid("edit[" + i + "] " + (e == null ? "null" : e.op()) + ": " + ex.getMessage());
            }
        }
        for (String r : reused) {
            int at = r.lastIndexOf('@');
            modules.markReused(r.substring(0, at), Integer.parseInt(r.substring(at + 1)));
        }
        return new Genome(null, parent.agentId(), parent.lineageId(), parent.id(), parent.generation() + 1,
                parent.role(), parent.description(), models, nodes, edges, parent.trigger(), perms,
                memory, parent.workspace(), params, LifecycleState.DRAFT);
    }

    /** Safety-reviews and writes modules/<name>.py into the agent workspace, then registers it as a lab tool. */
    private String createCodeModule(Genome parent, Edit e, Actor actor) {
        if (workspaces == null || safety == null || registrar == null) {
            throw new IllegalArgumentException("code modules are not supported by this mutator");
        }
        requireText(e.name(), "name");
        requireText(e.source(), "source");
        if (!MODULE_NAME.matcher(e.name()).matches()) {
            throw new IllegalArgumentException("module name must match " + MODULE_NAME.pattern());
        }
        if (e.source().length() > MAX_SOURCE) {
            throw new IllegalArgumentException("source exceeds " + MAX_SOURCE + " chars");
        }
        SafetyGate gate = safety.getIfAvailable();
        AgentToolRegistrar reg = registrar.getIfAvailable();
        if (gate == null || reg == null) {
            throw new IllegalArgumentException("safety gate or lab registrar unavailable");
        }
        String rel = "modules/" + e.name() + ".py";
        gate.require(ActionProposal.of(actor, ActionKind.CODE_MODULE_CREATE, parent.agentId() + ":" + rel,
                e.description() == null ? "agent-written code module " + e.name() : e.description(), e.source()));
        Path file = workspaces.resolve(parent.agentId(), WorkspaceArea.PRIVATE, rel);
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, e.source(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new MobiusException(ai.mobiuslab.common.ErrorCode.INTERNAL, "cannot write " + rel, ex);
        }
        return reg.registerAgentScript(parent.agentId(), parent.agentId() + "." + e.name(),
                e.description() == null ? e.name() : e.description(), rel);
    }

    private static Map<String, Object> labConfig(String toolId, String operation) {
        Map<String, Object> cfg = new LinkedHashMap<>();
        cfg.put("toolId", toolId);
        cfg.put("operation", operation == null || operation.isBlank() ? "run" : operation);
        return cfg;
    }

    private static int indexOf(List<NodeGene> nodes, String geneId) {
        if (geneId == null) {
            throw new IllegalArgumentException("geneId required");
        }
        for (int i = 0; i < nodes.size(); i++) {
            if (nodes.get(i).geneId().equals(geneId)) {
                return i;
            }
        }
        throw new IllegalArgumentException("unknown geneId: " + geneId);
    }

    private static void requireText(String v, String name) {
        if (v == null || v.isBlank()) {
            throw new IllegalArgumentException(name + " required");
        }
    }

    private static String uniqueGeneId(List<NodeGene> nodes, String base) {
        Set<String> ids = new LinkedHashSet<>();
        nodes.forEach(n -> ids.add(n.geneId()));
        String id = base;
        for (int k = 2; ids.contains(id); k++) {
            id = base + "-" + k;
        }
        return id;
    }

    private static void insertAfter(List<NodeGene> nodes, List<EdgeGene> edges, NodeGene n, String after) {
        int idx = indexOf(nodes, after);
        if (nodes.get(idx).kind() == NodeKind.OUTPUT) {
            throw new IllegalArgumentException("cannot insert after OUTPUT");
        }
        for (NodeGene existing : nodes) {
            if (existing.geneId().equals(n.geneId())) {
                throw new IllegalArgumentException("duplicate geneId: " + n.geneId());
            }
        }
        nodes.add(idx + 1, n);
        List<EdgeGene> rewired = new ArrayList<>();
        for (EdgeGene edge : edges) {
            if (edge.from().equals(after)) {
                rewired.add(new EdgeGene(n.geneId(), edge.to(), edge.condition()));
            } else {
                rewired.add(edge);
            }
        }
        rewired.add(new EdgeGene(after, n.geneId(), null));
        edges.clear();
        edges.addAll(rewired);
    }

    private static void rewireAround(List<EdgeGene> edges, String removed) {
        List<EdgeGene> in = new ArrayList<>();
        List<EdgeGene> out = new ArrayList<>();
        List<EdgeGene> keep = new ArrayList<>();
        for (EdgeGene e : edges) {
            if (e.to().equals(removed)) {
                in.add(e);
            } else if (e.from().equals(removed)) {
                out.add(e);
            } else {
                keep.add(e);
            }
        }
        Map<String, EdgeGene> bridged = new LinkedHashMap<>();
        for (EdgeGene a : in) {
            for (EdgeGene b : out) {
                if (a.from().equals(b.to())) {
                    continue;
                }
                String condition = a.condition() != null ? a.condition() : b.condition();
                bridged.putIfAbsent(a.from() + "->" + b.to(), new EdgeGene(a.from(), b.to(), condition));
            }
        }
        for (EdgeGene e : keep) {
            bridged.remove(e.from() + "->" + e.to());
        }
        edges.clear();
        edges.addAll(keep);
        edges.addAll(bridged.values());
    }
}
