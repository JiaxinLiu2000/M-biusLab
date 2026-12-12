package ai.mobiuslab.master;

import ai.mobiuslab.agent.AgentFactory;
import ai.mobiuslab.agent.AgentRecord;
import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.Ids;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.llm.ChatRequest;
import ai.mobiuslab.llm.ChatResult;
import ai.mobiuslab.llm.LlmGateway;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.SourceKind;
import ai.mobiuslab.monitor.Span;
import ai.mobiuslab.prompt.PromptLibrary;
import ai.mobiuslab.workspace.WorkspaceManager;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** Project lifecycle before deployment: creation, preparation chat, uploads, research and design review. */
@Service
public class ProjectService {

    private static final Duration LOCK_TIMEOUT = Duration.ofSeconds(30);

    private final MasterStore store;
    private final MasterAgentBootstrap bootstrap;
    private final ChatModule chat;
    private final WebResearch research;
    private final WorkspaceManager workspace;
    private final LlmGateway llm;
    private final PromptLibrary prompts;
    private final AgentFactory factory;
    private final MonitorBus bus;
    private final MasterProperties props;
    private ai.mobiuslab.people.ResearcherService researchers;

    /** Creates the service. */
    public ProjectService(MasterStore store, MasterAgentBootstrap bootstrap, ChatModule chat, WebResearch research,
                          WorkspaceManager workspace, LlmGateway llm, PromptLibrary prompts, AgentFactory factory,
                          MonitorBus bus, MasterProperties props) {
        this.store = store;
        this.bootstrap = bootstrap;
        this.chat = chat;
        this.research = research;
        this.workspace = workspace;
        this.llm = llm;
        this.prompts = prompts;
        this.factory = factory;
        this.bus = bus;
        this.props = props;
    }

    /** Optional researcher directory: speaker context for the planner and PERSON memory notes. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setResearchers(ai.mobiuslab.people.ResearcherService researchers) {
        this.researchers = researchers;
    }

    /** Creates a project in PREPARING phase and registers its master agent. */
    public Project create(String name, String rootFolder) {
        if (name == null || name.isBlank()) {
            throw MobiusException.invalid("project name is required");
        }
        String id = Ids.newId("prj");
        Project p = store.insertProject(new Project(id, name.trim(), blankToNull(rootFolder), ProjectPhase.PREPARING,
                null, id, null, null, null, null, null, null), Actor.USER);
        try {
            bootstrap.ensureMaster(id);
            p = store.updateProject(p.withMaster(MasterSupport.masterId(id)), Actor.SYSTEM, "master registered");
        } catch (RuntimeException e) {
            store.addMessage(id, MessageRole.SYSTEM, "Master agent registration failed (will retry on deploy): " + e.getMessage(), null, false, null);
        }
        MasterSupport.emit(bus, "projects", MasterSupport.masterId(id), EventType.STATE_CHANGE, id, "project created", p);
        return p;
    }

    /** All projects. */
    public List<Project> list() {
        return store.projects();
    }

    /** One project or NOT_FOUND. */
    public Project get(String projectId) {
        Project p = store.project(projectId);
        if (p == null) {
            throw MobiusException.notFound("project", projectId);
        }
        return p;
    }

    /** Conversation messages after a cursor; only one researcher's thread when {@code researcherId} is set. */
    public List<ProjectMessage> messages(String projectId, long afterSeq, String researcherId) {
        get(projectId);
        return store.messages(projectId, Math.max(0, afterSeq), 500, blankToNull(researcherId));
    }

    /**
     * Persists a researcher's message and returns it followed by the immediate replies; the master's PERSON note
     * about the researcher is updated on a separate virtual thread so the reply is never delayed.
     */
    public List<ProjectMessage> postUserMessage(String projectId, String text, String researcherId) {
        if (text == null || text.isBlank()) {
            throw MobiusException.invalid("message text is required");
        }
        Project p = get(projectId);
        String rid = researcherId == null ? ai.mobiuslab.people.Researcher.DEFAULT_ID : researcherId;
        ProjectMessage user = store.addMessage(projectId, MessageRole.USER, text, null, false, null, rid);
        ai.mobiuslab.people.ResearcherService people = researchers;
        if (people != null) {
            Thread.ofVirtual().name("person-note-" + rid)
                    .start(() -> people.rememberQuietly(MasterSupport.masterId(projectId), rid, projectId, text));
        }
        List<ProjectMessage> out = new ArrayList<>();
        out.add(user);
        if (p.phase() == ProjectPhase.PREPARING) {
            if (chat.isUiChange(projectId, text)) {
                out.add(chat.uiChange(projectId, user));
            } else {
                out.addAll(prepReply(p, user));
            }
        } else {
            out.add(chat.handle(projectId, user));
        }
        return out;
    }

