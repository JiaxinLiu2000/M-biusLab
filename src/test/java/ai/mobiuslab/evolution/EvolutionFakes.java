package ai.mobiuslab.evolution;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.genome.EdgeGene;
import ai.mobiuslab.genome.Genome;
import ai.mobiuslab.genome.GenomeService;
import ai.mobiuslab.genome.LifecycleState;
import ai.mobiuslab.genome.ModelAssignment;
import ai.mobiuslab.genome.ModuleCatalog;
import ai.mobiuslab.genome.ModuleDef;
import ai.mobiuslab.genome.NodeGene;
import ai.mobiuslab.genome.NodeKind;
import ai.mobiuslab.llm.ChatMessage;
import ai.mobiuslab.llm.ChatRequest;
import ai.mobiuslab.llm.ChatResult;
import ai.mobiuslab.llm.DecisionAnswer;
import ai.mobiuslab.llm.DecisionRequest;
import ai.mobiuslab.llm.DecisionResult;
import ai.mobiuslab.llm.LlmGateway;
import ai.mobiuslab.memory.MemoryBackend;
import ai.mobiuslab.memory.MemoryHit;
import ai.mobiuslab.memory.MemoryNote;
import ai.mobiuslab.memory.MemoryQuery;
import ai.mobiuslab.memory.MemoryService;
import ai.mobiuslab.memory.MemoryWrite;
import ai.mobiuslab.prompt.PromptLibrary;
import ai.mobiuslab.prompt.PromptSegment;
import ai.mobiuslab.prompt.PromptTemplate;
import ai.mobiuslab.runtime.AgentInvocation;
import ai.mobiuslab.runtime.AgentRunResult;
import ai.mobiuslab.runtime.AgentRunner;
import ai.mobiuslab.safety.referee.CandidateRunner;
import ai.mobiuslab.safety.referee.CriteriaSpec;
import ai.mobiuslab.safety.referee.EvaluationReport;
import ai.mobiuslab.safety.referee.RefereeAdvisory;
import ai.mobiuslab.safety.referee.RefereeService;
import ai.mobiuslab.safety.referee.Split;
import ai.mobiuslab.safety.referee.TaskCase;
import ai.mobiuslab.safety.referee.TaskFeedback;
import ai.mobiuslab.tasks.DecisionService;
import ai.mobiuslab.tasks.TaskBoard;
import ai.mobiuslab.tasks.TaskDraft;
import ai.mobiuslab.tasks.TaskEvent;
import ai.mobiuslab.tasks.TaskItem;
import ai.mobiuslab.tasks.UserConversationToken;
import ai.mobiuslab.tasks.UserDecision;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** Hand-written fakes for evolution unit tests. */
final class EvolutionFakes {

    private EvolutionFakes() {
    }

    /** INPUT → a → b → OUTPUT genome with the given params. */
    static Genome genome(String id, Map<String, Object> params) {
        List<NodeGene> nodes = List.of(
                new NodeGene("in", null, 0, NodeKind.INPUT, null, null, null),
                new NodeGene("a", null, 0, NodeKind.LLM, "p.a", 1, null),
                new NodeGene("b", null, 0, NodeKind.LLM, "p.b", 1, null),
                new NodeGene("out", null, 0, NodeKind.OUTPUT, null, null, null));
        List<EdgeGene> edges = List.of(new EdgeGene("in", "a", null), new EdgeGene("a", "b", null),
                new EdgeGene("b", "out", null));
        return new Genome(id, "agent1", "lin1", null, 0, "solver", "solves", new ModelAssignment("m1", "m1", null),
                nodes, edges, null, null, null, null, params, LifecycleState.ACTIVE);
    }

    /** In-memory store. */
    static final class Store implements EvolutionStore {
        final List<Objective> objectives = new ArrayList<>();
        final Map<String, EvolutionStatus> runs = new LinkedHashMap<>();
        final Map<String, EvolutionCandidate> candidates = new LinkedHashMap<>();
        final List<EvolutionDecision> decisions = new ArrayList<>();
        final Map<String, Double> fitness = new HashMap<>();

