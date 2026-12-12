package ai.mobiuslab.master;

import ai.mobiuslab.agent.AgentFactory;
import ai.mobiuslab.agent.AgentRecord;
import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.Ids;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.evolution.EvolutionEngine;
import ai.mobiuslab.evolution.EvolutionRequest;
import ai.mobiuslab.evolution.RunStatus;
import ai.mobiuslab.evolution.TeamEvolutionEngine;
import ai.mobiuslab.evolution.TeamEvolutionRequest;
import ai.mobiuslab.genome.Access;
import ai.mobiuslab.genome.Genome;
import ai.mobiuslab.genome.GenomeTemplates;
import ai.mobiuslab.genome.MemorySpec;
import ai.mobiuslab.genome.PermissionSet;
import ai.mobiuslab.genome.TriggerSpec;
import ai.mobiuslab.memory.MemoryScope;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.SourceKind;
import ai.mobiuslab.monitor.Span;
import ai.mobiuslab.genome.NodeGene;
import ai.mobiuslab.prompt.PromptLibrary;
import ai.mobiuslab.prompt.PromptTemplate;
import ai.mobiuslab.safety.referee.CriteriaSpec;
import ai.mobiuslab.safety.referee.Criterion;
import ai.mobiuslab.safety.referee.RefereeService;
import ai.mobiuslab.safety.referee.Split;
import ai.mobiuslab.safety.referee.TaskCase;
import ai.mobiuslab.tasks.DecisionService;
import ai.mobiuslab.tasks.TaskBoard;
import ai.mobiuslab.tasks.TaskDraft;
import ai.mobiuslab.tasks.TaskItem;
import ai.mobiuslab.tasks.UserConversationToken;
import ai.mobiuslab.tasks.UserDecision;
import ai.mobiuslab.topology.TeamTopology;
import ai.mobiuslab.topology.TopologyEngine;
import ai.mobiuslab.topology.TopologyService;
import ai.mobiuslab.topology.TriggerScheduler;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/** "Long-press expand": turns an approved design into a locked referee, a team of sub-agents, a topology and an evolution run. */
@Service
public class MasterDeployer {

    /** Prompt used by generated sub-agents. */
    public static final String SUB_AGENT_PROMPT = "agent.generic.task";
    private static final Set<String> GONE = Set.of("RETIRED", "DELETED", "ROLLED_BACK");

    private final MasterStore store;
    private final MasterAgentBootstrap bootstrap;
    private final MasterAgent master;
    private final MasterCouncil council;
    private final RefereeService referee;
    private final TaskBoard board;
    private final DecisionService decisions;
    private final AgentFactory factory;
    private final TopologyService topology;
    private final TopologyEngine engine;
    private final TriggerScheduler triggers;
    private final ObjectProvider<EvolutionEngine> evolution;
    private final ObjectProvider<TeamEvolutionEngine> teamEvolution;
    private final MonitorBus bus;
    private final MasterProperties props;
    private final PromptLibrary prompts;

    /** Creates the deployer. */
    public MasterDeployer(MasterStore store, MasterAgentBootstrap bootstrap, MasterAgent master, MasterCouncil council,
                          RefereeService referee, TaskBoard board, DecisionService decisions, AgentFactory factory,
                          TopologyService topology, TopologyEngine engine, TriggerScheduler triggers,
                          ObjectProvider<EvolutionEngine> evolution, ObjectProvider<TeamEvolutionEngine> teamEvolution,
                          MonitorBus bus, MasterProperties props, PromptLibrary prompts) {
        this.store = store;
        this.bootstrap = bootstrap;
        this.master = master;
        this.council = council;
        this.referee = referee;
        this.board = board;
        this.decisions = decisions;
        this.factory = factory;
        this.topology = topology;
        this.engine = engine;
        this.triggers = triggers;
        this.evolution = evolution;
        this.teamEvolution = teamEvolution;
        this.bus = bus;
        this.props = props;
        this.prompts = prompts;
    }

    /** Result of a deploy attempt. */
    public record DeployResult(Project project, boolean deployed, String failedStep, String error, String decisionId,
                               List<String> agentIds, String evolutionRunId) {
    }

