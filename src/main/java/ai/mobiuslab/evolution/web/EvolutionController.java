package ai.mobiuslab.evolution.web;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.evolution.EvolutionDecision;
import ai.mobiuslab.evolution.EvolutionEngine;
import ai.mobiuslab.evolution.EvolutionRequest;
import ai.mobiuslab.evolution.EvolutionStatus;
import ai.mobiuslab.evolution.EvolutionTree;
import ai.mobiuslab.evolution.FinalComparison;
import ai.mobiuslab.evolution.Objective;
import ai.mobiuslab.evolution.ObjectiveService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** REST API for evolution runs, trees, decisions, final comparison and objectives. */
@RestController
@RequestMapping("/api/evolution")
public class EvolutionController {

    private final EvolutionEngine engine;
    private final ObjectiveService objectives;

    /** Spring constructor. */
    public EvolutionController(EvolutionEngine engine, ObjectiveService objectives) {
        this.engine = engine;
        this.objectives = objectives;
    }

    /** Body for creating an objective. */
    public record ObjectiveBody(String name, String description, Objective.Direction direction, Double weight) {
    }

    /** Starts (idempotently) an evolution run. */
    @PostMapping("/start")
    public Map<String, String> start(@RequestBody EvolutionRequest req) {
        return Map.of("runId", engine.start(req));
    }

    /** Requests a run stop. */
    @PostMapping("/runs/{runId}/stop")
    public EvolutionStatus stop(@PathVariable String runId) {
        engine.stop(runId);
        return engine.status(runId);
    }

    /** Run status. */
    @GetMapping("/runs/{runId}")
    public EvolutionStatus status(@PathVariable String runId) {
        return engine.status(runId);
    }

    /** Evolution trees of a goal. */
    @GetMapping("/{goalId}/tree")
    public EvolutionTree tree(@PathVariable String goalId) {
        return engine.tree(goalId);
    }

    /** Decision evidence chain of a goal. */
    @GetMapping("/{goalId}/decisions")
    public List<EvolutionDecision> decisions(@PathVariable String goalId) {
        return engine.decisions(goalId);
    }

    /** HELD_OUT baseline vs current comparison. */
    @PostMapping("/{goalId}/final")
    public FinalComparison finalComparison(@PathVariable String goalId, @RequestParam String agentId) {
        return engine.finalComparison(goalId, agentId);
    }

    /** Lists goal objectives (creates "primary" if none). */
    @GetMapping("/{goalId}/objectives")
    public List<Objective> objectives(@PathVariable String goalId) {
        return objectives.list(goalId);
    }

    /** Creates an objective (idempotent by name). */
    @PostMapping("/{goalId}/objectives")
    public Objective createObjective(@PathVariable String goalId, @RequestBody ObjectiveBody body) {
        return objectives.create(goalId, body.name(), body.description(), body.direction(),
                body.weight() == null ? 1.0 : body.weight(), Actor.USER);
    }
}
