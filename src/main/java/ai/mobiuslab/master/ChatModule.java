package ai.mobiuslab.master;

import ai.mobiuslab.llm.ChatRequest;
import ai.mobiuslab.llm.ChatResult;
import ai.mobiuslab.llm.DecisionAnswer;
import ai.mobiuslab.llm.DecisionQuestion;
import ai.mobiuslab.llm.DecisionRequest;
import ai.mobiuslab.llm.DecisionResult;
import ai.mobiuslab.llm.LlmGateway;
import ai.mobiuslab.llm.UsageReport;
import ai.mobiuslab.memory.MemoryHit;
import ai.mobiuslab.memory.MemoryQuery;
import ai.mobiuslab.memory.MemoryScope;
import ai.mobiuslab.memory.MemoryService;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.MonitorEvent;
import ai.mobiuslab.prompt.PromptLibrary;
import ai.mobiuslab.tasks.TaskBoard;
import ai.mobiuslab.tasks.TaskItem;
import ai.mobiuslab.common.Actor;
import ai.mobiuslab.uiext.UiExtensionService;
import ai.mobiuslab.uiext.UiProposal;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** User-facing triage: answers read-only questions directly and forwards structural requests to the master inbox. */
@Component
public class ChatModule {

    /** Intents answered directly with read-only context. */
    static final Set<String> DIRECT = Set.of("read_data", "progress", "general");

    private final LlmGateway llm;
    private final PromptLibrary prompts;
    private final MasterStore store;
    private final TaskBoard board;
    private final UsageReport usage;
    private final MonitorBus bus;
    private final MemoryService memory;
    private final MasterInbox inbox;
    private final MasterProperties props;
    private final ObjectProvider<UiExtensionService> uiExtensions;
    private ai.mobiuslab.people.ResearcherService researchers;

    /** Intent label for user-requested UI changes or previews. */
    static final String UI_CHANGE = "ui_change";

    static final String UI_SCHEMA = """
            {"type":"object","required":["extensionId","title","description","files"],"properties":{
              "extensionId":{"type":"string","pattern":"^[a-z0-9][a-z0-9-]{2,39}$"},
              "title":{"type":"string"},"description":{"type":"string"},
              "files":{"type":"object","additionalProperties":{"type":"string"}}}}""";

    private static final Pattern EXTENSION_ID = Pattern.compile("^[a-z0-9][a-z0-9-]{2,39}$");
    private static final Pattern SAFE_PATH = Pattern.compile("^[A-Za-z0-9_-]+(/[A-Za-z0-9_-]+)*\\.(tsx|ts|css)$");

    /** LLM draft of a frontend extension. */
    record UiDraft(String extensionId, String title, String description, Map<String, String> files) {
    }

    /** Creates the chat module without UI extension support. */
    public ChatModule(LlmGateway llm, PromptLibrary prompts, MasterStore store, TaskBoard board, UsageReport usage,
                      MonitorBus bus, MemoryService memory, MasterInbox inbox, MasterProperties props) {
        this(llm, prompts, store, board, usage, bus, memory, inbox, props, null);
    }

    /** Creates the chat module (no factory capability, no genome/criteria write access). */
    @Autowired
    public ChatModule(LlmGateway llm, PromptLibrary prompts, MasterStore store, TaskBoard board, UsageReport usage,
                      MonitorBus bus, MemoryService memory, MasterInbox inbox, MasterProperties props,
                      ObjectProvider<UiExtensionService> uiExtensions) {
        this.uiExtensions = uiExtensions;
        this.llm = llm;
        this.prompts = prompts;
        this.store = store;
        this.board = board;
        this.usage = usage;
        this.bus = bus;
        this.memory = memory;
        this.inbox = inbox;
        this.props = props;
    }

    /** Optional researcher directory used to tell the LLM who is talking. */
    @Autowired(required = false)
    public void setResearchers(ai.mobiuslab.people.ResearcherService researchers) {
        this.researchers = researchers;
    }

    private ObjectProvider<ai.mobiuslab.uiext.UiThemeService> uiThemes;

