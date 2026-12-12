package ai.mobiuslab.evolution;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.Ids;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.genome.Genome;
import ai.mobiuslab.genome.GenomeService;
import ai.mobiuslab.llm.ChatMessage;
import ai.mobiuslab.llm.ChatRequest;
import ai.mobiuslab.llm.LlmGateway;
import ai.mobiuslab.master.MasterAgent;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.MonitorEvent;
import ai.mobiuslab.monitor.SourceKind;
import ai.mobiuslab.monitor.Span;
import ai.mobiuslab.prompt.PromptLibrary;
import ai.mobiuslab.prompt.PromptTemplate;
import ai.mobiuslab.safety.referee.CandidateRunner;
import ai.mobiuslab.safety.referee.EvaluationReport;
import ai.mobiuslab.safety.referee.RefereeService;
import ai.mobiuslab.safety.referee.Split;
import ai.mobiuslab.safety.referee.TaskFeedback;
import ai.mobiuslab.tasks.DecisionService;
import ai.mobiuslab.tasks.TaskBoard;
import ai.mobiuslab.tasks.TaskItem;
import ai.mobiuslab.topology.TeamRunner;
import ai.mobiuslab.topology.TeamTopology;
import ai.mobiuslab.topology.TopologyEngine;
import ai.mobiuslab.topology.TopologyService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Evolves how a team collaborates. Same loop shape and gate as {@link DefaultEvolutionEngine}, but a candidate is a
 * new topology version (plus an optional master self-edit for SET_MASTER_PARAM edits) evaluated by the locked referee
 * through {@link TeamRunner}. Candidate output convention: with one reachable terminal member its output map is the
 * candidate output; with several, their maps are merged (first terminal wins on key clashes), the per-agent maps are
 * kept under {@code _terminals} and {@code _costUsd} is summed.
 */
@Service
public class TeamEvolutionEngine {

    /** Actor used for every change made by the loop. */
    public static final Actor ACTOR = Actor.agent("team-evolution");
    /** Prompt key of the team mutation step. */
    public static final String MUTATE_PROMPT = "evolution.team.mutate";
    /** Timeout of one team run while evaluating. */
    public static final Duration RUN_TIMEOUT = Duration.ofMinutes(3);

    private static final Logger log = LoggerFactory.getLogger(TeamEvolutionEngine.class);
    private static final String ACTIVATION = """
            {"type":"object","required":["kind"],"properties":{"kind":{"type":"string","enum":["EACH","ALL","K_OF_N","BATCH"]},
            "k":{"type":"integer"},"batchSize":{"type":"integer"},"window":{"type":["string","null"]}}}""";
    static final String MUTATE_SCHEMA = """
            {"type":"object","required":["edits","rationale"],"properties":{
            "rationale":{"type":"string"},
            "edits":{"type":"array","items":{"type":"object","required":["op"],"properties":{
            "op":{"type":"string","enum":["SET_ACTIVATION","SET_ASYNC","ADD_EDGE","REMOVE_EDGE","SET_TRANSFORMS","SET_GROUP","SET_MANAGER","SET_MASTER_PARAM"]},
            "edgeId":{"type":"string"},"activation":%s,"async":{"type":"boolean"},
            "transforms":{"type":"array","items":{"type":"string"}},"agentId":{"type":"string"},
            "groupId":{"type":["string","null"]},"managerAgentId":{"type":["string","null"]},"key":{"type":"string"},"value":{},
            "edge":{"type":"object","required":["id","from","to"],"properties":{"id":{"type":"string"},
            "from":{"type":"array","items":{"type":"string"}},"to":{"type":"array","items":{"type":"string"}},
            "payloadSchema":{"type":["string","null"]},"transforms":{"type":"array","items":{"type":"string"}},
            "activation":%s,"async":{"type":"boolean"},"timeout":{"type":["string","null"]},
            "allowPartial":{"type":"boolean"},"fallbackAgentId":{"type":["string","null"]}}}}}}}}"""
            .formatted(ACTIVATION, ACTIVATION);

