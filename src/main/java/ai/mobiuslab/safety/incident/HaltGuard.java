package ai.mobiuslab.safety.incident;

import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.MobiusException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fast in-memory check of halted projects used by the runtime, device, and LLM gateway hooks.
 * Thread-safe; with no halted project every check is a single empty-set test.
 */
@Component
public class HaltGuard {

    private static final int MAX_DEPTH = 16;

    private final ProjectAgents agents;
    private final Set<String> halted = ConcurrentHashMap.newKeySet();
    private final Map<String, Optional<String>> projectCache = new ConcurrentHashMap<>();

    /** Spring constructor: loads halted projects from the store. */
    @Autowired
    public HaltGuard(IncidentStore store, ProjectAgents agents) {
        this.agents = agents;
        try {
            store.halted().forEach(h -> halted.add(h.projectId()));
        } catch (RuntimeException e) {
            // DB not reachable at startup: start with no halts; the store stays the source of truth on halt/resume.
        }
    }

    /** True when the project is halted. */
    public boolean isHalted(String projectId) {
        return projectId != null && halted.contains(projectId);
    }

    /** Marks a project halted or running. */
    void set(String projectId, boolean on) {
        if (on) {
            halted.add(projectId);
        } else {
            halted.remove(projectId);
        }
    }

    /** Project an agent belongs to (master or any descendant of {@code master-<projectId>}). */
    public Optional<String> projectOf(String agentId) {
        if (agentId == null || agentId.isBlank()) {
            return Optional.empty();
        }
        Optional<String> cached = projectCache.get(agentId);
        if (cached != null) {
            return cached;
        }
        Optional<String> p = resolve(agentId);
        if (p.isPresent()) {
            projectCache.put(agentId, p);
        }
        return p;
    }

    private Optional<String> resolve(String agentId) {
        String cur = agentId;
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < MAX_DEPTH && cur != null && seen.add(cur); i++) {
            if (cur.startsWith(ProjectAgents.MASTER_PREFIX)) {
                return Optional.of(cur.substring(ProjectAgents.MASTER_PREFIX.length()));
            }
            try {
                cur = agents.parentOf(cur).orElse(null);
            } catch (RuntimeException e) {
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    /** Agent owning a genome, empty when unknown. */
    public Optional<String> agentOfGenome(String genomeId) {
        return agents.agentOfGenome(genomeId);
    }

    /** Non-master agents of a project. */
    public List<String> agentsOf(String projectId) {
        List<String> out = new ArrayList<>();
        for (String id : agents.allAgents()) {
            if (!id.startsWith(ProjectAgents.MASTER_PREFIX) && projectOf(id).filter(projectId::equals).isPresent()) {
                out.add(id);
            }
        }
        return out;
    }

    /** Throws SAFETY_DENIED when the agent's project is halted. */
    public void checkAgent(String agentId, String what) {
        if (halted.isEmpty() || agentId == null) {
            return;
        }
        projectOf(agentId).filter(halted::contains).ifPresent(p -> {
            throw new MobiusException(ErrorCode.SAFETY_DENIED,
                    what + " by " + agentId + " refused: project " + p + " halted by the safety officer");
        });
    }

    /** Like {@link #checkAgent} but lets master agents talk (the user must be able to reach the master while halted). */
    public void checkLlm(String agentId) {
        if (halted.isEmpty() || agentId == null || agentId.startsWith(ProjectAgents.MASTER_PREFIX)) {
            return;
        }
        checkAgent(agentId, "LLM call");
    }
}
