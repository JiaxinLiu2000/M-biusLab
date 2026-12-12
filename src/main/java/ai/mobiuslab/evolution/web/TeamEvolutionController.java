package ai.mobiuslab.evolution.web;

import ai.mobiuslab.evolution.EvolutionDecision;
import ai.mobiuslab.evolution.EvolutionStatus;
import ai.mobiuslab.evolution.TeamEvolutionEngine;
import ai.mobiuslab.evolution.TeamEvolutionRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** REST API of team-level evolution. */
@RestController
@RequestMapping("/api/evolution/team")
public class TeamEvolutionController {

    private final TeamEvolutionEngine engine;

    /** Creates the controller. */
    public TeamEvolutionController(TeamEvolutionEngine engine) {
        this.engine = engine;
    }

    /** Start body; projectId defaults to teamId. */
    public record StartBody(String goalId, String projectId, String teamId, String entryAgentId, String boardId,
                            int maxGenerations, int editBudget, double budgetDecay) {
    }

    /** Starts (or returns the running) team evolution run. */
    @PostMapping("/start")
    public Map<String, String> start(@RequestBody StartBody b) {
        return Map.of("runId", engine.start(new TeamEvolutionRequest(b.goalId(), b.projectId(), b.teamId(),
                b.entryAgentId(), b.boardId(), b.maxGenerations(), b.editBudget(), b.budgetDecay())));
    }

    /** Requests a stop. */
    @PostMapping("/runs/{runId}/stop")
    public EvolutionStatus stop(@PathVariable String runId) {
        engine.stop(runId);
        return engine.status(runId);
    }

    /** Team-evolution decisions of a goal. */
    @GetMapping("/{goalId}/decisions")
    public List<EvolutionDecision> decisions(@PathVariable String goalId) {
        return engine.decisions(goalId);
    }
}
