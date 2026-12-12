package ai.mobiuslab.safety.incident;

import ai.mobiuslab.agent.AgentRecord;
import ai.mobiuslab.agent.AgentRepository;
import ai.mobiuslab.genome.GenomeService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/** {@link ProjectAgents} backed by the agent registry and the genome service (resolved lazily). */
@Component
public class RepositoryProjectAgents implements ProjectAgents {

    private final AgentRepository agents;
    private final ObjectProvider<GenomeService> genomes;

    public RepositoryProjectAgents(AgentRepository agents, ObjectProvider<GenomeService> genomes) {
        this.agents = agents;
        this.genomes = genomes;
    }

    /** {@inheritDoc} */
    @Override
    public Optional<String> parentOf(String agentId) {
        return agents.find(agentId).map(AgentRecord::parentAgentId);
    }

    /** {@inheritDoc} */
    @Override
    public List<String> allAgents() {
        return agents.list().stream().map(AgentRecord::id).toList();
    }

    /** {@inheritDoc} */
    @Override
    public Optional<String> agentOfGenome(String genomeId) {
        try {
            GenomeService g = genomes.getIfAvailable();
            return g == null ? Optional.empty() : Optional.ofNullable(g.get(genomeId).agentId());
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }
}