    private List<ProjectMessage> prepReply(Project p, ProjectMessage user) {
        List<ProjectMessage> out = new ArrayList<>();
        String masterId = MasterSupport.masterId(p.id());
        try (Span span = bus.start(SourceKind.MASTER, "planner", masterId, "preparation reply")) {
            String sources = "";
            try {
                List<WebResearch.Source> found = research.research(p.id(), user.content());
                if (!found.isEmpty()) {
                    sources = found.stream().map(s -> "- " + s.url() + ": " + MasterSupport.cap(s.text(), 1500))
                            .collect(Collectors.joining("\n"));
                    out.add(store.addMessage(p.id(), MessageRole.SYSTEM, "Research sources:\n"
                            + found.stream().map(s -> "- " + s.url() + " — " + MasterSupport.cap(s.text(), 300))
                            .collect(Collectors.joining("\n")), "research", false, user.id()));
                }
            } catch (RuntimeException e) {
                out.add(store.addMessage(p.id(), MessageRole.SYSTEM, "Research skipped: " + e.getMessage(), "research", false, user.id()));
            }
            try {
                Map<String, Object> vars = new LinkedHashMap<>();
                vars.put("project", Json.write(MasterInbox.projectSummary(p)));
                vars.put("uploads", uploadList(p.id()));
                vars.put("sources", sources);
                vars.put("conversation", transcript(store.recentMessages(p.id(), props.conversationWindow())));
                vars.put("speaker", MasterSupport.speaker(researchers, user.researcherId(), masterId));
                MasterSupport.Rendered r = MasterSupport.render(prompts, "master.prep.reply", vars);
                ChatResult res = llm.chat(ChatRequest.of("master.prep", masterId, r.messages())
                        .withModel(props.plannerModel()).withPrompt(r.key(), r.version()));
                out.add(store.addMessage(p.id(), MessageRole.MASTER, res.content(), "prep", false, user.id()));
                span.ok("replied");
            } catch (RuntimeException e) {
                out.add(store.addMessage(p.id(), MessageRole.SYSTEM, "Planner unavailable: " + e.getMessage(), "prep", false, user.id()));
                span.fail(e);
            }
        }
        return out;
    }

    /** Stores an uploaded file under projects/&lt;id&gt;/uploads/ in the shared workspace, deduplicated by SHA-256. */
    public ProjectUpload upload(String projectId, String fileName, byte[] bytes) {
        get(projectId);
        if (bytes == null || bytes.length == 0) {
            throw MobiusException.invalid("empty upload");
        }
        String safeName = sanitize(fileName);
        String sha = sha256(bytes);
        ProjectUpload existing = store.findUpload(projectId, sha);
        if (existing != null) {
            return existing;
        }
        String rel = "projects/" + projectId + "/uploads/" + sha.substring(0, 8) + "-" + safeName;
        workspace.withSharedWrite(rel, LOCK_TIMEOUT, () -> {
            Path target = workspace.sharedRoot().resolve(rel);
            Files.createDirectories(target.getParent());
            Files.write(target, bytes);
            return null;
        });
        ProjectUpload u;
        try {
            u = store.addUpload(new ProjectUpload(Ids.newId("upl"), projectId, safeName, rel, bytes.length, sha, null), Actor.USER);
        } catch (RuntimeException e) {
            ProjectUpload raced = store.findUpload(projectId, sha);
            if (raced == null) {
                throw e;
            }
            return raced;
        }
        store.addMessage(projectId, MessageRole.SYSTEM, "Uploaded " + safeName + " (" + bytes.length + " bytes)", "upload", false, null);
        MasterSupport.emit(bus, "projects", MasterSupport.masterId(projectId), EventType.MEMORY_WRITE, rel, "file uploaded", null);
        return u;
    }

    /** Latest design version or NOT_FOUND; once the project is past DESIGN_REVIEW, HELD_OUT tasks are omitted. */
    public DesignVersion design(String projectId) {
        DesignVersion d = store.latestDesign(projectId);
        if (d == null) {
            throw MobiusException.notFound("design", projectId);
        }
        Project p = store.project(projectId);
        if (p == null || p.phase() == ProjectPhase.PREPARING || p.phase() == ProjectPhase.DESIGN_REVIEW
                || d.body() == null || d.body().tasks() == null) {
            return d;
        }
        List<DesignDoc.Task> visible = d.body().tasks().stream()
                .filter(t -> !"HELD_OUT".equalsIgnoreCase(t.split())).toList();
        return new DesignVersion(d.id(), d.projectId(), d.version(), d.body().withTasks(visible), d.status(),
                d.createdBy(), d.createdAt());
    }

