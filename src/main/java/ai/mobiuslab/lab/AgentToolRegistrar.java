package ai.mobiuslab.lab;

/** Registers a python script from an agent's private workspace as a lab tool (implemented by {@link LabBootstrap}). */
public interface AgentToolRegistrar {

    /** Registers {@code scriptPath} of {@code agentId} as tool {@code toolId}; returns the registered tool id. */
    String registerAgentScript(String agentId, String toolId, String description, String scriptPath);
}