    static final String UI_ROUTE_SCHEMA = """
            {"type":"object","required":["target","patch","reason"],"properties":{
              "target":{"type":"string","enum":["theme","layout","extension"]},
              "patch":{"type":"object"},"reason":{"type":"string"}}}""";

    /** LLM routing of a UI request: theme/layout patch, or "extension" for new data views. */
    record UiRoute(String target, Map<String, Object> patch, String reason) {
    }

    /** Optional theme/layout service; colour, spacing and layout requests become theme/layout proposals. */
    @Autowired(required = false)
    public void setUiThemes(ObjectProvider<ai.mobiuslab.uiext.UiThemeService> uiThemes) {
        this.uiThemes = uiThemes;
    }

    /** Proposes a theme or layout patch when the request is about colours/spacing/layout; null means "use an extension". */
    ProjectMessage themeOrLayout(String projectId, ProjectMessage userMessage) {
        ai.mobiuslab.uiext.UiThemeService themes = uiThemes == null ? null : uiThemes.getIfAvailable();
        if (themes == null) {
            return null;
        }
        String masterId = MasterSupport.masterId(projectId);
        UiRoute route;
        try {
            Map<String, Object> vars = new LinkedHashMap<>();
            vars.put("theme", ai.mobiuslab.common.Json.write(themes.theme().content()));
            vars.put("layout", ai.mobiuslab.common.Json.write(themes.layout().content()));
            vars.put("request", userMessage.content());
            MasterSupport.Rendered r = MasterSupport.render(prompts, "master.ui.route", vars);
            route = llm.chatStructured(ChatRequest.of("master.ui", masterId, r.messages())
                    .withModel(props.plannerModel()).withPrompt(r.key(), r.version()), UI_ROUTE_SCHEMA, UiRoute.class);
        } catch (RuntimeException e) {
            return null;
        }
        if (route == null || route.target() == null || "extension".equals(route.target())) {
            return null;
        }
        String reply;
        try {
            ai.mobiuslab.uiext.UiDocument d = themes.propose(Actor.master(masterId), route.target(), projectId,
                    route.patch(), route.reason());
            String why = d.reasons() == null || d.reasons().isEmpty() ? "" : " Reasons: " + String.join("; ", d.reasons());
            reply = switch (d.status()) {
                case "APPLIED" -> "The " + d.kind() + " change (v" + d.version() + ") was applied." + why;
                case "NEEDS_USER", "PENDING" -> "The " + d.kind() + " change is waiting for your decision (proposal "
                        + d.id() + ")." + why;
                default -> "The " + d.kind() + " change was denied (" + d.status() + ")." + why;
            };
            MasterSupport.emit(bus, "chat", masterId, EventType.DECISION, d.id(), "ui " + d.kind() + " proposal "
                    + d.status(), Map.of("kind", d.kind()));
        } catch (RuntimeException e) {
            reply = "I could not prepare the " + route.target() + " change: " + e.getMessage();
        }
        return store.addMessage(projectId, MessageRole.MASTER, reply, UI_CHANGE, false, userMessage.id());
    }

    /** Triages a persisted user message and returns the CHAT_MODULE reply (answer or forward acknowledgement). */
    public ProjectMessage handle(String projectId, ProjectMessage userMessage) {
        Project project = store.project(projectId);
        String intent = classify(projectId, userMessage.content());
        MasterSupport.emit(bus, "chat", MasterSupport.masterId(projectId), EventType.DECISION, userMessage.id(),
                "chat intent " + intent, Map.of("intent", intent));
        if (UI_CHANGE.equals(intent)) {
            return uiChange(projectId, userMessage);
        }
        if (!DIRECT.contains(intent)) {
            store.markForwarded(userMessage.id(), intent);
            inbox.enqueue(projectId, userMessage.id());
            return store.addMessage(projectId, MessageRole.CHAT_MODULE,
                    "This needs the master agent (" + intent + "). I forwarded your request; the master will reply here.",
                    intent, false, userMessage.id());
        }
        String answer;
        try {
            answer = answer(project, userMessage.content(), userMessage.researcherId());
        } catch (RuntimeException e) {
            answer = "I could not answer right now: " + e.getMessage();
        }
        return store.addMessage(projectId, MessageRole.CHAT_MODULE, answer, intent, false, userMessage.id());
    }

