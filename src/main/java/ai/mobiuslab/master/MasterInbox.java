package ai.mobiuslab.master;

import ai.mobiuslab.common.Json;
import ai.mobiuslab.llm.ChatRequest;
import ai.mobiuslab.llm.LlmGateway;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.SourceKind;
import ai.mobiuslab.monitor.Span;
import ai.mobiuslab.prompt.PromptLibrary;
import ai.mobiuslab.tasks.TaskBoard;
import ai.mobiuslab.tasks.TaskDraft;
import ai.mobiuslab.tasks.TaskItem;
import ai.mobiuslab.tasks.UserConversationToken;
import jakarta.annotation.PreDestroy;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Per-project serial queue (virtual thread) of user requests forwarded to the master planner; persistent via project_message.forwarded. */
@Component
public class MasterInbox {

    static final String HANDLE_SCHEMA = """
            {"type":"object","required":["reply"],"properties":{
              "reply":{"type":"string"},
              "councilProposal":{"type":["object","null"],"properties":{
                "kind":{"type":"string","enum":["CREATE_AGENT","DELETE_AGENT","TOPOLOGY_CHANGE","CRITERIA_CHANGE","MASTER_SELF_EDIT","PLAN_CHANGE"]},
                "summary":{"type":"string"},"details":{"type":"object"}}},
              "taskPlan":{"type":["array","null"],"items":{"type":"object","required":["title"],
                "properties":{"title":{"type":"string"},"detail":{"type":["string","null"]}}}}}}""";

    private static final Logger log = LoggerFactory.getLogger(MasterInbox.class);

    private final MasterStore store;
    private final LlmGateway llm;
    private final PromptLibrary prompts;
    private final MasterCouncil council;
    private final MonitorBus bus;
    private final MasterProperties props;
    private final TaskBoard board;
    private final Map<String, ExecutorService> workers = new ConcurrentHashMap<>();
    private ai.mobiuslab.people.ResearcherService researchers;

    /** Creates the inbox. */
    public MasterInbox(MasterStore store, LlmGateway llm, PromptLibrary prompts, MasterCouncil council, MonitorBus bus,
                       MasterProperties props, TaskBoard board) {
        this.board = board;
        this.store = store;
        this.llm = llm;
        this.prompts = prompts;
        this.council = council;
        this.bus = bus;
        this.props = props;
    }

    /** Optional researcher directory used to tell the planner who sent the request. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setResearchers(ai.mobiuslab.people.ResearcherService researchers) {
        this.researchers = researchers;
    }

    /** Planner's structured handling of a forwarded request. */
    public record InboxReply(String reply, CouncilProposal councilProposal, List<PlanItem> taskPlan) {
    }

    /** One task of a replacement plan proposed by the planner during a user turn. */
    public record PlanItem(String title, String detail) {
    }

    /** Optional structural change the planner wants the council to decide. */
    public record CouncilProposal(String kind, String summary, Map<String, Object> details) {
    }

    /** Queues a forwarded message for the project's master worker. */
    public void enqueue(String projectId, String messageId) {
        workers.computeIfAbsent(projectId, p -> Executors.newSingleThreadExecutor(Thread.ofVirtual().name("master-inbox-" + p).factory()))
                .execute(() -> process(projectId, messageId));
        MasterSupport.emit(bus, "inbox", MasterSupport.masterId(projectId), EventType.MESSAGE_SENT, messageId,
                "request forwarded to master", null);
    }

    /** Re-queues forwarded messages that never got a master reply (after restart). */
    @EventListener(ApplicationReadyEvent.class)
    public void recover() {
        for (ProjectMessage m : store.pendingForwarded()) {
            enqueue(m.projectId(), m.id());
        }
    }