    /** Structured mutation output. */
    public record TeamProposal(List<TeamEdit> edits, String rationale) {
    }

    private enum Outcome { KEPT, NO_KEEP }

    private final EvolutionStore store;
    private final TeamEvolutionStore teamStore;
    private final ObjectiveService objectives;
    private final TopologyService topologies;
    private final TopologyEngine topologyEngine;
    private final TopologyMutator mutator;
    private final TeamRunner teamRunner;
    private final RefereeService referee;
    private final MasterAgent master;
    private final GenomeService genomes;
    private final LlmGateway llm;
    private final PromptLibrary prompts;
    private final TaskBoard tasks;
    private final DecisionService decisionService;
    private final MonitorBus bus;
    private final EvolutionProperties props;
    private final Executor executor;
    private final Map<String, AtomicBoolean> stopFlags = new ConcurrentHashMap<>();
    private final AtomicBoolean recovered = new AtomicBoolean();

    /** Spring constructor; runs execute on virtual threads. */
    @Autowired
    public TeamEvolutionEngine(EvolutionStore store, TeamEvolutionStore teamStore, ObjectiveService objectives,
                               TopologyService topologies, TopologyEngine topologyEngine, TopologyMutator mutator,
                               TeamRunner teamRunner, RefereeService referee, MasterAgent master, GenomeService genomes,
                               LlmGateway llm, PromptLibrary prompts, TaskBoard tasks, DecisionService decisionService,
                               MonitorBus bus, EvolutionProperties props) {
        this(store, teamStore, objectives, topologies, topologyEngine, mutator, teamRunner, referee, master, genomes, llm,
                prompts, tasks, decisionService, bus, props, r -> Thread.ofVirtual().name("team-evolution-run").start(r));
    }

    /** Full constructor (tests pass a synchronous executor). */
    public TeamEvolutionEngine(EvolutionStore store, TeamEvolutionStore teamStore, ObjectiveService objectives,
                               TopologyService topologies, TopologyEngine topologyEngine, TopologyMutator mutator,
                               TeamRunner teamRunner, RefereeService referee, MasterAgent master, GenomeService genomes,
                               LlmGateway llm, PromptLibrary prompts, TaskBoard tasks, DecisionService decisionService,
                               MonitorBus bus, EvolutionProperties props, Executor executor) {
        this.store = store;
        this.teamStore = teamStore;
        this.objectives = objectives;
        this.topologies = topologies;
        this.topologyEngine = topologyEngine;
        this.mutator = mutator;
        this.teamRunner = teamRunner;
        this.referee = referee;
        this.master = master;
        this.genomes = genomes;
        this.llm = llm;
        this.prompts = prompts;
        this.tasks = tasks;
        this.decisionService = decisionService;
        this.bus = bus;
        this.props = props;
        this.executor = executor;
    }

    /** Run-row agent key of a team: {@code team:<teamId>}. */
    public static String agentKey(String teamId) {
        return "team:" + teamId;
    }

    /** Referee subject id of a topology version: {@code team:<topologyId>}. */
    public static String subject(String topologyId) {
        return "team:" + topologyId;
    }

    /** Starts (or returns the already running) team evolution run; returns the run id. */
    public synchronized String start(TeamEvolutionRequest req) {
        var objective = objectives.resolve(req.goalId(), null);
        var existing = store.findRunning(req.goalId(), agentKey(req.teamId()), objective.id());
        if (existing.isPresent()) {
            return existing.get().runId();
        }
        if (!referee.isLocked(req.goalId())) {
            throw new MobiusException(ErrorCode.CONFLICT, "criteria of goal " + req.goalId() + " are not locked");
        }
        TeamTopology baseline = topologies.active(req.teamId());
        if (baseline == null) {
            throw MobiusException.notFound("active topology of team", req.teamId());
        }
        EvolutionRequest cfg = req.toEvolutionRequest(objective.id());
        Instant now = Instant.now();
        EvolutionStatus run = new EvolutionStatus(Ids.newId("evo"), req.goalId(), req.projectId(), cfg.agentId(),
                objective.id(), req.goalId() + ":" + objective.id() + ":" + cfg.agentId(), RunStatus.RUNNING, 0,
                baseline.id(), cfg, "started", now, now);
        store.insertRun(run, ACTOR);
        teamStore.insertTeamRun(new TeamEvolutionStore.TeamRun(run.runId(), req.teamId(), req.entryAgentId()), ACTOR);
        stopFlags.put(run.runId(), new AtomicBoolean());
        emit(run, EventType.STATE_CHANGE, "team evolution run started", Map.of("baseline", baseline.id()));
        executor.execute(() -> loop(run.runId()));
        return run.runId();
    }