    /**
     * Deploys an approved design; idempotent and safe to retry after a mid-deploy failure. The DESIGN_REVIEW to
     * DEPLOYING phase claim in the store serializes concurrent deploys (the loser gets CONFLICT).
     */
    public DeployResult deploy(String projectId, long holdMillis, Actor user) {
        if (holdMillis < props.minHoldMillis()) {
            throw MobiusException.invalid("hold the deploy button for at least " + props.minHoldMillis() + " ms");
        }
        Project p = store.project(projectId);
        if (p == null) {
            throw MobiusException.notFound("project", projectId);
        }
        if (p.phase() == ProjectPhase.DEPLOYED) {
            redactHeldOut(projectId);
            return ensureEvolution(p, user, subAgents(MasterSupport.masterId(projectId)));
        }
        if (p.phase() != ProjectPhase.DESIGN_REVIEW) {
            throw new MobiusException(ErrorCode.CONFLICT, "project must be in DESIGN_REVIEW, is " + p.phase());
        }
        DesignVersion design = store.approvedDesign(projectId);
        if (design == null) {
            throw MobiusException.invalid("approve a design before deploying");
        }
        if (!store.claimPhase(projectId, ProjectPhase.DESIGN_REVIEW, ProjectPhase.DEPLOYING, user)) {
            throw new MobiusException(ErrorCode.CONFLICT, "another deploy of project " + projectId + " is in progress");
        }
        DeployResult r;
        try {
            r = run(store.project(projectId), design.body(), user);
        } catch (RuntimeException e) {
            store.claimPhase(projectId, ProjectPhase.DEPLOYING, ProjectPhase.DESIGN_REVIEW, user);
            throw e;
        }
        if (!r.deployed() && store.claimPhase(projectId, ProjectPhase.DEPLOYING, ProjectPhase.DESIGN_REVIEW, user)) {
            return new DeployResult(store.project(projectId), false, r.failedStep(), r.error(), r.decisionId(),
                    r.agentIds(), r.evolutionRunId());
        }
        return r;
    }

    private DeployResult run(Project p, DesignDoc design, Actor user) {
        String projectId = p.id();
        bootstrap.ensureMaster(projectId);
        String masterId = MasterSupport.masterId(projectId);
        Actor actor = Actor.master(masterId);
        try (Span span = bus.start(SourceKind.MASTER, "deploy", masterId, "deploy project " + projectId)) {
            Map<String, TaskItem> plan = plan(p, design, user);
            String current = "Lock evaluation criteria";
            try {
                step(plan, current, actor, () -> lockCriteria(projectId, design, user));
                List<String> subIds = new ArrayList<>();
                String contract = outputContract(design);
                Map<String, Object> schema = outputSchema(design);
                for (DesignDoc.TeamRole role : design.teamPlan()) {
                    current = "Create agent " + role.role();
                    subIds.add(step(plan, current, actor, () -> ensureAgent(projectId, masterId, role, contract, schema)));
                }
                current = "Wire team topology";
                step(plan, current, actor, () -> wire(projectId, masterId, subIds, actor));
                current = "Mount triggers";
                step(plan, current, actor, () -> mount(projectId, design, subIds));
                Project deployed = store.updateProject(store.project(projectId).withTeam(projectId).withMaster(masterId)
                        .withPhase(ProjectPhase.DEPLOYED), user, "deployed");
                redactHeldOut(projectId);
                store.addMessage(projectId, MessageRole.MASTER, "Team deployed with " + subIds.size() + " agent(s). Evolution is starting.", "deploy", false, null);
                span.ok("deployed");
                return ensureEvolution(deployed, user, subIds, plan);
            } catch (RuntimeException e) {
                span.fail(e);
                return failed(p, plan, current, e, actor);
            }
        }
    }

    private Map<String, TaskItem> plan(Project p, DesignDoc design, Actor user) {
        List<TaskDraft> drafts = new ArrayList<>();
        drafts.add(new TaskDraft("Lock evaluation criteria", design.criteria().description(), null));
        for (DesignDoc.TeamRole r : design.teamPlan()) {
            drafts.add(new TaskDraft("Create agent " + r.role(), r.description(), null));
        }
        drafts.add(new TaskDraft("Wire team topology", "pipeline: master -> first sub-agent -> ... -> last sub-agent", null));
        drafts.add(new TaskDraft("Mount triggers", "scheduled/event/batch triggers from the design", null));
        drafts.add(new TaskDraft("Start evolution", "6 generations on the primary agent", null));
        UserConversationToken token = board.openConversation(p.boardId(), "deploy-" + p.id());
        List<TaskItem> items;
        try {
            items = board.restructure(token, drafts);
        } finally {
            board.closeConversation(token);
        }
        Map<String, TaskItem> byTitle = new LinkedHashMap<>();
        for (TaskItem t : items) {
            byTitle.putIfAbsent(t.title(), t);
        }
        return byTitle;
    }

