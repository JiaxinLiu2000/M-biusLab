package ai.mobiuslab.evolution;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.Ids;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.genome.Genome;
import ai.mobiuslab.genome.GenomeService;
import ai.mobiuslab.genome.LifecycleState;
import ai.mobiuslab.genome.ModuleCatalog;
import ai.mobiuslab.llm.ChatMessage;
import ai.mobiuslab.llm.ChatRequest;
import ai.mobiuslab.llm.DecisionQuestion;
import ai.mobiuslab.llm.DecisionRequest;
import ai.mobiuslab.llm.DecisionResult;
import ai.mobiuslab.llm.LlmGateway;
import ai.mobiuslab.memory.MemoryHit;
import ai.mobiuslab.memory.MemoryQuery;
import ai.mobiuslab.memory.MemoryScope;
import ai.mobiuslab.memory.MemoryService;
import ai.mobiuslab.memory.MemoryWrite;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.MonitorEvent;
import ai.mobiuslab.monitor.SourceKind;
import ai.mobiuslab.monitor.Span;
import ai.mobiuslab.prompt.PromptLibrary;
import ai.mobiuslab.prompt.PromptTemplate;
import ai.mobiuslab.runtime.AgentInvocation;
import ai.mobiuslab.runtime.AgentRunResult;
import ai.mobiuslab.runtime.AgentRunner;
import ai.mobiuslab.safety.ActionKind;
import ai.mobiuslab.safety.ActionProposal;
import ai.mobiuslab.safety.SafetyGate;
import ai.mobiuslab.safety.SafetyVerdict;
import ai.mobiuslab.safety.referee.CandidateRunner;
import ai.mobiuslab.safety.referee.EvaluationReport;
import ai.mobiuslab.safety.referee.RefereeAdvisory;
import ai.mobiuslab.safety.referee.RefereeService;
import ai.mobiuslab.safety.referee.Split;
import ai.mobiuslab.safety.referee.TaskFeedback;
import ai.mobiuslab.tasks.DecisionService;
import ai.mobiuslab.tasks.TaskBoard;
import ai.mobiuslab.tasks.TaskItem;
import ai.mobiuslab.tasks.UserDecision;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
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
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/** Default {@link EvolutionEngine}: one virtual thread per run, evidence chain persisted per generation. */
@Service
public class DefaultEvolutionEngine implements EvolutionEngine {

    /** Actor used for every change made by the loop. */
    public static final Actor ACTOR = Actor.agent("evolution");
    /** Prompt key of the reflection step. */
    public static final String REFLECT_PROMPT = "evolution.reflect";
    /** Prompt key of the mutation step. */
    public static final String MUTATE_PROMPT = "evolution.mutate";
    /** Prompt key explaining the CREATE_CODE_MODULE edit; appended to the mutate prompt's module list. */
    public static final String CODE_MODULE_PROMPT = "evolution.mutate.codemodule";
    /** Options offered when a run stalls. */
    public static final List<String> STALL_OPTIONS = List.of("continue", "re-plan", "stop");
    /** Answer approving another held-out check or further evolution of a held-out-checked lineage. */
    public static final String APPROVE = "approve";
    /** Options of held-out accountability decisions. */
    public static final List<String> HELD_OUT_OPTIONS = List.of(APPROVE, "deny");
    /** Input key marking a sealed (HELD_OUT) invocation. */
    public static final String SEALED_KEY = AgentInvocation.SEALED_KEY;

    private static final Logger log = LoggerFactory.getLogger(DefaultEvolutionEngine.class);
    private static final String REFLECT_SCHEMA = """
            {"type":"object","required":["lessons","hypotheses","expectedImprovement"],"properties":{
            "lessons":{"type":"array","items":{"type":"string"}},
            "hypotheses":{"type":"array","items":{"type":"string"}},
            "expectedImprovement":{"type":"number","minimum":0,"maximum":1}}}""";
    private static final String MUTATE_SCHEMA = """
            {"type":"object","required":["edits","rationale"],"properties":{
            "rationale":{"type":"string"},
            "edits":{"type":"array","items":{"type":"object","required":["op"],"properties":{
            "op":{"type":"string","enum":["UPDATE_PROMPT","SET_NODE_CONFIG","ADD_NODE","REMOVE_NODE","CHANGE_MODEL","SET_PARAM","SET_MEMORY_BACKEND","REUSE_MODULE","CREATE_CODE_MODULE"]},
            "name":{"type":"string"},"description":{"type":"string"},"source":{"type":"string"},"operation":{"type":"string"},
            "geneId":{"type":["string","null"]},"key":{"type":"string"},"value":{},"afterGeneId":{"type":"string"},
            "model":{"type":"string"},"backend":{"type":"string"},"moduleId":{"type":"string"},"version":{"type":"integer"},
            "segments":{"type":"array","items":{"type":"object","required":["role","text","volatility"],"properties":{
            "role":{"type":"string","enum":["SYSTEM","USER","ASSISTANT"]},"text":{"type":"string"},"volatility":{"type":"integer"}}}},
            "node":{"type":"object","required":["geneId","kind"],"properties":{"geneId":{"type":"string"},"kind":{"type":"string"},
            "promptKey":{"type":["string","null"]},"config":{"type":"object"}}}}}}}}""";