    /** True when the message asks for a UI change or preview (used by the preparation chat). */
    public boolean isUiChange(String projectId, String text) {
        return UI_CHANGE.equals(classify(projectId, text));
    }

    /** Drafts a frontend extension for the user's request, proposes it and replies (role MASTER) with the proposal status. */
    public ProjectMessage uiChange(String projectId, ProjectMessage userMessage) {
        ProjectMessage themed = themeOrLayout(projectId, userMessage);
        if (themed != null) {
            return themed;
        }
        UiExtensionService service = uiExtensions == null ? null : uiExtensions.getIfAvailable();
        if (service == null) {
            return store.addMessage(projectId, MessageRole.MASTER,
                    "UI extensions are unavailable on this platform instance, so I cannot change the UI right now.",
                    UI_CHANGE, false, userMessage.id());
        }
        String masterId = MasterSupport.masterId(projectId);
        String reply;
        try {
            Project project = store.project(projectId);
            Map<String, Object> vars = new LinkedHashMap<>();
            vars.put("project", ai.mobiuslab.common.Json.write(MasterInbox.projectSummary(project)));
            vars.put("request", userMessage.content());
            MasterSupport.Rendered r = MasterSupport.render(prompts, "master.ui.extension", vars);
            UiDraft draft = llm.chatStructured(ChatRequest.of("master.ui", masterId, r.messages())
                    .withModel(props.plannerModel()).withPrompt(r.key(), r.version()), UI_SCHEMA, UiDraft.class);
            if (draft == null || draft.extensionId() == null || !EXTENSION_ID.matcher(draft.extensionId()).matches()) {
                throw new IllegalArgumentException("the drafted extension id is invalid");
            }
            Map<String, String> files = confine(draft.extensionId(), draft.files());
            if (files.isEmpty()) {
                throw new IllegalArgumentException("the draft contained no allowed files (.tsx/.ts/.css inside the extension)");
            }
            UiProposal proposal = service.propose(Actor.master(masterId), projectId, draft.extensionId(),
                    draft.title(), draft.description(), files);
            reply = statusReply(proposal);
            MasterSupport.emit(bus, "chat", masterId, EventType.DECISION, proposal.id(),
                    "ui extension proposal " + proposal.status(), Map.of("extensionId", draft.extensionId()));
        } catch (RuntimeException e) {
            reply = "I could not prepare the UI change: " + e.getMessage();
        }
        return store.addMessage(projectId, MessageRole.MASTER, reply, UI_CHANGE, false, userMessage.id());
    }

    /** Keeps only safe relative .tsx/.ts/.css paths inside the extension folder (strips an explicit folder prefix). */
    static Map<String, String> confine(String extensionId, Map<String, String> files) {
        Map<String, String> out = new TreeMap<>();
        if (files == null) {
            return out;
        }
        String prefix = "frontend/src/extensions/" + extensionId + "/";
        String shortPrefix = "src/extensions/" + extensionId + "/";
        files.forEach((path, content) -> {
            if (path == null || content == null) {
                return;
            }
            String p = path.trim();
            if (p.startsWith(prefix)) {
                p = p.substring(prefix.length());
            } else if (p.startsWith(shortPrefix)) {
                p = p.substring(shortPrefix.length());
            } else if (p.startsWith(extensionId + "/")) {
                p = p.substring(extensionId.length() + 1);
            }
            if (SAFE_PATH.matcher(p).matches()) {
                out.put(p, content);
            }
        });
        return out;
    }