        public synchronized void insertObjective(Objective o, Actor actor) { objectives.add(o); }
        public synchronized List<Objective> objectives(String goalId) {
            return objectives.stream().filter(o -> o.goalId().equals(goalId)).toList();
        }
        public synchronized void insertRun(EvolutionStatus run, Actor actor) { runs.put(run.runId(), run); }
        public synchronized void updateRun(EvolutionStatus run, Actor actor) { runs.put(run.runId(), run); }
        public synchronized Optional<EvolutionStatus> run(String runId) { return Optional.ofNullable(runs.get(runId)); }
        public synchronized Optional<EvolutionStatus> findRunning(String g, String a, String o) {
            return runs.values().stream().filter(r -> r.goalId().equals(g) && r.agentId().equals(a)
                    && r.objectiveId().equals(o) && r.status() == RunStatus.RUNNING).findFirst();
        }
        public synchronized List<EvolutionStatus> runs(String goalId) {
            return runs.values().stream().filter(r -> r.goalId().equals(goalId)).toList();
        }
        public synchronized List<EvolutionStatus> running() {
            return runs.values().stream().filter(r -> r.status() == RunStatus.RUNNING).toList();
        }
        public synchronized void insertCandidate(EvolutionCandidate c, Actor actor) { candidates.put(c.id(), c); }
        public synchronized void updateCandidate(EvolutionCandidate c, Actor actor) { candidates.put(c.id(), c); }
        public synchronized List<EvolutionCandidate> candidates(String runId) {
            return candidates.values().stream().filter(c -> c.runId().equals(runId))
                    .sorted(Comparator.comparingInt(EvolutionCandidate::generation)).toList();
        }
        public synchronized List<EvolutionCandidate> candidatesForGoal(String goalId) {
            Set<String> ids = runs.values().stream().filter(r -> r.goalId().equals(goalId))
                    .map(EvolutionStatus::runId).collect(java.util.stream.Collectors.toSet());
            return candidates.values().stream().filter(c -> ids.contains(c.runId())).toList();
        }
        public synchronized void insertDecision(EvolutionDecision d) { decisions.add(0, d); }
        public synchronized List<EvolutionDecision> decisions(String goalId) {
            return decisions.stream().filter(d -> d.goalId().equals(goalId)).toList();
        }
        public synchronized void saveFitness(String g, String o, Split s, double v) { fitness.put(g + "|" + o + "|" + s, v); }
        public synchronized Map<String, Double> fitness(String genomeId, Split split) {
            Map<String, Double> out = new HashMap<>();
            fitness.forEach((k, v) -> {
                String[] p = k.split("\\|");
                if (p[0].equals(genomeId) && p[2].equals(split.name())) {
                    out.put(p[1], v);
                }
            });
            return out;
        }
        final Map<String, HeldOutLedger> heldOut = new HashMap<>();
        public synchronized Optional<HeldOutLedger> heldOut(String lineageId) {
            return Optional.ofNullable(heldOut.get(lineageId));
        }
        public synchronized void saveHeldOut(HeldOutLedger l, Actor actor) { heldOut.put(l.lineageId(), l); }
    }

    /** In-memory genome service. */
    static final class Genomes implements GenomeService {
        final Map<String, Genome> byId = new ConcurrentHashMap<>();
        final Map<String, String> active = new ConcurrentHashMap<>();
        final AtomicInteger seq = new AtomicInteger();
        final AtomicInteger saves = new AtomicInteger();

        void seed(Genome g) {
            byId.put(g.id(), g);
            active.put(g.agentId(), g.id());
        }

        public Genome save(Genome draft, Actor actor, String reason) {
            saves.incrementAndGet();
            String id = "g" + seq.incrementAndGet();
            Genome g = new Genome(id, draft.agentId(), draft.lineageId(), draft.parentId(), draft.generation(),
                    draft.role(), draft.description(), draft.models(), draft.nodes(), draft.edges(), draft.trigger(),
                    draft.permissions(), draft.memory(), draft.workspace(), draft.params(), LifecycleState.DRAFT);
            byId.put(id, g);
            return g;
        }
        public Genome get(String genomeId) {
            Genome g = byId.get(genomeId);
            if (g == null) {
                throw MobiusException.notFound("genome", genomeId);
            }
            return g;
        }
        public Genome active(String agentId) {
            String id = active.get(agentId);
            return id == null ? null : byId.get(id);
        }
        public void activate(String genomeId, Actor actor, String reason) {
            Genome g = get(genomeId);
            byId.put(genomeId, g.withState(LifecycleState.ACTIVE));
            active.put(g.agentId(), genomeId);
        }
        public Genome rollback(String agentId, Actor actor, String reason) { throw new UnsupportedOperationException(); }
        public void setState(String genomeId, LifecycleState s, Actor actor, String reason) {
            byId.put(genomeId, get(genomeId).withState(s));
        }
        public void recordScore(String genomeId, String objectiveId, double score) { }
        public List<Genome> lineage(String lineageId) { return List.of(); }
        public List<Genome> history(String agentId) { return List.of(); }
    }