    private <T> T step(Map<String, TaskItem> plan, String title, Actor actor, Supplier<T> body) {
        TaskItem t = plan.get(title);
        if (t != null) {
            board.start(t.id(), actor);
        }
        T out = body.get();
        if (t != null) {
            board.complete(t.id(), actor, out == null ? "done" : String.valueOf(out));
        }
        MasterSupport.emit(bus, "deploy", actor.id(), EventType.TASK_END, title, "deploy step done: " + title, null);
        return out;
    }

    private String lockCriteria(String projectId, DesignDoc design, Actor user) {
        if (referee.isLocked(projectId)) {
            return "already locked";
        }
        Map<String, Object> proposal = new LinkedHashMap<>();
        proposal.put("criteria", design.criteria());
        proposal.put("taskCount", design.tasks().size());
        CouncilDecision d = council.decide(projectId, "CRITERIA_LOCK", proposal);
        if (!d.approved()) {
            throw new MobiusException(ErrorCode.CONFLICT, "council rejected the criteria (" + d.id() + ")");
        }
        referee.lock(projectId, criteriaSpec(projectId, design), taskCases(design), user);
        return "locked " + design.tasks().size() + " tasks";
    }

    /**
     * Converts the design criteria into a referee CriteriaSpec. A criterion category that names no task category
     * (e.g. a planner-invented "accuracy") would score every task 0, so it is widened to "*".
     */
    static CriteriaSpec criteriaSpec(String goalId, DesignDoc design) {
        Set<String> taskCategories = design.tasks().stream().map(DesignDoc.Task::category)
                .filter(java.util.Objects::nonNull).collect(java.util.stream.Collectors.toSet());
        List<Criterion> list = design.criteria().criteria().stream()
                .map(c -> new Criterion(c.id(),
                        c.category() == null || taskCategories.contains(c.category()) ? c.category() : "*",
                        Criterion.Kind.valueOf(c.kind().toUpperCase(Locale.ROOT)),
                        c.config() == null ? Map.of() : c.config(), c.weight() <= 0 ? 1.0 : c.weight()))
                .toList();
        return new CriteriaSpec(goalId, design.criteria().description(), list, design.criteria().noiseThreshold());
    }

    /** Converts design tasks into referee task cases. */
    static List<TaskCase> taskCases(DesignDoc design) {
        return design.tasks().stream()
                .map(t -> new TaskCase(t.id(), Split.valueOf(t.split().toUpperCase(Locale.ROOT)), t.category(),
                        t.input() == null ? Map.of() : t.input(), t.expected() == null ? Map.of() : t.expected()))
                .toList();
    }

    /**
     * Rewrites the approved design so HELD_OUT tasks keep only id/split/category once the referee holds the locked
     * copy; idempotent and skipped while the criteria are not locked.
     */
    void redactHeldOut(String projectId) {
        DesignVersion v = store.approvedDesign(projectId);
        if (v == null || v.body().redacted() || !referee.isLocked(projectId)) {
            return;
        }
        DesignDoc red = v.body().redactHeldOut();
        store.replaceDesignBody(v.id(), red, Actor.master(MasterSupport.masterId(projectId)), "held-out redaction after deploy");
        MasterSupport.emit(bus, "deploy", MasterSupport.masterId(projectId), EventType.DECISION, v.id(),
                "redacted " + red.heldOutCount() + " held-out task(s) from design v" + v.version(), null);
    }

    private String ensureAgent(String projectId, String masterId, DesignDoc.TeamRole role, String outputContract,
                               Map<String, Object> outputSchema) {
        for (AgentRecord a : factory.list()) {
            if (masterId.equals(a.parentAgentId()) && role.role().equalsIgnoreCase(a.role())
                    && (a.lifecycle() == null || !GONE.contains(a.lifecycle()))) {
                return a.id();
            }
        }
        Genome genome = subAgentGenome(projectId, role, outputContract, outputSchema);
        return master.createSubAgent(projectId, genome, "deploy: " + role.role()).id();
    }

