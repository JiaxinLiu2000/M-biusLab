package ai.mobiuslab.master;

import ai.mobiuslab.agent.AgentFactory;
import ai.mobiuslab.agent.AgentRecord;
import ai.mobiuslab.agent.FactoryCapability;
import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.Ids;
import ai.mobiuslab.evolution.EvolutionDecision;
import ai.mobiuslab.evolution.EvolutionEngine;
import ai.mobiuslab.evolution.EvolutionRequest;
import ai.mobiuslab.evolution.EvolutionStatus;
import ai.mobiuslab.evolution.EvolutionTree;
import ai.mobiuslab.evolution.FinalComparison;
import ai.mobiuslab.genome.Genome;
import ai.mobiuslab.genome.GenomeService;
import ai.mobiuslab.genome.LifecycleState;
import ai.mobiuslab.llm.ChatMessage;
import ai.mobiuslab.llm.ChatRequest;
import ai.mobiuslab.llm.ChatResult;
import ai.mobiuslab.llm.DecisionRequest;
import ai.mobiuslab.llm.DecisionResult;
import ai.mobiuslab.llm.LlmGateway;
import ai.mobiuslab.llm.UsageReport;
import ai.mobiuslab.memory.MemoryBackend;
import ai.mobiuslab.memory.MemoryHit;
import ai.mobiuslab.memory.MemoryNote;
import ai.mobiuslab.memory.MemoryQuery;
import ai.mobiuslab.memory.MemoryService;
import ai.mobiuslab.memory.MemoryWrite;
import ai.mobiuslab.prompt.PromptLibrary;
import ai.mobiuslab.prompt.PromptSegment;
import ai.mobiuslab.prompt.PromptTemplate;
import ai.mobiuslab.safety.referee.CandidateRunner;
import ai.mobiuslab.safety.referee.CriteriaSpec;
import ai.mobiuslab.safety.referee.EvaluationReport;
import ai.mobiuslab.safety.referee.RefereeAdvisory;
import ai.mobiuslab.safety.referee.RefereeService;
import ai.mobiuslab.safety.referee.Split;
import ai.mobiuslab.safety.referee.TaskCase;
import ai.mobiuslab.tasks.DecisionService;
import ai.mobiuslab.tasks.DecisionStatus;
import ai.mobiuslab.tasks.DisplayStyle;
import ai.mobiuslab.tasks.TaskBoard;
import ai.mobiuslab.tasks.TaskDraft;
import ai.mobiuslab.tasks.TaskEvent;
import ai.mobiuslab.tasks.TaskItem;
import ai.mobiuslab.tasks.TaskStatus;
import ai.mobiuslab.tasks.UserConversationToken;
import ai.mobiuslab.tasks.UserDecision;
import ai.mobiuslab.topology.TeamTopology;
import ai.mobiuslab.topology.TopologyEngine;
import ai.mobiuslab.topology.TopologyService;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/** Hand-written fakes of wave-1 interfaces for master unit tests. */
final class MasterFakes {

    private MasterFakes() {
    }

    /** Shared ordered call log. */
    static final List<String> CALLS = new CopyOnWriteArrayList<>();

    static String text(ChatRequest r) {
        StringBuilder sb = new StringBuilder();
        for (ChatMessage m : r.messages()) {
            sb.append(m.content()).append('\n');
        }
        return sb.toString();
    }

    /** Scriptable LLM gateway. */
    static final class Llm implements LlmGateway {
        Function<ChatRequest, Object> structured = r -> null;
        Function<DecisionRequest, DecisionResult> decision = r -> { throw new IllegalStateException("no decision"); };
        String chatReply = "ok";
        final List<ChatRequest> chats = new CopyOnWriteArrayList<>();

        @Override
        public ChatResult chat(ChatRequest request) {
            chats.add(request);
            return new ChatResult(chatReply, null, "stop", null, "m", 1, 0, "r");
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> T chatStructured(ChatRequest request, String jsonSchema, Class<T> type) {
            return (T) structured.apply(request);
        }

        @Override
        public DecisionResult decide(DecisionRequest request) {
            return decision.apply(request);
        }
    }

    /** Prompt library rendering the variables into one user message. */
    static final class Prompts implements PromptLibrary {
        @Override
        public PromptTemplate latest(String key) {
            return null;
        }

        @Override
        public PromptTemplate get(String key, int version) {
            return null;
        }

        @Override
        public List<ChatMessage> render(String key, int version, Map<String, Object> variables) {
            return List.of(ChatMessage.user(key + " " + variables));
        }

        @Override
        public PromptTemplate propose(String key, int baseVersion, List<PromptSegment> segments, Actor actor, String reason) {
            return null;
        }

        @Override
        public List<PromptTemplate> history(String key) {
            return List.of();
        }
    }

    /** Genome service keeping one active genome per agent. */
    static final class Genomes implements GenomeService {
        final Map<String, Genome> active = new ConcurrentHashMap<>();

        @Override
        public Genome save(Genome draft, Actor actor, String reason) {
            return draft;
        }