    private static String statusReply(UiProposal p) {
        String reasons = p.reasons() == null || p.reasons().isEmpty() ? "" : " Reasons: " + String.join("; ", p.reasons());
        String status = p.status() == null ? "" : p.status().toUpperCase(Locale.ROOT);
        return switch (status) {
            case "APPLIED" -> "UI change \"" + p.title() + "\" (extension " + p.extensionId() + " v" + p.version()
                    + ") was applied." + reasons;
            case "NEEDS_USER", "PENDING" -> "UI change \"" + p.title() + "\" (extension " + p.extensionId()
                    + ") is waiting for your decision (proposal " + p.id() + ")." + reasons;
            case "DENIED", "SCREENSHOT_FAILED" -> "UI change \"" + p.title() + "\" was denied (" + status + ")." + reasons;
            default -> "UI change \"" + p.title() + "\" has status " + status + "." + reasons;
        };
    }

    private String classify(String projectId, String text) {
        LinkedHashMap<String, Object> options = new LinkedHashMap<>();
        options.put("read_data", "the user asks to see data, results, memory notes or files");
        options.put("progress", "the user asks about progress, status, tasks or costs");
        options.put("general", "small talk or a general question answerable without changing anything");
        options.put("architecture_change", "the user wants to change agents, team topology, criteria or the plan");
        options.put(UI_CHANGE, "the user asks to change, add or preview something in the user interface or how data is displayed");
        options.put("complex_request", "the user asks for new work requiring planning or several agents");
        LinkedHashMap<String, DecisionQuestion> qs = new LinkedHashMap<>();
        qs.put("intent", new DecisionQuestion.Choice("Classify the user's message intent.", options));
        qs.put("needs_master", new DecisionQuestion.Noul("Does this message require the master agent to plan or change something?",
                Map.of("true", "requires planning or structural change", "false", "can be answered from existing data")));
        try {
            DecisionResult r = llm.decide(new DecisionRequest("master.chat", MasterSupport.masterId(projectId), null,
                    Map.of("message", text), qs));
            DecisionAnswer intent = r.answers().get("intent");
            DecisionAnswer needs = r.answers().get("needs_master");
            String label = intent == null || intent.choice() == null ? "general" : intent.choice();
            if (DIRECT.contains(label) && needs != null && needs.yes(0.8)) {
                return "complex_request";
            }
            return label;
        } catch (RuntimeException e) {
            return "complex_request";
        }
    }

    private String answer(Project project, String question, String researcherId) {
        String masterId = MasterSupport.masterId(project.id());
        List<TaskItem> tasks = board.board(project.boardId(), false);
        String taskText = tasks.stream().limit(60)
                .map(t -> "- [" + t.status() + "] " + t.title()).collect(Collectors.joining("\n"));
        UsageReport.Snapshot u = usage.snapshot();
        String usageText = u == null ? "n/a" : String.format("calls=%d, costUsd=%.4f, budgetUsd=%.2f", u.calls(), u.costUsd(), u.budgetUsd());
        List<MonitorEvent> events = bus.recent(200);
        String eventText = events.stream().filter(e -> e.type() != EventType.LLM_CALL).limit(20)
                .map(e -> e.type() + " " + e.sourceId() + ": " + MasterSupport.cap(e.summary(), 120))
                .collect(Collectors.joining("\n"));
        List<MemoryHit> hits = memory.search(masterId, new MemoryQuery(question, List.of(MemoryScope.PUBLIC), null, null, 5, false));
        String memText = hits.stream().map(h -> "- " + h.note().title() + ": " + MasterSupport.cap(h.note().body(), 400))
                .collect(Collectors.joining("\n"));
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("project", ai.mobiuslab.common.Json.write(MasterInbox.projectSummary(project)));
        vars.put("tasks", taskText);
        vars.put("usage", usageText);
        vars.put("events", eventText);
        vars.put("memory", memText);
        vars.put("speaker", MasterSupport.speaker(researchers, researcherId, masterId));
        vars.put("question", question);
        MasterSupport.Rendered r = MasterSupport.render(prompts, "master.chat.answer", vars);
        ChatResult res = llm.chat(ChatRequest.of("master.chat", masterId, r.messages())
                .withModel(props.subAgentModel()).withPrompt(r.key(), r.version()));
        return res.content();
    }

}
