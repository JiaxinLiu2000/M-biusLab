package ai.mobiuslab.runtime;

/**
 * Executes an agent's active genome graph once. Used by triggers, the team topology engine, the
 * master agent and the evolution engine (which may run a specific candidate genome).
 */
public interface AgentRunner {

    /** Runs the agent's currently active genome. */
    AgentRunResult run(String agentId, AgentInvocation invocation);

    /** Runs a specific genome version (e.g. an evolution candidate) without activating it. */
    AgentRunResult runGenome(String genomeId, AgentInvocation invocation);
}