        @Override
        public Genome get(String genomeId) {
            return null;
        }

        @Override
        public Genome active(String agentId) {
            return active.get(agentId);
        }

        @Override
        public void activate(String genomeId, Actor actor, String reason) {
        }

        @Override
        public Genome rollback(String agentId, Actor actor, String reason) {
            return active.get(agentId);
        }

        @Override
        public void setState(String genomeId, LifecycleState s, Actor actor, String reason) {
        }

        @Override
        public void recordScore(String genomeId, String objectiveId, double score) {
        }

        @Override
        public List<Genome> lineage(String lineageId) {
            return List.of();
        }

        @Override
        public List<Genome> history(String agentId) {
            return List.of();
        }
    }

    /** Agent factory recording creations. */
    static final class Factory implements AgentFactory {
        final List<AgentRecord> agents = new CopyOnWriteArrayList<>();
        final Genomes genomes;
        int creates;
        int capabilityRequests;

        Factory(Genomes genomes) {
            this.genomes = genomes;
        }

        @Override
        public FactoryCapability capabilityForMaster(String masterAgentId) {
            capabilityRequests++;
            return null;
        }

        @Override
        public AgentRecord registerMaster(String agentId, Genome initialGenome) {
            genomes.active.put(agentId, initialGenome);
            AgentRecord r = new AgentRecord(agentId, "MASTER", "MASTER", null, "g-" + agentId, "ACTIVE", agentId, Instant.now());
            agents.add(r);
            return r;
        }

        @Override
        public AgentRecord create(FactoryCapability cap, Genome genome, String reason) {
            creates++;
            CALLS.add("create:" + genome.role());
            String parent = "master-" + genome.memory().groups().get(0);
            AgentRecord r = new AgentRecord(genome.agentId(), genome.role(), "SUB", parent, "g-" + genome.agentId(), "ACTIVE",
                    genome.role(), Instant.now());
            agents.add(r);
            return r;
        }

        @Override
        public Genome edit(FactoryCapability cap, String agentId, Genome newGenome, String reason) {
            return newGenome;
        }

        @Override
        public void delete(FactoryCapability cap, String agentId, String reason) {
        }

        @Override
        public Genome selfEdit(FactoryCapability cap, Genome newMasterGenome, String reason) {
            return newMasterGenome;
        }

        @Override
        public List<AgentRecord> list() {
            return List.copyOf(agents);
        }

        @Override
        public AgentRecord get(String agentId) {
            return agents.stream().filter(a -> a.id().equals(agentId)).findFirst().orElse(null);
        }
    }

    /** Referee recording lock calls. */
    static final class Referee implements RefereeService {
        final Map<String, List<TaskCase>> locked = new ConcurrentHashMap<>();
        int locks;

        @Override
        public void lock(String goalId, CriteriaSpec spec, List<TaskCase> tasks, Actor actor) {
            locks++;
            CALLS.add("lock");
            locked.put(goalId, tasks);
        }

        @Override
        public boolean isLocked(String goalId) {
            return locked.containsKey(goalId);
        }

        @Override
        public List<Map<String, Object>> visibleInputs(String goalId, Split split) {
            return List.of();
        }

        @Override
        public boolean isHeldOutSample(String sampleId, String sequence) {
            return false;
        }

        @Override
        public EvaluationReport evaluate(String goalId, String genomeId, Split split, CandidateRunner runner) {
            return null;
        }

        @Override
        public RefereeAdvisory checkSelfAssessment(String goalId, String genomeId, double claimedScore, double actualScore) {
            return null;
        }

        @Override
        public List<RefereeAdvisory> advisories(String goalId) {
            return List.of();
        }
    }

    /** Task board keeping items in memory. */
    static class Board implements TaskBoard {
        final Map<String, TaskItem> items = new ConcurrentHashMap<>();
        final List<String> failed = new CopyOnWriteArrayList<>();

        private TaskItem item(String board, String title, TaskStatus status) {
            return new TaskItem(Ids.newId("tsk"), board, null, title, null, status, DisplayStyle.NEW, null, "test", null, 0,
                    false, Instant.now(), Instant.now());
        }

        private TaskItem set(String id, TaskStatus s) {
            TaskItem t = items.get(id);
            TaskItem n = new TaskItem(t.id(), t.boardId(), null, t.title(), null, s, DisplayStyle.NEW, null, "test", null, 0,
                    false, t.createdAt(), Instant.now());
            items.put(id, n);
            return n;
        }

        @Override
        public TaskItem add(String boardId, String title, String detail, Actor actor) {
            TaskItem t = item(boardId, title, TaskStatus.PENDING);
            items.put(t.id(), t);
            return t;
        }

        @Override
        public TaskItem start(String taskId, Actor actor) {
            return set(taskId, TaskStatus.RUNNING);
        }

        @Override
        public TaskItem complete(String taskId, Actor actor, String note) {
            return set(taskId, TaskStatus.DONE);
        }