    /** Requests a stop after the current generation. */
    public void stop(String runId) {
        EvolutionStatus run = store.run(runId).orElseThrow(() -> MobiusException.notFound("evolution run", runId));
        AtomicBoolean flag = stopFlags.get(runId);
        if (flag != null) {
            flag.set(true);
        } else if (run.status() == RunStatus.RUNNING) {
            store.updateRun(run.with(RunStatus.STOPPED, run.generation(), "stopped (no live loop)"), ACTOR);
        }
    }

    /** Status of a run. */
    public EvolutionStatus status(String runId) {
        return store.run(runId).orElseThrow(() -> MobiusException.notFound("evolution run", runId));
    }

    /** Resumes team runs left RUNNING by a previous process once the application is ready. */
    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        resumeRunning();
    }

    /** Resumes (or marks STOPPED when impossible) team runs left RUNNING; effective once per engine. */
    public synchronized void resumeRunning() {
        if (!recovered.compareAndSet(false, true)) {
            return;
        }
        for (EvolutionStatus run : store.running()) {
            if (!run.agentId().startsWith("team:")) {
                continue;
            }
            try {
                var team = teamStore.teamRun(run.runId());
                String blocker = team.isEmpty() ? "team binding missing"
                        : !referee.isLocked(run.goalId()) ? "criteria of goal are not locked"
                        : topologies.active(team.get().teamId()) == null ? "team has no active topology" : null;
                if (blocker != null) {
                    finish(run, RunStatus.STOPPED, run.generation(), "not resumable after restart: " + blocker);
                } else if (stopFlags.putIfAbsent(run.runId(), new AtomicBoolean()) == null) {
                    emit(run, EventType.STATE_CHANGE, "team evolution run resumed at generation " + run.generation(),
                            Map.of());
                    executor.execute(() -> loop(run.runId()));
                }
            } catch (RuntimeException e) {
                log.warn("Resuming team evolution run {} failed: {}", run.runId(), e.getMessage());
            }
        }
    }

    /** Team-evolution decisions of a goal, newest first. */
    public List<EvolutionDecision> decisions(String goalId) {
        Set<String> teamRuns = new HashSet<>();
        store.runs(goalId).stream().filter(r -> r.agentId().startsWith("team:")).forEach(r -> teamRuns.add(r.runId()));
        return store.decisions(goalId).stream().filter(d -> teamRuns.contains(d.runId())).toList();
    }

    /** Candidates of a run ordered by generation. */
    public List<TeamCandidate> candidates(String runId) {
        return teamStore.candidates(runId);
    }

    /** Converts merged terminal outputs (keyed by agentId) into the referee candidate output (see class doc). */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> candidateOutput(Map<String, Object> terminals) {
        if (terminals.size() == 1) {
            Object only = terminals.values().iterator().next();
            return only instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of("result", only);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        double cost = 0;
        for (Object v : terminals.values()) {
            if (v instanceof Map<?, ?> m) {
                for (Map.Entry<?, ?> e : m.entrySet()) {
                    out.putIfAbsent(String.valueOf(e.getKey()), e.getValue());
                }
                if (m.get("_costUsd") instanceof Number n) {
                    cost += n.doubleValue();
                }
            }
        }
        out.put("_costUsd", cost);
        out.put("_terminals", terminals);
        return out;
    }

    private void loop(String runId) {
        EvolutionStatus run = status(runId);
        Span span = bus.start(SourceKind.EVOLUTION, runId, run.agentId(), "team evolution run " + run.lineageId());
        try {
            EvolutionStatus end = runLoop(run);
            span.ok(end.status() + ": " + end.message());
        } catch (RuntimeException e) {
            log.warn("Team evolution run {} failed", runId, e);
            EvolutionStatus current = store.run(runId).orElse(run);
            store.updateRun(current.with(RunStatus.FAILED, current.generation(), String.valueOf(e.getMessage())), ACTOR);
            span.fail(e);
        } finally {
            stopFlags.remove(runId);
        }
    }

    private EvolutionStatus runLoop(EvolutionStatus run) {
        TeamEvolutionStore.TeamRun team = teamStore.teamRun(run.runId())
                .orElseThrow(() -> MobiusException.notFound("team binding of run", run.runId()));
        EvolutionRequest cfg = run.config();
        Set<String> seen = new HashSet<>();
        teamStore.candidates(run.runId()).forEach(c -> seen.add(c.editsHash()));
        Map<String, EvaluationReport> cache = new HashMap<>();
        int strikes = 0;
        EvolutionStatus current = run;
        for (int gen = run.generation(); gen < cfg.maxGenerations(); gen++) {
            AtomicBoolean flag = stopFlags.get(run.runId());
            if (flag != null && flag.get()) {
                return finish(current, RunStatus.STOPPED, gen, "stopped by request");
            }
            current = current.with(RunStatus.RUNNING, gen, "generation " + gen);
            store.updateRun(current, ACTOR);
            String[] reason = new String[1];
            Outcome outcome = generation(current, team, gen, seen, cache, reason);
            strikes = outcome == Outcome.KEPT ? 0 : strikes + 1;
            if (strikes >= props.stagnationStrikes()) {
                return escalate(current, gen + 1, strikes + " generations without improvement (last: " + reason[0] + ")");
            }
        }
        return finish(current, RunStatus.FINISHED, cfg.maxGenerations(), "max generations reached");
    }

    private Outcome generation(EvolutionStatus run, TeamEvolutionStore.TeamRun team, int gen, Set<String> seen,
                               Map<String, EvaluationReport> cache, String[] reason) {
        EvolutionRequest cfg = run.config();
        TeamTopology parent = topologies.active(team.teamId());
        if (parent == null) {
            throw MobiusException.notFound("active topology of team", team.teamId());
        }
        TaskItem task = tasks.add(EvolutionGate.board(run), "Evolve team " + team.teamId() + " gen " + gen,
                "Lineage " + run.lineageId() + ", run " + run.runId(), ACTOR);
        tasks.start(task.id(), ACTOR);
        try (Span span = bus.start(SourceKind.EVOLUTION, run.runId(), run.agentId(), "team generation " + gen)) {
            EvaluationReport parentVal = evaluate(run, team, parent.id(), cache);
            int budget = EvolutionGate.editBudget(cfg.editBudget(), cfg.budgetDecay(), gen);
            TeamProposal proposal = mutate(run, team, parent, parentVal, budget);
            List<TeamEdit> edits = proposal == null || proposal.edits() == null ? List.of() : proposal.edits();
            if (edits.isEmpty()) {
                return noKeep(task, reason, "mutation proposed no edits");
            }
            if (edits.size() > budget) {
                span.event(EventType.LOG, parent.id(), "truncated " + edits.size() + " edits to budget " + budget, null);
                edits = List.copyOf(edits.subList(0, budget));
            }
            String hash = Json.sha256(edits);
            if (!seen.add(hash)) {
                span.event(EventType.EVOLUTION, parent.id(), "duplicate team edit set (stagnation strike)", Json.write(edits));
                return noKeep(task, reason, "duplicate edits");
            }
            TeamCandidate cand = new TeamCandidate(Ids.newId("tcand"), run.runId(), gen, parent.id(), null, null, edits,
                    budget, hash, CandidateStatus.PROPOSED, Instant.now());
            teamStore.insertCandidate(cand, ACTOR);
            TopologyMutator.Result mutated;
            try {
                mutated = mutator.apply(parent, edits, team.entryAgentId());
            } catch (MobiusException e) {
                teamStore.updateCandidate(cand.with(CandidateStatus.DENIED, null, null), ACTOR);
                return noKeep(task, reason, "invalid edits: " + e.getMessage());
            }
            String why0 = "team evolution " + run.runId() + " gen " + gen + ": "
                    + (proposal.rationale() == null ? "" : proposal.rationale());
            TeamTopology saved;
            try {
                saved = topologies.save(mutated.topology(), ACTOR, why0);
            } catch (RuntimeException e) {
                teamStore.updateCandidate(cand.with(CandidateStatus.DENIED, null, null), ACTOR);
                return noKeep(task, reason, "topology save denied: " + e.getMessage());
            }
            String masterGenomeId = null;
            if (!mutated.masterParams().isEmpty() && !master.wouldChange(run.projectId(), mutated.masterParams())) {
                log.info("team run {}: master param edit {} is a no-op; evaluating topology change only",
                        run.runId(), mutated.masterParams());
            } else if (!mutated.masterParams().isEmpty()) {
                Genome g = master.applySelfEditParams(run.projectId(), mutated.masterParams(), why0);
                if (g == null) {
                    topologies.discard(saved.id(), ACTOR, "council rejected master self-edit");
                    teamStore.updateCandidate(cand.with(CandidateStatus.DENIED, saved.id(), null), ACTOR);
                    return noKeep(task, reason, "council rejected master self-edit");
                }
                masterGenomeId = g.id();
            }
            cand = cand.with(CandidateStatus.PROPOSED, saved.id(), masterGenomeId);
            teamStore.updateCandidate(cand, ACTOR);
            EvaluationReport candVal = evaluate(run, team, saved.id(), cache);
            cand = cand.with(CandidateStatus.EVALUATED, saved.id(), masterGenomeId);
            teamStore.updateCandidate(cand, ACTOR);

            String gateFailure = EvolutionGate.check(props, cfg, parentVal, candVal);
            boolean keep = gateFailure == null;
            String why = keep ? String.format("improved %.4f -> %.4f", parentVal.overall(), candVal.overall()) : gateFailure;
            if (keep) {
                topologies.activate(saved.id(), ACTOR);
                reload(team.teamId());
            } else {
                topologies.discard(saved.id(), ACTOR, why);
            }
            if (masterGenomeId != null) {
                // a null candidate score forces rollback so the master verdict always matches the team gate
                master.concludeSelfEdit(run.projectId(), masterGenomeId, run.objectiveId(),
                        keep ? candVal.overall() : null, parentVal.overall());
            }
            teamStore.updateCandidate(cand.with(keep ? CandidateStatus.KEPT : CandidateStatus.ROLLED_BACK, saved.id(),
                    masterGenomeId), ACTOR);
            Double costRatio = parentVal.costUsd() > 0 ? candVal.costUsd() / parentVal.costUsd() : null;
            EvolutionDecision decision = new EvolutionDecision(Ids.newId("dec"), cand.id(), run.goalId(), run.runId(),
                    parentVal.overall(), candVal.overall(), parentVal.byCategory(), candVal.byCategory(), costRatio,
                    keep ? EvolutionDecision.Verdict.KEEP : EvolutionDecision.Verdict.ROLLBACK, why,
                    "locked:" + run.goalId(), null, Instant.now());
            store.insertDecision(decision);
            span.event(EventType.EVOLUTION, saved.id(), "team " + decision.decision() + ": " + why, Json.write(decision));
            reason[0] = why;
            if (keep) {
                tasks.complete(task.id(), ACTOR, "KEEP topology " + saved.id() + ": " + why);
            } else {
                tasks.fail(task.id(), ACTOR, "ROLLBACK topology " + saved.id() + ": " + why);
            }
            return keep ? Outcome.KEPT : Outcome.NO_KEEP;
        } catch (RuntimeException e) {
            tasks.fail(task.id(), ACTOR, "error: " + e.getMessage());
            throw e;
        }
    }

    private void reload(String teamId) {
        try {
            topologyEngine.start(teamId);
        } catch (RuntimeException e) {
            log.warn("Reloading topology of team {} failed: {}", teamId, e.getMessage());
        }
    }

    private Outcome noKeep(TaskItem task, String[] reason, String why) {
        reason[0] = why;
        tasks.fail(task.id(), ACTOR, why);
        return Outcome.NO_KEEP;
    }

    private EvaluationReport evaluate(EvolutionStatus run, TeamEvolutionStore.TeamRun team, String topologyId,
                                      Map<String, EvaluationReport> cache) {
        EvaluationReport cached = cache.get(topologyId);
        if (cached != null) {
            return cached;
        }
        CandidateRunner runner = (taskId, input) ->
                candidateOutput(teamRunner.runOnce(topologyId, team.entryAgentId(), input, RUN_TIMEOUT));
        EvaluationReport report = referee.evaluate(run.goalId(), subject(topologyId), Split.VALIDATION, runner);
        cache.put(topologyId, report);
        store.saveFitness(subject(topologyId), run.objectiveId(), Split.VALIDATION, report.overall());
        return report;
    }

    private TeamProposal mutate(EvolutionStatus run, TeamEvolutionStore.TeamRun team, TeamTopology parent,
                                EvaluationReport val, int budget) {
        List<Map<String, Object>> weak = new ArrayList<>();
        for (TaskFeedback f : val.feedback() == null ? List.<TaskFeedback>of() : val.feedback()) {
            weak.add(Map.of("taskId", f.taskId(), "score", f.score(),
                    "failedCriteria", f.failedCriteria() == null ? List.of() : f.failedCriteria()));
        }
        Map<String, Object> masterParams = Map.of();
        try {
            Genome m = genomes.active("master-" + run.projectId());
            masterParams = m == null ? Map.of() : m.params();
        } catch (RuntimeException e) {
            log.debug("No master genome for project {}: {}", run.projectId(), e.getMessage());
        }
        Map<String, Object> vars = new HashMap<>();
        vars.put("entryAgentId", team.entryAgentId());
        vars.put("topology", Json.write(parent));
        vars.put("masterParams", Json.write(masterParams));
        vars.put("score", String.format("%.4f", val.overall()));
        vars.put("byCategory", Json.write(val.byCategory()));
        vars.put("feedback", Json.write(weak));
        vars.put("editBudget", budget);
        PromptTemplate t = prompts.latest(MUTATE_PROMPT);
        List<ChatMessage> messages = prompts.render(MUTATE_PROMPT, t.version(), vars);
        return llm.chatStructured(ChatRequest.of("evolution.team", run.agentId(), messages)
                .withPrompt(MUTATE_PROMPT, t.version()).withThinking(true).withMaxTokens(ChatRequest.REASONING_MAX_TOKENS), MUTATE_SCHEMA, TeamProposal.class);
    }

    private EvolutionStatus finish(EvolutionStatus run, RunStatus status, int gen, String message) {
        EvolutionStatus done = run.with(status, gen, message);
        store.updateRun(done, ACTOR);
        emit(done, EventType.STATE_CHANGE, "team evolution " + status + ": " + message, Map.of());
        return done;
    }

    private EvolutionStatus escalate(EvolutionStatus run, int gen, String why) {
        EvolutionStatus done = finish(run, RunStatus.ESCALATED, gen, why);
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("runId", run.runId());
        context.put("goalId", run.goalId());
        context.put("team", run.agentId());
        context.put("reason", why);
        decisionService.request(EvolutionGate.board(run), ACTOR, "Team evolution stalled: continue / re-plan / stop?",
                DefaultEvolutionEngine.STALL_OPTIONS, context);
        emit(done, EventType.USER_ESCALATION, "team evolution stalled: " + why, context);
        return done;
    }

    private void emit(EvolutionStatus run, EventType type, String summary, Map<String, ?> payload) {
        bus.emit(MonitorEvent.of(SourceKind.EVOLUTION, run.runId(), run.agentId(), type, summary)
                .withTarget(run.lineageId()).withPayload(Json.write(payload)));
    }
}