    /** Referee whose score is genome param "quality"; category "b" uses param "catB" when present. */
    static final class Referee implements RefereeService {
        final Genomes genomes;
        final List<String> evaluated = new ArrayList<>();
        RefereeAdvisory advisory;

        Referee(Genomes genomes) { this.genomes = genomes; }

        public void lock(String goalId, CriteriaSpec spec, List<TaskCase> tasks, Actor actor) { }
        public boolean isLocked(String goalId) { return true; }
        public List<Map<String, Object>> visibleInputs(String goalId, Split split) { return List.of(); }
        public boolean isHeldOutSample(String sampleId, String sequence) { return false; }
        public synchronized EvaluationReport evaluate(String goalId, String genomeId, Split split, CandidateRunner runner) {
            evaluated.add(genomeId + "|" + split);
            runner.run("t1", Map.of("x", 1));
            Map<String, Object> params = genomes.get(genomeId).params();
            double q = ((Number) params.getOrDefault("quality", 0.5)).doubleValue();
            double b = ((Number) params.getOrDefault("catB", q)).doubleValue();
            int failures = Boolean.TRUE.equals(params.get("broken")) ? 1 : 0;
            return new EvaluationReport(goalId, genomeId, split, q, Map.of("a", q, "b", b), 1, failures, 0.01,
                    Instant.now(), List.of(new TaskFeedback("t1", q, List.of("c1"))));
        }
        public RefereeAdvisory checkSelfAssessment(String goalId, String genomeId, double claimed, double actual) {
            return advisory;
        }
        public List<RefereeAdvisory> advisories(String goalId) { return List.of(); }
    }

    /** Runner that always succeeds. */
    static final class Runner implements AgentRunner {
        public AgentRunResult run(String agentId, AgentInvocation inv) { return runGenome("x", inv); }
        final List<Map<String, Object>> inputs = new java.util.concurrent.CopyOnWriteArrayList<>();
        final List<String> ids = new java.util.concurrent.CopyOnWriteArrayList<>();

        public AgentRunResult runGenome(String genomeId, AgentInvocation inv) {
            inputs.add(inv.input());
            ids.add(inv.invocationId());
            return new AgentRunResult(inv.invocationId(), "agent1", genomeId, AgentRunResult.Status.OK,
                    Map.of("answer", 1), 0, 1, null);
        }
    }

    /** LLM returning scripted edit sets and a fixed critic probability. */
    static final class Llm implements LlmGateway {
        final Deque<List<Edit>> scripted = new ArrayDeque<>();
        List<Edit> repeat;
        double critic = 0.1;
        RuntimeException criticError;
        final AtomicInteger decides = new AtomicInteger();

        public ChatResult chat(ChatRequest request) { throw new UnsupportedOperationException(); }
        @SuppressWarnings("unchecked")
        public synchronized <T> T chatStructured(ChatRequest request, String jsonSchema, Class<T> type) {
            if (type == DefaultEvolutionEngine.Reflection.class) {
                return (T) new DefaultEvolutionEngine.Reflection(List.of("verify outputs"), List.of("h1"), 0.1);
            }
            List<Edit> edits = scripted.isEmpty() ? repeat : scripted.poll();
            return (T) new DefaultEvolutionEngine.Proposal(edits, "because");
        }
        public DecisionResult decide(DecisionRequest request) {
            decides.incrementAndGet();
            if (criticError != null) {
                throw criticError;
            }
            return new DecisionResult("m", Map.of("overfit", new DecisionAnswer("noul", critic, null, null, null, null)),
                    null, 0, 0, "r");
        }
    }

    /** Prompt library returning one static template. */
    static final class Prompts implements PromptLibrary {
        final AtomicInteger proposals = new AtomicInteger();

        public PromptTemplate latest(String key) { return get(key, 1); }
        public PromptTemplate get(String key, int version) {
            return new PromptTemplate(key, version, null, List.of(), List.of(), null, 0, "test", Instant.now());
        }
        public List<ChatMessage> render(String key, int version, Map<String, Object> variables) {
            return List.of(ChatMessage.user(key));
        }
        public PromptTemplate propose(String key, int baseVersion, List<PromptSegment> segments, Actor actor, String reason) {
            proposals.incrementAndGet();
            return get(key, baseVersion + 1);
        }
        public List<PromptTemplate> history(String key) { return List.of(); }
    }

    /** Memory that stores nothing. */
    static final class Memory implements MemoryService {
        final AtomicInteger writes = new AtomicInteger();
        final List<MemoryWrite> written = new java.util.concurrent.CopyOnWriteArrayList<>();
        final List<MemoryQuery> queries = new java.util.concurrent.CopyOnWriteArrayList<>();