        @Override
        public TaskItem fail(String taskId, Actor actor, String reason) {
            failed.add(items.get(taskId).title());
            return set(taskId, TaskStatus.FAILED);
        }

        @Override
        public TaskItem strikeAndReplace(String taskId, String newTitle, String newDetail, Actor actor, String reason) {
            return null;
        }

        @Override
        public UserConversationToken openConversation(String boardId, String userSessionId) {
            return null;
        }

        @Override
        public UserConversationToken resolveToken(String boardId, String token) {
            return null;
        }

        @Override
        public void closeConversation(UserConversationToken t) {
        }

        @Override
        public List<TaskItem> restructure(UserConversationToken t, List<TaskDraft> newPlan) {
            List<TaskItem> out = new ArrayList<>();
            for (TaskDraft d : newPlan) {
                out.add(add("board", d.title(), d.detail(), Actor.SYSTEM));
            }
            return out;
        }

        @Override
        public int archiveCompleted(UserConversationToken t) {
            return 0;
        }

        @Override
        public List<TaskItem> board(String boardId, boolean includeArchived) {
            return List.copyOf(items.values());
        }

        @Override
        public List<TaskEvent> eventsSince(String boardId, long afterEventId, int limit) {
            return List.of();
        }
    }

    /** Decision service recording requests. */
    static final class Decisions implements DecisionService {
        final List<UserDecision> requests = new CopyOnWriteArrayList<>();

        @Override
        public UserDecision request(String boardId, Actor requester, String question, List<String> options, Map<String, Object> context) {
            UserDecision d = new UserDecision(Ids.newId("dec"), boardId, requester.asString(), question, options, context,
                    DecisionStatus.OPEN, null, null, Instant.now());
            requests.add(d);
            return d;
        }

        @Override
        public UserDecision answer(String decisionId, String answer, Actor user) {
            return null;
        }

        @Override
        public Optional<UserDecision> await(String decisionId, Duration timeout) {
            return Optional.empty();
        }

        @Override
        public List<UserDecision> open() {
            return List.copyOf(requests);
        }
    }

    /** Topology service returning saved drafts. */
    static final class Topology implements TopologyService {
        RuntimeException failOnSave;

        @Override
        public TeamTopology save(TeamTopology draft, Actor actor, String reason) {
            if (failOnSave != null) {
                throw failOnSave;
            }
            return draft.withIdentity(Ids.newId("top"), 1, null);
        }

        @Override
        public void activate(String topologyId, Actor actor) {
        }

        @Override
        public TeamTopology rollback(String teamId, Actor actor, String reason) {
            return null;
        }

        @Override
        public TeamTopology active(String teamId) {
            return null;
        }

        @Override
        public List<TeamTopology> history(String teamId) {
            return List.of();
        }

        @Override
        public TeamTopology get(String topologyId) {
            return null;
        }

        @Override
        public void discard(String topologyId, Actor actor, String reason) {
        }

        @Override
        public TeamTopology defaultStar(String teamId, String masterAgentId, List<String> subAgentIds) {
            return new TeamTopology(null, teamId, null, null, null, null, null, null);
        }
    }

    /** No-op topology engine. */
    static final class Engine implements TopologyEngine {
        @Override
        public void start(String teamId) {
        }

        @Override
        public void stop(String teamId) {
        }

        @Override
        public void onAgentCompleted(String teamId, String agentId, String traceId, Map<String, Object> output) {
        }

        @Override
        public Map<String, Object> progress(String teamId) {
            return Map.of();
        }
    }

    /** Evolution engine counting starts. */
    static final class Evolution implements EvolutionEngine {
        final List<EvolutionRequest> starts = new CopyOnWriteArrayList<>();

        @Override
        public String start(EvolutionRequest req) {
            starts.add(req);
            return "run-" + starts.size();
        }

        @Override
        public void stop(String runId) {
        }

        @Override
        public EvolutionStatus status(String runId) {
            return null;
        }

        @Override
        public FinalComparison finalComparison(String goalId, String agentId) {
            return null;
        }

        @Override
        public List<EvolutionDecision> decisions(String goalId) {
            return List.of();
        }

        @Override
        public EvolutionTree tree(String goalId) {
            return null;
        }
    }

    /** Memory service returning no hits. */
    static final class Memory implements MemoryService {
        @Override
        public MemoryNote write(Actor actor, String agentId, MemoryWrite write) {
            return null;
        }

        @Override
        public List<MemoryHit> search(String agentId, MemoryQuery query) {
            return List.of();
        }

        @Override
        public MemoryNote get(String agentId, String noteId) {
            return null;
        }

        @Override
        public void invalidate(Actor actor, String agentId, String noteId, String reason, String supersededBy) {
        }

        @Override
        public GraphView graph(Map<String, String> filter) {
            return new GraphView(List.of(), List.of());
        }

        @Override
        public void registerBackend(MemoryBackend backend, Actor actor) {
        }
    }

    /** Usage report without data. */
    static final class Usage implements UsageReport {
        @Override
        public Snapshot snapshot() {
            return null;
        }
    }
}