    /**
     * Builds the output contract sub-agents must follow so referee criteria can read their answers: the
     * union of expected-field names over TRAIN tasks, listing allowed values for small categorical fields.
     */
    static String outputContract(DesignDoc design) {
        Map<String, java.util.Set<String>> fields = new java.util.TreeMap<>();
        if (design.tasks() != null) {
            for (DesignDoc.Task t : design.tasks()) {
                if (t.expected() == null || !"TRAIN".equalsIgnoreCase(t.split())) {
                    continue;
                }
                t.expected().forEach((k, v) -> fields.computeIfAbsent(k, x -> new java.util.TreeSet<>())
                        .add(v instanceof String s ? s : "\u0000non-string"));
            }
        }
        if (fields.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder("Output contract: reply with ONLY a JSON object containing the fields ");
        List<String> parts = new ArrayList<>();
        fields.forEach((k, values) -> {
            boolean categorical = values.size() <= 12 && values.stream().noneMatch(v -> v.startsWith("\u0000"));
            parts.add(categorical ? k + " (one of: " + String.join(", ", values) + ")" : k);
        });
        return sb.append(String.join("; ", parts)).append(". No prose outside the JSON object.").toString();
    }

    /**
     * JSON Schema for sub-agent answers derived from TRAIN expected fields: enum of observed strings when there are at
     * most 12 distinct ones, else the observed type; every field required, extra fields allowed. Null when no fields.
     */
    static Map<String, Object> outputSchema(DesignDoc design) {
        Map<String, Set<Object>> fields = new java.util.TreeMap<>();
        if (design.tasks() != null) {
            for (DesignDoc.Task t : design.tasks()) {
                if (t.expected() != null && "TRAIN".equalsIgnoreCase(t.split())) {
                    t.expected().forEach((k, v) -> fields.computeIfAbsent(k, x -> new java.util.LinkedHashSet<>()).add(v));
                }
            }
        }
        if (fields.isEmpty()) {
            return null;
        }
        Map<String, Object> props = new LinkedHashMap<>();
        fields.forEach((k, values) -> {
            boolean allStrings = values.stream().allMatch(v -> v instanceof String);
            boolean allNumbers = values.stream().allMatch(v -> v instanceof Number);
            boolean allBooleans = values.stream().allMatch(v -> v instanceof Boolean);
            Map<String, Object> p = new LinkedHashMap<>();
            if (allStrings && values.size() <= 12) {
                p.put("type", "string");
                p.put("enum", new ArrayList<>(new java.util.TreeSet<>(values.stream().map(String::valueOf).toList())));
            } else if (allNumbers) {
                p.put("type", "number");
            } else if (allBooleans) {
                p.put("type", "boolean");
            } else if (allStrings) {
                p.put("type", "string");
            }
            props.put(k, p);
        });
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", new ArrayList<>(fields.keySet()));
        schema.put("properties", props);
        schema.put("additionalProperties", true);
        return schema;
    }

    /** Builds a sub-agent genome without a structured output schema. */
    Genome subAgentGenome(String projectId, DesignDoc.TeamRole role, String outputContract) {
        return subAgentGenome(projectId, role, outputContract, null);
    }

    /** Builds a sub-agent genome from the single-LLM template, design permissions, project memory group, output contract and schema. */
    Genome subAgentGenome(String projectId, DesignDoc.TeamRole role, String outputContract, Map<String, Object> outputSchema) {
        String agentId = Ids.newId("agt");
        String description = outputContract == null || outputContract.isBlank()
                ? role.description() : role.description() + "\n\n" + outputContract;
        Genome base = GenomeTemplates.singleLlmAgent(agentId, role.role(), description, SUB_AGENT_PROMPT,
                props.subAgentModel());
        Map<String, Access> memory = new LinkedHashMap<>();
        Map<String, String> requested = role.memoryAccess() == null ? Map.of() : role.memoryAccess();
        memory.put(MemoryScope.PUBLIC.name(), parseAccess(requested.getOrDefault("PUBLIC", "READ")));
        memory.put(MemoryScope.GROUP.key(projectId), parseAccess(requested.getOrDefault("GROUP", "READ_WRITE")));
        PermissionSet basePerms = base.permissions();
        // The design is what the user approved and what the council reviews, so a role that names its labs gets
        // exactly those; only a role that names none falls back to the configured defaults.
        Set<String> labs = new java.util.LinkedHashSet<>(
                role.labs().isEmpty() ? props.defaultSubAgentLabs() : role.labs());
        if (basePerms != null && basePerms.labs() != null) {
            labs.addAll(basePerms.labs());
        }
        Set<String> tools = new java.util.LinkedHashSet<>(basePerms == null ? Set.of() : basePerms.tools());
        tools.add(ProjectFolders.PROJECT_READ);
        PermissionSet perms = new PermissionSet(memory, tools, labs, Access.READ, false);
        Map<String, Object> params = new LinkedHashMap<>(base.params());
        if (outputSchema != null) {
            params.put("outputSchema", outputSchema);
        }
        MemorySpec mem = new MemorySpec(base.memory().backend(), List.of(projectId), base.memory().config());
        return new Genome(base.id(), agentId, base.lineageId(), base.parentId(), base.generation(), base.role(),
                base.description(), base.models(), pinPrompts(base.nodes()), base.edges(), trigger(role.trigger(), projectId),
                perms, mem, base.workspace(), params, base.state());
    }

    /** Pins unversioned prompts to the current latest so later evolution proposals cannot change the baseline. */
    private List<NodeGene> pinPrompts(List<NodeGene> nodes) {
        return nodes.stream().map(n -> {
            if (n.promptKey() == null || n.promptVersion() != null) {
                return n;
            }
            PromptTemplate t = prompts.latest(n.promptKey());
            return t == null ? n : new NodeGene(n.geneId(), n.moduleId(), n.moduleVersion(), n.kind(), n.promptKey(),
                    t.version(), n.config());
        }).toList();
    }

    private String wire(String projectId, String masterId, List<String> subIds, Actor actor) {
        CouncilDecision d = council.decide(projectId, "TOPOLOGY_CHANGE", Map.of("kind", "pipeline", "master", masterId, "members", subIds));
        if (!d.approved()) {
            throw new MobiusException(ErrorCode.CONFLICT, "council rejected the topology (" + d.id() + ")");
        }
        TeamTopology initial = ai.mobiuslab.topology.TopologyShapes.pipeline(projectId, masterId, subIds);
        TeamTopology saved = topology.save(initial, actor, "deploy: initial pipeline (master -> first sub-agent -> ... -> last)");
        topology.activate(saved.id(), actor);
        engine.start(projectId);
        return saved.id();
    }

    private String mount(String projectId, DesignDoc design, List<String> subIds) {
        int mounted = 0;
        for (int i = 0; i < design.teamPlan().size() && i < subIds.size(); i++) {
            TriggerSpec t = trigger(design.teamPlan().get(i).trigger(), projectId);
            if (t.kind() != TriggerSpec.Kind.ON_DEMAND) {
                triggers.mount(subIds.get(i), t);
                mounted++;
            }
        }
        return mounted + " trigger(s) mounted";
    }

    private DeployResult ensureEvolution(Project p, Actor user, List<String> subIds) {
        return ensureEvolution(p, user, subIds, Map.of());
    }

    private DeployResult ensureEvolution(Project p, Actor user, List<String> subIds, Map<String, TaskItem> plan) {
        if (p.evolutionRunId() != null || subIds.isEmpty()) {
            return new DeployResult(p, true, null, null, null, subIds, p.evolutionRunId());
        }
        Actor actor = Actor.master(MasterSupport.masterId(p.id()));
        try {
            String runId = step(plan, "Start evolution", actor, () -> evolution.getObject().start(new EvolutionRequest(
                    p.id(), p.id(), subIds.get(0), "primary", p.boardId(), 6, 3, 0.7, 2.0, 0.05)));
            Project updated = store.updateProject(p.withEvolutionRun(runId), user, "evolution started");
            startTeamEvolutionAfter(p, subIds, runId);
            return new DeployResult(updated, true, null, null, null, subIds, runId);
        } catch (RuntimeException e) {
            TaskItem t = plan.get("Start evolution");
            if (t != null) {
                board.fail(t.id(), actor, e.getMessage());
            }
            UserDecision d = decisions.request(p.boardId(), actor, "Evolution failed to start: " + e.getMessage()
                    + ". Retry by deploying again?", List.of("retry", "ignore"), Map.of("projectId", p.id()));
            return new DeployResult(p, true, "Start evolution", e.getMessage(), d.id(), subIds, null);
        }
    }

    /**
     * Starts team evolution once the individual run {@code individualRunId} reaches a terminal status, so the
     * two loops never mutate the same agents concurrently or share rate limits. Entry = first sub-agent (the
     * master's planner genome needs chat context and cannot take task inputs). Failures are reported, not fatal.
     */
    private void startTeamEvolutionAfter(Project p, List<String> subIds, String individualRunId) {
        if (!props.teamEvolutionEnabled() || subIds.size() < 2) {
            return;
        }
        String masterId = MasterSupport.masterId(p.id());
        Thread.ofVirtual().name("team-evolution-wait-" + p.id()).start(() -> {
            try {
                awaitTerminal(individualRunId);
                TeamEvolutionEngine team = teamEvolution.getIfAvailable();
                if (team == null) {
                    return;
                }
                String runId = team.start(new TeamEvolutionRequest(p.id(), p.id(), p.id(), subIds.get(0), p.boardId(), 4, 2, 0.7));
                MasterSupport.emit(bus, "deploy", masterId, EventType.EVOLUTION, runId, "team evolution started", null);
            } catch (RuntimeException e) {
                MasterSupport.emit(bus, "deploy", masterId, EventType.TASK_FAIL, "team-evolution",
                        "team evolution failed to start: " + e.getMessage(), null);
            }
        });
    }

    /** Blocks this virtual thread until the individual run leaves RUNNING (polls every 10 s, gives up after 12 h). */
    private void awaitTerminal(String runId) {
        long deadline = System.nanoTime() + Duration.ofHours(12).toNanos();
        while (System.nanoTime() < deadline) {
            EvolutionEngine e = evolution.getIfAvailable();
            if (e == null || e.status(runId).status() != RunStatus.RUNNING) {
                return;
            }
            try {
                Thread.sleep(Duration.ofSeconds(10));
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw new MobiusException(ErrorCode.INTERNAL, "interrupted while waiting for evolution run " + runId);
            }
        }
        throw new MobiusException(ErrorCode.TIMEOUT, "individual evolution run " + runId + " still running after 12 h");
    }

    private DeployResult failed(Project p, Map<String, TaskItem> plan, String stepTitle, RuntimeException e, Actor actor) {
        TaskItem t = plan.get(stepTitle);
        if (t != null) {
            try {
                board.fail(t.id(), actor, e.getMessage());
            } catch (RuntimeException ignored) {
                // the task may already be failed; the decision request below still informs the user
            }
        }
        UserDecision d = decisions.request(p.boardId(), actor, "Deploy failed at '" + stepTitle + "': " + e.getMessage()
                + ". Deploy again to retry (already created agents are kept).", List.of("retry", "abort"),
                Map.of("projectId", p.id(), "step", stepTitle));
        MasterSupport.emit(bus, "deploy", actor.id(), EventType.USER_ESCALATION, stepTitle, "deploy failed: " + e.getMessage(), null);
        store.addMessage(p.id(), MessageRole.SYSTEM, "Deploy failed at '" + stepTitle + "': " + e.getMessage(), "deploy", false, null);
        return new DeployResult(store.project(p.id()), false, stepTitle, e.getMessage(), d == null ? null : d.id(), List.of(), null);
    }

    private List<String> subAgents(String masterId) {
        return factory.list().stream()
                .filter(a -> masterId.equals(a.parentAgentId()) && (a.lifecycle() == null || !GONE.contains(a.lifecycle())))
                .map(AgentRecord::id).toList();
    }

    private static TriggerSpec trigger(String kind, String projectId) {
        String k = kind == null ? "ON_DEMAND" : kind.toUpperCase(Locale.ROOT);
        return switch (k) {
            case "SCHEDULED" -> new TriggerSpec(TriggerSpec.Kind.SCHEDULED, Duration.ofHours(1), null, 0, null);
            case "EVENT" -> new TriggerSpec(TriggerSpec.Kind.EVENT, null, "project." + projectId + ".events", 0, null);
            case "BATCH" -> new TriggerSpec(TriggerSpec.Kind.BATCH, null, "project." + projectId + ".batch", 10, Duration.ofMinutes(10));
            default -> TriggerSpec.onDemand();
        };
    }

    private static Access parseAccess(String s) {
        try {
            return Access.valueOf(s.toUpperCase(Locale.ROOT));
        } catch (RuntimeException e) {
            return Access.READ;
        }
    }

    private static String slug(String s) {
        String out = s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        return out.isEmpty() ? "agent" : out;
    }
}
