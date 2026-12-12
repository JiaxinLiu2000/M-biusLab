package ai.mobiuslab.evolution;

import ai.mobiuslab.genome.NodeGene;
import ai.mobiuslab.prompt.PromptSegment;

import java.util.List;

/** One genome edit proposed by the mutation step; only the fields relevant to {@link #op} are used. */
public record Edit(Op op, String geneId, List<PromptSegment> segments, String key, Object value, NodeGene node,
                   String afterGeneId, String model, String backend, String moduleId, Integer version,
                   String name, String description, String source, String operation) {

    /** Edit without code-module fields. */
    public Edit(Op op, String geneId, List<PromptSegment> segments, String key, Object value, NodeGene node,
                String afterGeneId, String model, String backend, String moduleId, Integer version) {
        this(op, geneId, segments, key, value, node, afterGeneId, model, backend, moduleId, version, null, null, null, null);
    }

    /** Creates an agent-written python module, registers it as a lab tool and inserts a LAB node after {@code afterGeneId}. */
    public static Edit createCodeModule(String name, String description, String source, String afterGeneId, String operation) {
        return new Edit(Op.CREATE_CODE_MODULE, null, null, null, null, null, afterGeneId, null, null, null, null,
                name, description, source, operation);
    }

    /** Edit operations. */
    public enum Op { UPDATE_PROMPT, SET_NODE_CONFIG, ADD_NODE, REMOVE_NODE, CHANGE_MODEL, SET_PARAM, SET_MEMORY_BACKEND, REUSE_MODULE, CREATE_CODE_MODULE }

    /** Sets a genome param. */
    public static Edit setParam(String key, Object value) {
        return new Edit(Op.SET_PARAM, null, null, key, value, null, null, null, null, null, null);
    }

    /** Removes a node. */
    public static Edit removeNode(String geneId) {
        return new Edit(Op.REMOVE_NODE, geneId, null, null, null, null, null, null, null, null, null);
    }

    /** Adds a node after another. */
    public static Edit addNode(NodeGene node, String afterGeneId) {
        return new Edit(Op.ADD_NODE, null, null, null, null, node, afterGeneId, null, null, null, null);
    }

    /** Short human summary. */
    public String summary() {
        if (op == null) {
            return "?";
        }
        return switch (op) {
            case UPDATE_PROMPT -> "prompt@" + geneId;
            case SET_NODE_CONFIG -> "config@" + geneId + "." + key;
            case ADD_NODE -> "add " + (node == null ? "?" : node.geneId()) + " after " + afterGeneId;
            case REMOVE_NODE -> "remove " + geneId;
            case CHANGE_MODEL -> "model " + (geneId == null ? "*" : geneId) + "=" + model;
            case SET_PARAM -> "param " + key + "=" + value;
            case SET_MEMORY_BACKEND -> "memory=" + backend;
            case REUSE_MODULE -> "reuse " + moduleId + "@" + version + " after " + afterGeneId;
            case CREATE_CODE_MODULE -> "code module " + name + " after " + afterGeneId;
        };
    }
}
