package ai.mobiuslab.safety.incident;

import java.util.List;
import java.util.Optional;

/** Maps agents to projects: an agent belongs to project P when its parent chain reaches {@code master-P}. */
public interface ProjectAgents {

    /** Prefix of master agent ids. */
    String MASTER_PREFIX = "master-";

    /** Parent agent id of an agent, empty for roots / unknown agents. */
    Optional<String> parentOf(String agentId);

    /** Ids of all live agents. */
    List<String> allAgents();

    /** Agent owning a genome, empty when unknown. */
    Optional<String> agentOfGenome(String genomeId);
}