    /** Handles one forwarded message synchronously; idempotent (skips when already answered). */
    void process(String projectId, String messageId) {
        if (store.hasMasterReply(messageId)) {
            return;
        }
        ProjectMessage msg = store.message(messageId);
        if (msg == null) {
            return;
        }
        String masterId = MasterSupport.masterId(projectId);
        try (Span span = bus.start(SourceKind.MASTER, "inbox", masterId, "handle forwarded request")) {
            try {
                String reply = answer(projectId, msg);
                store.addMessage(projectId, MessageRole.MASTER, reply, msg.triage(), false, messageId);
                span.ok("answered");
            } catch (RuntimeException e) {
                log.warn("master inbox failed for {}: {}", messageId, e.toString());
                store.addMessage(projectId, MessageRole.MASTER, "I could not complete this request: " + e.getMessage(),
                        msg.triage(), false, messageId);
                span.fail(e);
            }
        }
    }

    private String answer(String projectId, ProjectMessage msg) {
        Project project = store.project(projectId);
        List<ProjectMessage> convo = store.recentMessages(projectId, props.conversationWindow());
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("project", Json.write(projectSummary(project)));
        vars.put("conversation", ProjectService.transcript(convo));
        vars.put("speaker", MasterSupport.speaker(researchers, msg.researcherId(), MasterSupport.masterId(projectId)));
        vars.put("request", msg.content());
        MasterSupport.Rendered r = MasterSupport.render(prompts, "master.inbox.handle", vars);
        InboxReply out = llm.chatStructured(ChatRequest.of("master.inbox", MasterSupport.masterId(projectId), r.messages())
                .withModel(props.plannerModel()).withPrompt(r.key(), r.version()), HANDLE_SCHEMA, InboxReply.class);
        String reply = out == null || out.reply() == null ? "" : out.reply();
        if (out != null && out.taskPlan() != null && !out.taskPlan().isEmpty()) {
            int n = restructure(project, msg.id(), out.taskPlan());
            reply = reply + "\n\nTask board restructured (" + n + " task(s)).";
        }
        CouncilProposal p = out == null ? null : out.councilProposal();
        if (p != null && p.kind() != null && !p.kind().isBlank()) {
            Map<String, Object> proposal = new LinkedHashMap<>();
            proposal.put("summary", p.summary());
            proposal.put("details", p.details() == null ? Map.of() : p.details());
            proposal.put("requestMessageId", msg.id());
            CouncilDecision d = council.decide(projectId, p.kind(), proposal);
            reply = reply + "\n\nCouncil decision on " + p.kind() + ": " + d.outcome() + " (rule " + d.rule() + ").";
        }
        return reply;
    }

    /**
     * Replaces the project's task plan inside a conversation token scoped to this user turn, archives finished items
     * and revokes the token; returns the number of new tasks.
     */
    private int restructure(Project project, String turnId, List<PlanItem> plan) {
        if (project == null || project.boardId() == null) {
            return 0;
        }
        List<TaskDraft> drafts = plan.stream().filter(t -> t != null && t.title() != null && !t.title().isBlank())
                .map(t -> new TaskDraft(t.title(), t.detail(), null)).toList();
        if (drafts.isEmpty()) {
            return 0;
        }
        UserConversationToken token = board.openConversation(project.boardId(), "turn-" + turnId);
        try {
            List<TaskItem> items = board.restructure(token, drafts);
            board.archiveCompleted(token);
            MasterSupport.emit(bus, "inbox", MasterSupport.masterId(project.id()), EventType.DECISION, turnId,
                    "task board restructured during user turn (" + items.size() + " tasks)", null);
            return items.size();
        } finally {
            board.closeConversation(token);
        }
    }

    static Map<String, Object> projectSummary(Project p) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (p != null) {
            m.put("id", p.id());
            m.put("name", p.name());
            m.put("phase", p.phase());
            m.put("goal", p.goal());
            m.put("rootFolder", p.rootFolder());
        }
        return m;
    }

    /** Stops all workers. */
    @PreDestroy
    public void shutdown() {
        workers.values().forEach(ExecutorService::shutdownNow);
    }
}
