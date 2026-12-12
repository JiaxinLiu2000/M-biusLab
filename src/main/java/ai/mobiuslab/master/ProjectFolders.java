package ai.mobiuslab.master;

import ai.mobiuslab.agent.AgentRecord;
import ai.mobiuslab.agent.AgentRepository;
import ai.mobiuslab.common.MobiusProperties;
import ai.mobiuslab.genome.Genome;
import ai.mobiuslab.genome.GenomeService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

import java.nio.file.Path;
import java.util.Optional;
import java.util.function.Function;

/** Maps agents to their project's root folder (WorkspaceArea.PROJECT), honouring the {@code project-read} grant. */
@Configuration
public class ProjectFolders {

    /** Tool permission that grants read access to the project folder. */
    public static final String PROJECT_READ = "project-read";
    private static final Logger log = LoggerFactory.getLogger(ProjectFolders.class);

    private final MasterStore store;
    private final AgentRepository agents;
    private final GenomeService genomes;
    private final Path home;

    /** Spring constructor (lazy collaborators to avoid cycles with the workspace manager). */
    @org.springframework.beans.factory.annotation.Autowired
    public ProjectFolders(@Lazy MasterStore store, @Lazy AgentRepository agents, @Lazy GenomeService genomes, MobiusProperties props) {
        this(store, agents, genomes, props.homePath());
    }

    /** Direct constructor for tests. */
    ProjectFolders(MasterStore store, AgentRepository agents, GenomeService genomes, Path home) {
        this.store = store;
        this.agents = agents;
        this.genomes = genomes;
        this.home = home;
    }

    /** Bean consumed by the workspace manager: agentId -> project root, empty when unmapped or not granted. */
    @Bean(name = "projectRootResolver")
    public Function<String, Optional<Path>> projectRootResolver() {
        return this::resolve;
    }

    /** Project root for an agent: masters always, sub-agents only with the project-read tool grant. */
    Optional<Path> resolve(String agentId) {
        try {
            String masterId = agentId;
            if (!agentId.startsWith("master-")) {
                Optional<AgentRecord> rec = agents.find(agentId);
                if (rec.isEmpty() || rec.get().parentAgentId() == null || !granted(agentId)) {
                    return Optional.empty();
                }
                masterId = rec.get().parentAgentId();
            }
            if (!masterId.startsWith("master-")) {
                return Optional.empty();
            }
            Project p = store.project(masterId.substring("master-".length()));
            return p == null ? Optional.empty() : Optional.of(rootOf(p));
        } catch (RuntimeException e) {
            log.info("project root unresolved for {}: {}", agentId, e.toString());
            return Optional.empty();
        }
    }

    /** The project's root folder, or {@code ${mobius.home}/projects/<id>/root} when none was given. */
    Path rootOf(Project p) {
        if (p.rootFolder() != null && !p.rootFolder().isBlank()) {
            return Path.of(p.rootFolder()).toAbsolutePath().normalize();
        }
        return home.resolve("projects").resolve(p.id()).resolve("root");
    }

    private boolean granted(String agentId) {
        Genome g = genomes.active(agentId);
        return g.permissions() != null && g.permissions().tools().contains(PROJECT_READ);
    }
}
