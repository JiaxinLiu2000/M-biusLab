package ai.mobiuslab.genome;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Static genome builders for tests and bootstrap code. */
public final class GenomeTemplates {

    private GenomeTemplates() {
    }

    /**
     * INPUT -> MEMORY_READ(skills) -> LLM(promptKey) -> OUTPUT agent with private memory and no tools; the
     * MEMORY_READ node retrieves the top 3 SKILL / PLATFORM_DOC notes for the input text as {@code skills}.
     */
    public static Genome singleLlmAgent(String agentId, String role, String description, String promptKey, String model) {
        List<NodeGene> nodes = List.of(
                node("in", NodeKind.INPUT, null, Map.of()),
                node("skills", NodeKind.MEMORY_READ, null, skillRetrievalConfig()),
                node("llm", NodeKind.LLM, promptKey, Map.of("outputKey", "text", "inputExclude", List.of("skills"))),
                node("out", NodeKind.OUTPUT, null, Map.of()));
        List<EdgeGene> edges = List.of(new EdgeGene("in", "skills", null), new EdgeGene("skills", "llm", null),
                new EdgeGene("llm", "out", null));
        return new Genome(null, agentId, null, null, 0, role, description,
                new ModelAssignment(model, null, null), nodes, edges, TriggerSpec.onDemand(), defaultPermissions(),
                null, WorkspaceSpec.isolated(), Map.of(), LifecycleState.DRAFT);
    }

    /** MEMORY_READ config for on-demand skill retrieval: PUBLIC SKILL/PLATFORM_DOC, query = input text, top 3, compact. */
    public static Map<String, Object> skillRetrievalConfig() {
        return Map.of("kinds", List.of("SKILL", "PLATFORM_DOC"), "scopes", List.of("PUBLIC"), "queryFromInput", true,
                "limit", 3, "outputKey", "skills", "compact", true);
    }

    /** A genome with explicit nodes and edges and default permissions. */
    public static Genome graph(String agentId, String role, String model, List<NodeGene> nodes, List<EdgeGene> edges) {
        return new Genome(null, agentId, null, null, 0, role, role, new ModelAssignment(model, null, null), nodes,
                edges, TriggerSpec.onDemand(), defaultPermissions(), null, WorkspaceSpec.isolated(), Map.of(),
                LifecycleState.DRAFT);
    }

    /** A node gene whose module id is "builtin.&lt;kind&gt;" version 1. */
    public static NodeGene node(String geneId, NodeKind kind, String promptKey, Map<String, Object> config) {
        return new NodeGene(geneId, "builtin." + kind.name().toLowerCase(), 1, kind, promptKey, null, config);
    }

    /** Private read-write memory, public read, no tools/labs, no network. */
    public static PermissionSet defaultPermissions() {
        return new PermissionSet(Map.of("PRIVATE", Access.READ_WRITE, "PUBLIC", Access.READ), Set.of(), Set.of(),
                Access.NONE, false);
    }
}