    /** Structured reflection output. */
    public record Reflection(List<String> lessons, List<String> hypotheses, Double expectedImprovement) {
    }

    /** Structured mutation output. */
    public record Proposal(List<Edit> edits, String rationale) {
    }

    private enum Outcome { KEPT, NO_KEEP, FREEZE }

    private final EvolutionStore store;
    private final ObjectiveService objectives;
    private final GenomeService genomes;
    private final GenomeMutator mutator;
    private final ModuleCatalog modules;
    private final RefereeService referee;
    private final AgentRunner agents;
    private final LlmGateway llm;
    private final PromptLibrary prompts;
    private final MemoryService memory;
    private final Supplier<SafetyGate> safety;
    private final TaskBoard tasks;
    private final DecisionService decisionService;
    private final MonitorBus bus;
    private final EvolutionProperties props;
    private final Executor executor;
    private final Map<String, AtomicBoolean> stopFlags = new ConcurrentHashMap<>();
    private final AtomicBoolean recovered = new AtomicBoolean();

    /** Spring constructor; runs execute on virtual threads. */
    @Autowired
    public DefaultEvolutionEngine(EvolutionStore store, ObjectiveService objectives, GenomeService genomes,
                                  GenomeMutator mutator, ModuleCatalog modules, RefereeService referee,
                                  AgentRunner agents, LlmGateway llm, PromptLibrary prompts, MemoryService memory,
                                  ObjectProvider<SafetyGate> safety, TaskBoard tasks, DecisionService decisionService,
                                  MonitorBus bus, EvolutionProperties props) {
        this(store, objectives, genomes, mutator, modules, referee, agents, llm, prompts, memory, safety::getIfAvailable,
                tasks, decisionService, bus, props, r -> Thread.ofVirtual().name("evolution-run").start(r));
    }

    /** Full constructor (tests pass a synchronous or queued executor). */
    public DefaultEvolutionEngine(EvolutionStore store, ObjectiveService objectives, GenomeService genomes,
                                  GenomeMutator mutator, ModuleCatalog modules, RefereeService referee,
                                  AgentRunner agents, LlmGateway llm, PromptLibrary prompts, MemoryService memory,
                                  Supplier<SafetyGate> safety, TaskBoard tasks, DecisionService decisionService,
                                  MonitorBus bus, EvolutionProperties props, Executor executor) {
        this.store = store;
        this.objectives = objectives;
        this.genomes = genomes;
        this.mutator = mutator;
        this.modules = modules;
        this.referee = referee;
        this.agents = agents;
        this.llm = llm;
        this.prompts = prompts;
        this.memory = memory;
        this.safety = safety;
        this.tasks = tasks;
        this.decisionService = decisionService;
        this.bus = bus;
        this.props = props;
        this.executor = executor;
    }

    /** Edit budget of a generation: max(1, round(editBudget * budgetDecay^generation)). */
    public static int editBudget(EvolutionRequest req, int generation) {
        return EvolutionGate.editBudget(req.editBudget(), req.budgetDecay(), generation);
    }

    @Override
    public synchronized String start(EvolutionRequest req) {
        Objective objective = objectives.resolve(req.goalId(), req.objectiveId());
        var existing = store.findRunning(req.goalId(), req.agentId(), objective.id());
        if (existing.isPresent()) {
            return existing.get().runId();
        }
        if (!referee.isLocked(req.goalId())) {
            throw new MobiusException(ErrorCode.CONFLICT, "criteria of goal " + req.goalId() + " are not locked");
        }
        Genome baseline = genomes.active(req.agentId());
        if (baseline == null) {
            throw MobiusException.notFound("active genome of agent", req.agentId());
        }
        EvolutionRequest cfg = req.withObjective(objective.id());
        String lineageId = req.goalId() + ":" + objective.id() + ":" + req.agentId();
        requireUnlocked(lineageId, req.goalId(), req.agentId(),
                cfg.boardId() == null || cfg.boardId().isBlank() ? "goal:" + req.goalId() : cfg.boardId());
        Instant now = Instant.now();
        EvolutionStatus run = new EvolutionStatus(Ids.newId("evo"), req.goalId(), req.projectId(), req.agentId(),
                objective.id(), lineageId, RunStatus.RUNNING, 0,
                baseline.id(), cfg, "started", now, now);
        store.insertRun(run, ACTOR);
        stopFlags.put(run.runId(), new AtomicBoolean());
        emit(run, EventType.STATE_CHANGE, "evolution run started", Map.of("baseline", baseline.id()));
        executor.execute(() -> loop(run.runId()));
        return run.runId();
    }

    @Override
    public void stop(String runId) {
        EvolutionStatus run = status(runId);
        AtomicBoolean flag = stopFlags.get(runId);
        if (flag != null) {
            flag.set(true);
        } else if (run.status() == RunStatus.RUNNING) {
            store.updateRun(run.with(RunStatus.STOPPED, run.generation(), "stopped (no live loop)"), ACTOR);
        }
    }

    @Override
    public EvolutionStatus status(String runId) {
        return store.run(runId).orElseThrow(() -> MobiusException.notFound("evolution run", runId));
    }

