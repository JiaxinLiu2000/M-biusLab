package ai.mobiuslab.runtime.node;

import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.genome.NodeGene;
import ai.mobiuslab.genome.NodeKind;
import ai.mobiuslab.runtime.AgentInvocation;
import ai.mobiuslab.runtime.AgentRunResult;
import ai.mobiuslab.runtime.AgentRunner;
import ai.mobiuslab.runtime.Node;
import ai.mobiuslab.runtime.NodeContext;
import ai.mobiuslab.runtime.NodeOutput;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * SUBAGENT_CALL: runs agent config.agentId with this node's input (depth carried in input key
 * {@value #DEPTH_KEY}, max {@value #MAX_DEPTH}); invocation id {@code parentInvocation/geneId} keeps retries idempotent.
 */
@Component
public class SubagentCallNode implements Node {

    /** Input key carrying the sub-agent call depth. */
    public static final String DEPTH_KEY = "__depth";
    /** Maximum nesting depth of sub-agent calls. */
    public static final int MAX_DEPTH = 4;

    private final ObjectProvider<AgentRunner> runner;

    public SubagentCallNode(ObjectProvider<AgentRunner> runner) {
        this.runner = runner;
    }

    /** {@inheritDoc} */
    @Override
    public NodeKind kind() {
        return NodeKind.SUBAGENT_CALL;
    }

    /** {@inheritDoc} */
    @Override
    public NodeOutput execute(NodeContext ctx, NodeGene gene, Map<String, Object> input) {
        String target = Cfg.str(gene.config(), "agentId", null);
        if (target == null) {
            throw MobiusException.invalid("SUBAGENT_CALL node " + gene.geneId() + " has no agentId");
        }
        int depth = ctx.depth() + 1;
        if (depth > MAX_DEPTH) {
            throw new MobiusException(ErrorCode.VALIDATION, "sub-agent call depth " + depth + " exceeds " + MAX_DEPTH);
        }
        Map<String, Object> in = new LinkedHashMap<>(input);
        in.put(DEPTH_KEY, depth);
        AgentRunResult r = runner.getObject().run(target, new AgentInvocation(
                ctx.invocation().invocationId() + "/" + gene.geneId(), ctx.traceId(), in, ctx.agentId()));
        if (!r.ok()) {
            throw new MobiusException(r.status() == AgentRunResult.Status.DENIED ? ErrorCode.FORBIDDEN : ErrorCode.EXTERNAL_FAILURE,
                    "sub-agent " + target + " " + r.status() + ": " + r.error());
        }
        return new NodeOutput(r.output(), r.costUsd());
    }
}