        public MemoryNote write(Actor actor, String agentId, MemoryWrite write) {
            writes.incrementAndGet();
            written.add(write);
            return null;
        }
        public List<MemoryHit> search(String agentId, MemoryQuery query) { queries.add(query); return List.of(); }
        public MemoryNote get(String agentId, String noteId) { return null; }
        public void invalidate(Actor actor, String agentId, String noteId, String reason, String supersededBy) { }
        public GraphView graph(Map<String, String> filter) { return new GraphView(List.of(), List.of()); }
        public void registerBackend(MemoryBackend backend, Actor actor) { }
    }

    /** Empty module catalog. */
    static final class Modules implements ModuleCatalog {
        final Map<String, ModuleDef> defs = new HashMap<>();
        final List<String> reused = new ArrayList<>();

        public ModuleDef register(ModuleDef def, Actor actor) { defs.put(def.moduleId() + "@" + def.version(), def); return def; }
        public ModuleDef get(String moduleId, int version) {
            ModuleDef d = defs.get(moduleId + "@" + version);
            if (d == null) {
                throw MobiusException.notFound("module", moduleId);
            }
            return d;
        }
        public List<ModuleDef> search(NodeKind kind, String text, int limit) { return List.copyOf(defs.values()); }
        public void markReused(String moduleId, int version) { reused.add(moduleId + "@" + version); }
    }

    /** Task board counting completes and fails. */
    static final class Tasks implements TaskBoard {
        final AtomicInteger added = new AtomicInteger();
        final AtomicInteger completed = new AtomicInteger();
        final AtomicInteger failed = new AtomicInteger();

        private TaskItem item(String id, String boardId) {
            return new TaskItem(id, boardId, null, "t", null, null, null, null, null, null, 0, false, null, null);
        }
        public TaskItem add(String boardId, String title, String detail, Actor actor) {
            return item("task" + added.incrementAndGet(), boardId);
        }
        public TaskItem start(String taskId, Actor actor) { return item(taskId, "b"); }
        public TaskItem complete(String taskId, Actor actor, String note) { completed.incrementAndGet(); return item(taskId, "b"); }
        public TaskItem fail(String taskId, Actor actor, String reason) { failed.incrementAndGet(); return item(taskId, "b"); }
        public TaskItem strikeAndReplace(String taskId, String t, String d, Actor actor, String reason) { return null; }
        public UserConversationToken openConversation(String boardId, String userSessionId) { return null; }
        public UserConversationToken resolveToken(String boardId, String token) { return null; }
        public void closeConversation(UserConversationToken t) { }
        public List<TaskItem> restructure(UserConversationToken t, List<TaskDraft> newPlan) { return List.of(); }
        public int archiveCompleted(UserConversationToken t) { return 0; }
        public List<TaskItem> board(String boardId, boolean includeArchived) { return List.of(); }
        public List<TaskEvent> eventsSince(String boardId, long afterEventId, int limit) { return List.of(); }
    }

    /** Decision service recording requests. */
    static final class Decisions implements DecisionService {
        final List<String> questions = new ArrayList<>();
        final Map<String, UserDecision> byId = new LinkedHashMap<>();

        public synchronized UserDecision request(String boardId, Actor requester, String question,
                                                 List<String> options, Map<String, Object> context) {
            questions.add(question);
            UserDecision d = new UserDecision("dec" + byId.size(), boardId, requester.asString(), question, options,
                    context, ai.mobiuslab.tasks.DecisionStatus.OPEN, null, null, Instant.now());
            byId.put(d.id(), d);
            return d;
        }
        public synchronized UserDecision answer(String decisionId, String answer, Actor user) {
            UserDecision d = byId.get(decisionId);
            UserDecision a = new UserDecision(d.id(), d.boardId(), d.requestedBy(), d.question(), d.options(),
                    d.context(), ai.mobiuslab.tasks.DecisionStatus.ANSWERED, answer, Instant.now(), d.createdAt());
            byId.put(decisionId, a);
            return a;
        }
        public synchronized Optional<UserDecision> await(String decisionId, Duration timeout) {
            UserDecision d = byId.get(decisionId);
            return d != null && d.status() == ai.mobiuslab.tasks.DecisionStatus.ANSWERED ? Optional.of(d)
                    : Optional.empty();
        }
        public synchronized List<UserDecision> open() {
            return byId.values().stream().filter(d -> d.status() == ai.mobiuslab.tasks.DecisionStatus.OPEN).toList();
        }
    }
}