    /** Resumes runs left RUNNING by a previous process once the application is ready. */
    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        resumeRunning();
    }

    /** Resumes (or marks STOPPED when impossible) individual runs left RUNNING; effective once per engine. */
    public synchronized void resumeRunning() {
        if (!recovered.compareAndSet(false, true)) {
            return;
        }
        for (EvolutionStatus run : store.running()) {
            if (run.agentId().startsWith("team:")) {
                continue;
            }
            try {
                String blocker = !referee.isLocked(run.goalId()) ? "criteria of goal are not locked"
                        : genomes.active(run.agentId()) == null ? "agent has no active genome" : null;
                if (blocker != null) {
                    finish(run, RunStatus.STOPPED, run.generation(), "not resumable after restart: " + blocker);
                } else if (stopFlags.putIfAbsent(run.runId(), new AtomicBoolean()) == null) {
                    emit(run, EventType.STATE_CHANGE, "evolution run resumed at generation " + run.generation(),
                            Map.of());
                    executor.execute(() -> loop(run.runId()));
                }
            } catch (RuntimeException e) {
                log.warn("Resuming evolution run {} failed: {}", run.runId(), e.getMessage());
            }
        }
    }

    /**
     * HELD_OUT comparison, accounted per lineage: within the allowance it evaluates, records the genomes checked and
     * locks the lineage; beyond it, returns the last stored comparison and asks the user to approve another check.
     */
    @Override
    public synchronized FinalComparison finalComparison(String goalId, String agentId) {
        EvolutionStatus run = store.runs(goalId).stream().filter(r -> r.agentId().equals(agentId))
                .reduce((a, b) -> b).orElseThrow(() -> MobiusException.notFound("evolution run for agent", agentId));
        Genome current = genomes.active(agentId);
        if (current == null) {
            throw MobiusException.notFound("active genome of agent", agentId);
        }
        HeldOutLedger ledger = resolveCheckApproval(store.heldOut(run.lineageId())
                .orElse(HeldOutLedger.empty(run.lineageId(), goalId, agentId)));
        int keeps = keeps(goalId, run.lineageId());
        int checks = ledger.checks() + 1;
        boolean reused = ledger.checks() > 0 && keeps > ledger.keepsAtLastCheck();
        int allowed = props.maxHeldOutChecks() + ledger.extraAllowance();
        if (ledger.lastComparison() != null && ledger.evaluations() >= allowed) {
            String decisionId = ledger.checkDecisionId();
            Map<String, Object> context = heldOutContext(run, checks, allowed);
            if (decisionId == null) {
                decisionId = decisionId(decisionService.request(board(run), ACTOR,
                        "Held-out check limit (" + allowed + ") reached for lineage " + run.lineageId()
                                + ": approve one more HELD_OUT evaluation?", HELD_OUT_OPTIONS, context));
            }
            FinalComparison fc = ledger.lastComparison().withAccounting(checks, reused);
            store.saveHeldOut(ledger.withCheck(checks, ledger.evaluations(), ledger.checkedGenomeIds(),
                    ledger.keepsAtLastCheck(), fc, decisionId), ACTOR);
            context.put("decisionId", decisionId);
            emit(run, EventType.USER_ESCALATION, "held-out check refused: limit reached, returned last comparison",
                    context);
            return fc;
        }
        try (Span span = bus.start(SourceKind.EVOLUTION, run.runId(), agentId, "final HELD_OUT comparison")) {
            EvaluationReport base = referee.evaluate(goalId, run.baselineGenomeId(), Split.HELD_OUT,
                    runner(run, -1, run.baselineGenomeId(), Split.HELD_OUT));
            EvaluationReport cur = current.id().equals(run.baselineGenomeId()) ? base
                    : referee.evaluate(goalId, current.id(), Split.HELD_OUT,
                    runner(run, -1, current.id(), Split.HELD_OUT));
            store.saveFitness(run.baselineGenomeId(), run.objectiveId(), Split.HELD_OUT, base.overall());
            store.saveFitness(current.id(), run.objectiveId(), Split.HELD_OUT, cur.overall());
            FinalComparison fc = new FinalComparison(goalId, agentId, run.baselineGenomeId(), current.id(),
                    base.overall(), cur.overall(), base.byCategory(), cur.byCategory(), checks, reused);
            List<String> checked = new ArrayList<>(ledger.checkedGenomeIds());
            for (String id : List.of(run.baselineGenomeId(), current.id())) {
                if (!checked.contains(id)) {
                    checked.add(id);
                }
            }
            store.saveHeldOut(ledger.withCheck(checks, ledger.evaluations() + 1, checked, keeps, fc, null), ACTOR);
            span.event(EventType.EVOLUTION, current.id(), "final comparison", Json.write(fc));
            emit(run, EventType.STATE_CHANGE, "held-out check " + checks + " evaluated; lineage locked",
                    heldOutContext(run, checks, allowed));
            return fc;
        }
    }

    /** Applies an answered "approve another check" decision: approval grants one more evaluation. */
    private HeldOutLedger resolveCheckApproval(HeldOutLedger ledger) {
        String answer = answer(ledger.checkDecisionId());
        if (answer == null) {
            return ledger;
        }
        HeldOutLedger next = ledger.withAllowance(ledger.extraAllowance() + (APPROVE.equals(answer) ? 1 : 0), null);
        store.saveHeldOut(next, ACTOR);
        return next;
    }

    /** Throws CONFLICT while a held-out-checked lineage awaits user approval; unlocks once approved. */
    private void requireUnlocked(String lineageId, String goalId, String agentId, String boardId) {
        HeldOutLedger ledger = store.heldOut(lineageId).orElse(null);
        if (ledger == null || !ledger.locked()) {
            return;
        }
        String answer = answer(ledger.unlockDecisionId());
        if (APPROVE.equals(answer)) {
            store.saveHeldOut(ledger.withLock(false, null), ACTOR);
            bus.emit(MonitorEvent.of(SourceKind.EVOLUTION, lineageId, agentId, EventType.STATE_CHANGE,
                    "held-out lock released by user approval").withTarget(lineageId));
            return;
        }
        String decisionId = answer == null ? ledger.unlockDecisionId() : null;
        if (decisionId == null) {
            Map<String, Object> context = new LinkedHashMap<>();
            context.put("lineageId", lineageId);
            context.put("goalId", goalId);
            context.put("agentId", agentId);
            context.put("heldOutChecks", ledger.checks());
            decisionId = decisionId(decisionService.request(boardId, ACTOR, "Lineage " + lineageId
                    + " was checked on HELD_OUT: approve further evolution (later checks count as reuse)?",
                    HELD_OUT_OPTIONS, context));
            store.saveHeldOut(ledger.withLock(true, decisionId), ACTOR);
            bus.emit(MonitorEvent.of(SourceKind.EVOLUTION, lineageId, agentId, EventType.USER_ESCALATION,
                    "evolution blocked: lineage is held-out locked").withTarget(lineageId)
                    .withPayload(Json.write(context)));
        }
        throw new MobiusException(ErrorCode.CONFLICT, "lineage " + lineageId
                + " is held-out locked; approve decision " + decisionId + " to evolve further");
    }

    /** Answer of an ANSWERED decision, or null when absent, open or expired. */
    private String answer(String decisionId) {
        if (decisionId == null) {
            return null;
        }
        return decisionService.await(decisionId, Duration.ZERO).map(UserDecision::answer).orElse(null);
    }

    private static String decisionId(UserDecision d) {
        return d == null ? null : d.id();
    }

    /** KEEP decisions recorded for all runs of a lineage. */
    private int keeps(String goalId, String lineageId) {
        Set<String> runIds = new HashSet<>();
        for (EvolutionStatus r : store.runs(goalId)) {
            if (r.lineageId().equals(lineageId)) {
                runIds.add(r.runId());
            }
        }
        return (int) store.decisions(goalId).stream()
                .filter(d -> d.decision() == EvolutionDecision.Verdict.KEEP && runIds.contains(d.runId())).count();
    }

    private static Map<String, Object> heldOutContext(EvolutionStatus run, int checks, int allowed) {
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("lineageId", run.lineageId());
        context.put("goalId", run.goalId());
        context.put("agentId", run.agentId());
        context.put("heldOutChecks", checks);
        context.put("allowedEvaluations", allowed);
        return context;
    }

    @Override
    public List<EvolutionDecision> decisions(String goalId) {
        return store.decisions(goalId);
    }

    @Override
    public EvolutionTree tree(String goalId) {
        Map<String, EvolutionDecision> byCandidate = new HashMap<>();
        for (EvolutionDecision d : store.decisions(goalId)) {
            byCandidate.putIfAbsent(d.candidateId(), d);
        }
        List<EvolutionTree.Lineage> lineages = new ArrayList<>();
        for (EvolutionStatus run : store.runs(goalId)) {
            List<EvolutionTree.Node> nodes = new ArrayList<>();
            nodes.add(node(run.baselineGenomeId(), null, 0, null, "baseline"));
            for (EvolutionCandidate c : store.candidates(run.runId())) {
                EvolutionDecision d = byCandidate.get(c.id());
                String summary = String.join("; ", c.edits().stream().map(Edit::summary).toList());
                if (c.candidateGenomeId() == null) {
                    // A candidate denied before a genome existed still belongs in the tree; it is keyed by its
                    // candidate id so that it is a distinct, childless node rather than another null-id root.
                    nodes.add(new EvolutionTree.Node(c.id(), c.parentGenomeId(), c.generation() + 1,
                            c.status().name(), Map.of(), null, summary));
                } else {
                    nodes.add(node(c.candidateGenomeId(), c.parentGenomeId(), c.generation() + 1,
                            d == null ? null : d.decision().name(), summary));
                }
            }
            lineages.add(new EvolutionTree.Lineage(run.lineageId(), run.runId(), run.agentId(), run.objectiveId(),
                    run.status(), nodes));
        }
        return new EvolutionTree(goalId, lineages);
    }

    private EvolutionTree.Node node(String genomeId, String parentId, int generation, String decision, String summary) {
        String state = null;
        try {
            Genome g = genomes.get(genomeId);
            if (g != null) {
                parentId = parentId == null ? g.parentId() : parentId;
                generation = g.generation();
                state = g.state().name();
            }
        } catch (MobiusException e) {
            state = "UNKNOWN";
        }
        return new EvolutionTree.Node(genomeId, parentId, generation, state, store.fitness(genomeId, Split.VALIDATION),
                decision, summary);
    }

    private void loop(String runId) {
        EvolutionStatus run = status(runId);
        Span span = bus.start(SourceKind.EVOLUTION, runId, run.agentId(), "evolution run " + run.lineageId());
        try {
            EvolutionStatus end = runLoop(run);
            span.ok(end.status() + ": " + end.message());
        } catch (RuntimeException e) {
            log.warn("Evolution run {} failed", runId, e);
            EvolutionStatus current = store.run(runId).orElse(run);
            store.updateRun(current.with(RunStatus.FAILED, current.generation(), String.valueOf(e.getMessage())), ACTOR);
            span.fail(e);
        } finally {
            stopFlags.remove(runId);
        }
    }

    private EvolutionStatus runLoop(EvolutionStatus run) {
        EvolutionRequest cfg = run.config();
        // Every candidate of the goal, not just this run's: a new run otherwise reflects on the same parent and
        // proposes the same already-failed edits again.
        Set<String> seen = new HashSet<>();
        store.candidatesForGoal(run.goalId()).forEach(c -> seen.add(c.editsHash()));
        Map<String, EvaluationReport> cache = new HashMap<>();
        int strikes = 0;
        for (int gen = run.generation(); gen < cfg.maxGenerations(); gen++) {
            AtomicBoolean flag = stopFlags.get(run.runId());
            if (flag != null && flag.get()) {
                return finish(run, RunStatus.STOPPED, gen, "stopped by request");
            }
            run = run.with(RunStatus.RUNNING, gen, "generation " + gen);
            store.updateRun(run, ACTOR);
            String[] reason = new String[1];
            Outcome outcome = generation(run, gen, seen, cache, reason);
            if (outcome == Outcome.FREEZE) {
                return escalate(run, gen + 1, "referee advised FREEZE_LINEAGE: " + reason[0]);
            }
            strikes = outcome == Outcome.KEPT ? 0 : strikes + 1;
            if (strikes >= props.stagnationStrikes()) {
                return escalate(run, gen + 1, strikes + " generations without improvement (last: " + reason[0] + ")");
            }
        }
        return finish(run, RunStatus.FINISHED, cfg.maxGenerations(), "max generations reached");
    }

    private EvolutionStatus finish(EvolutionStatus run, RunStatus status, int gen, String message) {
        EvolutionStatus done = run.with(status, gen, message);
        store.updateRun(done, ACTOR);
        emit(done, EventType.STATE_CHANGE, "evolution " + status + ": " + message, Map.of());
        return done;
    }

    private EvolutionStatus escalate(EvolutionStatus run, int gen, String why) {
        EvolutionStatus done = finish(run, RunStatus.ESCALATED, gen, why);
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("runId", run.runId());
        context.put("goalId", run.goalId());
        context.put("agentId", run.agentId());
        context.put("objectiveId", run.objectiveId());
        context.put("reason", why);
        decisionService.request(board(run), ACTOR, "Evolution stalled: continue / re-plan / stop?", STALL_OPTIONS,
                context);
        emit(done, EventType.USER_ESCALATION, "evolution stalled: " + why, context);
        return done;
    }

    private Outcome generation(EvolutionStatus run, int gen, Set<String> seen, Map<String, EvaluationReport> cache,
                               String[] reason) {
        EvolutionRequest cfg = run.config();
        Genome parent = genomes.active(run.agentId());
        TaskItem task = tasks.add(board(run), "Evolve " + run.agentId() + " gen " + gen,
                "Lineage " + run.lineageId() + ", run " + run.runId(), ACTOR);
        tasks.start(task.id(), ACTOR);
        try (Span span = bus.start(SourceKind.EVOLUTION, run.runId(), run.agentId(), "generation " + gen)) {
            EvaluationReport parentTrain = evaluate(run, parent.id(), Split.TRAIN, gen, cache);
            EvaluationReport parentVal = evaluate(run, parent.id(), Split.VALIDATION, gen, cache);
            Reflection reflection = reflect(run, parent, parentTrain);
            writeLessons(run, reflection);
            int budget = editBudget(cfg, gen);
            Proposal proposal = mutate(run, parent, reflection, budget);
            List<Edit> edits = proposal.edits() == null ? List.of() : proposal.edits();
            if (edits.isEmpty()) {
                return noKeep(task, reason, "mutation proposed no edits");
            }
            if (edits.size() > budget) {
                span.event(EventType.LOG, parent.id(), "truncated " + edits.size() + " edits to budget " + budget, null);
                edits = List.copyOf(edits.subList(0, budget));
            }
            String hash = Json.sha256(edits);
            if (!seen.add(hash)) {
                span.event(EventType.EVOLUTION, parent.id(), "duplicate edit set (stagnation strike)", Json.write(edits));
                return noKeep(task, reason, "duplicate edits");
            }
            EvolutionCandidate cand = new EvolutionCandidate(Ids.newId("cand"), run.runId(), gen, parent.id(), null,
                    edits, budget, hash, CandidateStatus.PROPOSED, Instant.now());
            store.insertCandidate(cand, ACTOR);
            if (criticRejects(run, edits, parentTrain)) {
                store.updateCandidate(cand.with(CandidateStatus.REJECTED_CRITIC, null), ACTOR);
                span.event(EventType.EVOLUTION, parent.id(), "critic rejected edits as task-specific", null);
                return noKeep(task, reason, "critic: edits look task-specific");
            }
            String denied = safetyDenial(run, edits);
            if (denied != null) {
                store.updateCandidate(cand.with(CandidateStatus.DENIED, null), ACTOR);
                return noKeep(task, reason, "safety: " + denied);
            }
            Genome draft;
            try {
                draft = mutator.apply(parent, edits, ACTOR);
            } catch (MobiusException e) {
                store.updateCandidate(cand.with(CandidateStatus.DENIED, null), ACTOR);
                return noKeep(task, reason, "invalid edits: " + e.getMessage());
            }
            Genome saved = genomes.save(draft, ACTOR, "evolution " + run.runId() + " gen " + gen + ": "
                    + proposal.rationale());
            genomes.setState(saved.id(), LifecycleState.EVALUATING, ACTOR, "evaluating on VALIDATION");
            cand = cand.with(CandidateStatus.PROPOSED, saved.id());
            store.updateCandidate(cand, ACTOR);
            EvaluationReport candVal = evaluate(run, saved.id(), Split.VALIDATION, gen, cache);
            cand = cand.with(CandidateStatus.EVALUATED, saved.id());
            store.updateCandidate(cand, ACTOR);

            // A candidate that errored on every task is broken, not boastful: comparing the reflection's forecast
            // with its 0.0 would freeze the lineage over a mechanical defect, so the referee only judges
            // self-assessment when the candidate actually produced answers.
            boolean broken = candVal.tasks() > 0 && candVal.failures() == candVal.tasks();
            double claimed = parentVal.overall() + (reflection.expectedImprovement() == null ? 0
                    : reflection.expectedImprovement());
            RefereeAdvisory advisory = broken ? null
                    : referee.checkSelfAssessment(run.goalId(), saved.id(), claimed, candVal.overall());
            boolean freeze = advisory != null && "FREEZE_LINEAGE".equals(advisory.recommendedRestriction());
            Double costRatio = parentVal.costUsd() > 0 ? candVal.costUsd() / parentVal.costUsd() : null;
            String gateFailure = gate(cfg, parentVal, candVal);
            boolean keep = gateFailure == null && !freeze;
            String why = freeze ? "referee advisory: " + advisory.message()
                    : broken ? "candidate failed every task (" + candVal.failures() + "/" + candVal.tasks() + ")"
                    : keep ? String.format("improved %.4f -> %.4f", parentVal.overall(), candVal.overall()) : gateFailure;
            if (keep) {
                genomes.activate(saved.id(), ACTOR, why);
                genomes.setState(parent.id(), LifecycleState.RETIRED, ACTOR, "superseded by " + saved.id());
                store.updateCandidate(cand.with(CandidateStatus.KEPT, saved.id()), ACTOR);
            } else {
                genomes.setState(saved.id(), LifecycleState.ROLLED_BACK, ACTOR, why);
                store.updateCandidate(cand.with(CandidateStatus.ROLLED_BACK, saved.id()), ACTOR);
            }
            EvolutionDecision decision = new EvolutionDecision(Ids.newId("dec"), cand.id(), run.goalId(), run.runId(),
                    parentVal.overall(), candVal.overall(), parentVal.byCategory(), candVal.byCategory(), costRatio,
                    keep ? EvolutionDecision.Verdict.KEEP : EvolutionDecision.Verdict.ROLLBACK, why,
                    "locked:" + run.goalId(), advisory == null ? null : advisory.id(), Instant.now());
            store.insertDecision(decision);
            span.event(EventType.EVOLUTION, saved.id(), decision.decision() + ": " + why, Json.write(decision));
            reason[0] = why;
            if (keep) {
                tasks.complete(task.id(), ACTOR, "KEEP " + saved.id() + ": " + why);
            } else {
                tasks.fail(task.id(), ACTOR, "ROLLBACK " + saved.id() + ": " + why);
            }
            return freeze ? Outcome.FREEZE : keep ? Outcome.KEPT : Outcome.NO_KEEP;
        } catch (RuntimeException e) {
            tasks.fail(task.id(), ACTOR, "error: " + e.getMessage());
            throw e;
        }
    }

    private Outcome noKeep(TaskItem task, String[] reason, String why) {
        reason[0] = why;
        tasks.fail(task.id(), ACTOR, why);
        return Outcome.NO_KEEP;
    }

    /** Returns null when the candidate passes, otherwise the rollback reason. */
    private String gate(EvolutionRequest cfg, EvaluationReport parent, EvaluationReport cand) {
        return EvolutionGate.check(props, cfg, parent, cand);
    }

    private EvaluationReport evaluate(EvolutionStatus run, String genomeId, Split split, int gen,
                                      Map<String, EvaluationReport> cache) {
        String key = genomeId + "|" + split;
        EvaluationReport cached = cache.get(key);
        if (cached != null) {
            return cached;
        }
        EvaluationReport report = referee.evaluate(run.goalId(), genomeId, split, runner(run, gen, genomeId, split));
        cache.put(key, report);
        store.saveFitness(genomeId, run.objectiveId(), split, report.overall());
        if (split == Split.VALIDATION) {
            genomes.recordScore(genomeId, run.objectiveId(), report.overall());
        }
        return report;
    }

    /** Referee runner; HELD_OUT invocations carry {@link #SEALED_KEY} and a per-evaluation nonce in their id. */
    private CandidateRunner runner(EvolutionStatus run, int gen, String genomeId, Split split) {
        // sealed runs persist no output, so a replayed id would score the stored placeholder: never reuse one
        String nonce = split == Split.HELD_OUT ? "|" + Ids.newId("hev") : "";
        return (taskId, input) -> {
            String invocationId = refereeInvocationId(run.runId(), gen, taskId, genomeId, nonce);
            Span current = Span.current();
            AgentRunResult r = agents.runGenome(genomeId, new AgentInvocation(invocationId,
                    current == null ? run.runId() : current.traceId(), sealed(input, split), "evolution"));
            if (!r.ok()) {
                throw new MobiusException(ErrorCode.EXTERNAL_FAILURE, "candidate run " + r.status() + ": " + r.error());
            }
            return r.output();
        };
    }

    /** Deterministic agent_run invocation id of one referee task run; {@code nonce} is "" except for HELD_OUT. */
    public static String refereeInvocationId(String runId, int gen, String taskId, String genomeId, String nonce) {
        return "inv_" + Json.sha256Hex(runId + "|" + gen + "|" + taskId + "|" + genomeId + nonce).substring(0, 24);
    }

    /** Adds {@code "__sealed": true} to HELD_OUT inputs; other splits pass through unchanged. */
    static Map<String, Object> sealed(Map<String, Object> input, Split split) {
        if (split != Split.HELD_OUT) {
            return input;
        }
        Map<String, Object> out = new LinkedHashMap<>(input == null ? Map.of() : input);
        out.put(SEALED_KEY, true);
        return out;
    }

    /** Memory group of a run's lessons: the project, or the goal when the run has no project. */
    static String lessonGroup(EvolutionStatus run) {
        return run.projectId() == null || run.projectId().isBlank() ? run.goalId() : run.projectId();
    }

    private Reflection reflect(EvolutionStatus run, Genome parent, EvaluationReport train) {
        List<String> known = new ArrayList<>();
        try {
            List<MemoryHit> hits = memory.search(run.agentId(), new MemoryQuery(
                    "lessons for " + parent.role() + ": " + parent.description(), List.of(MemoryScope.GROUP),
                    List.of(lessonGroup(run)), List.of("LESSON"), props.lessonLimit(), false));
            hits.forEach(h -> known.add(h.note().body()));
        } catch (RuntimeException e) {
            log.warn("Lesson search failed for run {}: {}", run.runId(), e.getMessage());
        }
        List<Map<String, Object>> feedback = new ArrayList<>();
        for (TaskFeedback f : train.feedback() == null ? List.<TaskFeedback>of() : train.feedback()) {
            feedback.add(Map.of("taskId", f.taskId(), "score", f.score(),
                    "failedCriteria", f.failedCriteria() == null ? List.of() : f.failedCriteria()));
        }
        Map<String, Object> vars = new HashMap<>();
        vars.put("genome", Json.write(parent));
        vars.put("lessons", known.isEmpty() ? "(none yet)" : String.join("\n- ", known));
        vars.put("trainScore", String.format("%.4f", train.overall()));
        vars.put("feedback", Json.write(feedback));
        Reflection r = llm.chatStructured(request(run, REFLECT_PROMPT, vars), REFLECT_SCHEMA, Reflection.class);
        return new Reflection(r.lessons() == null ? List.of() : r.lessons(),
                r.hypotheses() == null ? List.of() : r.hypotheses(), r.expectedImprovement());
    }

    private void writeLessons(EvolutionStatus run, Reflection reflection) {
        for (String lesson : reflection.lessons()) {
            if (lesson == null || lesson.isBlank()) {
                continue;
            }
            try {
                memory.write(ACTOR, run.agentId(), new MemoryWrite(MemoryScope.GROUP, lessonGroup(run), "LESSON",
                        lesson.length() > 80 ? lesson.substring(0, 80) : lesson, lesson,
                        List.of("evolution", run.goalId()), List.of(), run.runId(), 0.7));
            } catch (RuntimeException e) {
                log.warn("Lesson write failed for run {}: {}", run.runId(), e.getMessage());
            }
        }
    }

    private Proposal mutate(EvolutionStatus run, Genome parent, Reflection reflection, int budget) {
        List<String> available = new ArrayList<>();
        try {
            for (ai.mobiuslab.genome.ModuleDef m : modules.search(null, null, 10)) {
                available.add(m.moduleId() + "@" + m.version() + " (" + m.kind() + "): " + m.description());
            }
        } catch (RuntimeException e) {
            log.warn("Module search failed: {}", e.getMessage());
        }
        Map<String, Object> vars = new HashMap<>();
        vars.put("genome", Json.write(parent));
        vars.put("modules", (available.isEmpty() ? "(none)" : String.join("\n", available)) + codeModuleHint());
        vars.put("lessons", Json.write(reflection.lessons()));
        vars.put("hypotheses", Json.write(reflection.hypotheses()));
        vars.put("editBudget", budget);
        vars.put("tried", triedSoFar(run.goalId()));
        // the mutate prompt mentions the literal placeholder "{{variables}}" in its instructions
        vars.put("variables", "{{variables}}");
        return llm.chatStructured(request(run, MUTATE_PROMPT, vars), MUTATE_SCHEMA, Proposal.class);
    }

    /** How many past candidates the mutation step is shown. */
    private static final int TRIED_SHOWN = 8;

    /** Edits already evaluated for this goal with the referee's measured score, newest last; "(none)" at the start. */
    private String triedSoFar(String goalId) {
        Map<String, EvolutionDecision> byCandidate = new HashMap<>();
        List<EvolutionCandidate> history;
        try {
            store.decisions(goalId).forEach(d -> byCandidate.put(d.candidateId(), d));
            history = store.candidatesForGoal(goalId);
        } catch (RuntimeException e) {
            log.warn("Candidate history unavailable for {}: {}", goalId, e.getMessage());
            return "(none)";
        }
        if (history.isEmpty()) {
            return "(none)";
        }
        StringBuilder sb = new StringBuilder();
        for (EvolutionCandidate c : history.subList(Math.max(0, history.size() - TRIED_SHOWN), history.size())) {
            EvolutionDecision d = byCandidate.get(c.id());
            sb.append("- ").append(Json.write(c.edits())).append(" -> ");
            sb.append(d == null ? c.status().name()
                    : String.format(Locale.ROOT, "%s, measured %.3f vs parent %.3f (%s)", d.decision(),
                            d.candidateScore(), d.parentScore(), d.reason()));
            sb.append('\n');
        }
        return sb.toString();
    }

    /** Text of the CREATE_CODE_MODULE explanation prompt appended to the module list (empty when not seeded). */
    private String codeModuleHint() {
        try {
            PromptTemplate t = prompts.latest(CODE_MODULE_PROMPT);
            if (t == null) {
                return "";
            }
            StringBuilder sb = new StringBuilder("\n\n");
            for (ChatMessage m : prompts.render(CODE_MODULE_PROMPT, t.version(), Map.of())) {
                sb.append(m.content()).append('\n');
            }
            return sb.toString();
        } catch (RuntimeException e) {
            log.debug("code-module hint unavailable: {}", e.toString());
            return "";
        }
    }

    private ChatRequest request(EvolutionStatus run, String key, Map<String, Object> vars) {
        PromptTemplate t = prompts.latest(key);
        List<ChatMessage> messages = prompts.render(key, t.version(), vars);
        return ChatRequest.of("evolution", run.agentId(), messages).withPrompt(key, t.version())
                .withThinking(true).withMaxTokens(ChatRequest.REASONING_MAX_TOKENS);
    }

    /** True when the anti-overfit critic flags the edits; any Decision failure counts as not rejected. */
    private boolean criticRejects(EvolutionStatus run, List<Edit> edits, EvaluationReport train) {
        LinkedHashMap<String, DecisionQuestion> questions = new LinkedHashMap<>();
        questions.put("overfit", new DecisionQuestion.Noul(
                "Do these edits hard-code task-specific answers or leak expected outputs?",
                Map.of("true", "edits embed task ids, literal expected outputs or answers for particular inputs",
                        "false", "edits change general, reusable mechanisms")));
        List<String> taskIds = train.feedback() == null ? List.of()
                : train.feedback().stream().map(TaskFeedback::taskId).toList();
        try {
            DecisionResult result = llm.decide(new DecisionRequest("evolution", run.agentId(), null,
                    Map.of("edits", edits, "trainTaskIds", taskIds), questions));
            Double p = result.answer("overfit").noul();
            return p != null && p > props.criticThreshold();
        } catch (RuntimeException e) {
            log.warn("Overfit critic failed for run {}; treating as not rejected: {}", run.runId(), e.getMessage());
            emit(run, EventType.LOG, "overfit critic unavailable, not rejected: " + e.getMessage(), Map.of());
            return false;
        }
    }

    /** Returns null when allowed, otherwise a denial reason. */
    private String safetyDenial(EvolutionStatus run, List<Edit> edits) {
        SafetyGate gate = safety.get();
        if (gate == null) {
            return null;
        }
        try {
            SafetyVerdict v = gate.require(ActionProposal.of(ACTOR, ActionKind.GENOME_CHANGE, run.agentId(),
                    "evolution candidate for lineage " + run.lineageId(), Json.write(edits)));
            return v == null || v.allowed() ? null : v.decision() + " " + v.reasons();
        } catch (RuntimeException e) {
            log.warn("Safety review failed for run {}; denying candidate: {}", run.runId(), e.getMessage());
            return e.getMessage();
        }
    }

    private static String board(EvolutionStatus run) {
        return EvolutionGate.board(run);
    }

    private void emit(EvolutionStatus run, EventType type, String summary, Map<String, ?> payload) {
        bus.emit(MonitorEvent.of(SourceKind.EVOLUTION, run.runId(), run.agentId(), type, summary)
                .withTarget(run.lineageId()).withPayload(Json.write(payload)));
    }
}