    /** Planner drafts a design (tasks from an uploaded JSONL dataset when present); phase becomes DESIGN_REVIEW. */
    public DesignVersion draftDesign(String projectId) {
        Project p = get(projectId);
        requireBeforeDeploy(p);
        String masterId = MasterSupport.masterId(projectId);
        ProjectUpload dataset = store.uploads(projectId).stream()
                .filter(u -> u.fileName().toLowerCase(Locale.ROOT).endsWith(".jsonl")).findFirst().orElse(null);
        try (Span span = bus.start(SourceKind.MASTER, "planner", masterId, "draft design")) {
            Map<String, Object> vars = new LinkedHashMap<>();
            vars.put("project", Json.write(MasterInbox.projectSummary(p)));
            vars.put("uploads", uploadList(projectId));
            vars.put("datasetNote", dataset == null ? "No dataset uploaded: invent 10-20 representative tasks."
                    : "A dataset was uploaded (" + dataset.fileName() + "); tasks will be taken from it, return at most 3 example tasks.");
            vars.put("conversation", transcript(store.recentMessages(projectId, props.conversationWindow())));
            MasterSupport.Rendered r = MasterSupport.render(prompts, "master.design.draft", vars);
            DesignDoc doc = llm.chatStructured(ChatRequest.of("master.design", masterId, r.messages())
                    .withModel(props.plannerModel()).withPrompt(r.key(), r.version())
                .withThinking(true).withMaxTokens(ChatRequest.REASONING_MAX_TOKENS), DesignDoc.SCHEMA, DesignDoc.class);
            if (dataset != null) {
                doc = doc.withTasks(DatasetSplitter.split(readShared(dataset.workspacePath())));
            }
            validate(doc);
            DesignVersion v = store.addDesign(projectId, doc, Actor.master(masterId));
            store.updateProject(p.withGoal(doc.goal()).withPhase(ProjectPhase.DESIGN_REVIEW), Actor.master(masterId), "design drafted");
            store.addMessage(projectId, MessageRole.MASTER, "Design v" + v.version() + " drafted. Please review it.", "design", false, null);
            span.ok("design v" + v.version());
            return v;
        }
    }

    /** Stores a user-edited design body as a new version. */
    public DesignVersion updateDesign(String projectId, String bodyJson) {
        Project p = get(projectId);
        requireBeforeDeploy(p);
        DesignDoc doc = Json.read(bodyJson, DesignDoc.class);
        validate(doc);
        DesignVersion v = store.addDesign(projectId, doc, Actor.USER);
        store.updateProject(p.withGoal(doc.goal()).withPhase(ProjectPhase.DESIGN_REVIEW), Actor.USER, "design edited by user");
        return v;
    }

    /** Approves a design version (supersedes all others). */
    public DesignVersion approveDesign(String projectId, int version) {
        Project p = get(projectId);
        requireBeforeDeploy(p);
        DesignVersion v = store.approveDesign(projectId, version, Actor.USER);
        store.updateProject(p.withApprovedDesign(v.id()).withPhase(ProjectPhase.DESIGN_REVIEW), Actor.USER, "design approved");
        MasterSupport.emit(bus, "projects", MasterSupport.masterId(projectId), EventType.DECISION, v.id(), "design v" + version + " approved", null);
        return v;
    }

    /** Agents belonging to the project (the master and its sub-agents). */
    public List<AgentRecord> agents(String projectId) {
        String masterId = MasterSupport.masterId(get(projectId).id());
        return factory.list().stream()
                .filter(a -> masterId.equals(a.id()) || masterId.equals(a.parentAgentId())).toList();
    }

    /** Council decisions of the project. */
    public List<CouncilDecision> council(String projectId) {
        get(projectId);
        return store.decisions(projectId);
    }

    /** Validates the structural minimum of a design. */
    static void validate(DesignDoc d) {
        if (d == null || d.goal() == null || d.goal().isBlank()) {
            throw MobiusException.invalid("design goal is required");
        }
        if (d.teamPlan().isEmpty()) {
            throw MobiusException.invalid("design teamPlan must not be empty");
        }
        if (d.criteria() == null || d.criteria().criteria().isEmpty()) {
            throw MobiusException.invalid("design criteria must not be empty");
        }
        if (d.tasks().isEmpty()) {
            throw MobiusException.invalid("design tasks must not be empty");
        }
    }

    /** Renders a conversation as role-prefixed lines. */
    static String transcript(List<ProjectMessage> messages) {
        return messages.stream().map(m -> m.role()
                        + (m.role() == MessageRole.USER && m.researcherId() != null ? " (" + m.researcherId() + ")" : "")
                        + ": " + MasterSupport.cap(m.content(), 4000))
                .collect(Collectors.joining("\n"));
    }

    private byte[] readShared(String rel) {
        return workspace.withSharedRead(rel, LOCK_TIMEOUT, () -> Files.readAllBytes(workspace.sharedRoot().resolve(rel)));
    }

    private String uploadList(String projectId) {
        return store.uploads(projectId).stream().map(u -> "- " + u.fileName() + " (" + u.sizeBytes() + " bytes)")
                .collect(Collectors.joining("\n"));
    }

    private static void requireBeforeDeploy(Project p) {
        if (p.phase() != ProjectPhase.PREPARING && p.phase() != ProjectPhase.DESIGN_REVIEW) {
            throw new MobiusException(ErrorCode.CONFLICT, "project is " + p.phase() + "; design can only change before deploy");
        }
    }

    private static String sanitize(String fileName) {
        String n = fileName == null ? "upload.bin" : Path.of(fileName.replace('\\', '/')).getFileName().toString();
        n = n.replaceAll("[^A-Za-z0-9._-]", "_");
        return n.isBlank() || n.startsWith(".") ? "upload" + n : n;
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
