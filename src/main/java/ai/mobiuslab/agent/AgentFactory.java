package ai.mobiuslab.agent;

import ai.mobiuslab.genome.Genome;

import java.util.List;

/** Creates, edits and retires agents; every mutation needs the master's {@link FactoryCapability} and passes the safety gate. */
public interface AgentFactory {

    /** Issues the capability for a registered MASTER agent; succeeds only once per master id, else FORBIDDEN. */
    FactoryCapability capabilityForMaster(String masterAgentId);

    /** Registers (idempotently) a master agent with its initial, activated genome. */
    AgentRecord registerMaster(String agentId, Genome initialGenome);

    /** Creates a sub-agent of the capability's master and activates its genome. */
    AgentRecord create(FactoryCapability cap, Genome genome, String reason);

    /** Saves a new genome version for an agent (child of its active genome); not activated. */
    Genome edit(FactoryCapability cap, String agentId, Genome newGenome, String reason);

    /** Soft-deletes (retires) an agent. */
    void delete(FactoryCapability cap, String agentId, String reason);

    /** Saves a new version of the master's own genome; not activated. */
    Genome selfEdit(FactoryCapability cap, Genome newMasterGenome, String reason);

    /** All non-deleted agents, oldest first. */
    List<AgentRecord> list();

    /** Agent by id; throws NOT_FOUND. */
    AgentRecord get(String agentId);
}
