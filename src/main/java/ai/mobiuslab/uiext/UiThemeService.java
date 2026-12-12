package ai.mobiuslab.uiext;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.Ids;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.common.MobiusProperties;
import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.MonitorEvent;
import ai.mobiuslab.monitor.SourceKind;
import ai.mobiuslab.safety.ActionKind;
import ai.mobiuslab.safety.ActionProposal;
import ai.mobiuslab.safety.SafetyGate;
import ai.mobiuslab.safety.SafetyVerdict;
import ai.mobiuslab.tasks.DecisionService;
import ai.mobiuslab.tasks.DecisionStatus;
import ai.mobiuslab.tasks.UserDecision;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Theme tokens and layout as versioned, agent-modifiable documents. Every proposal passes {@link ThemeValidator};
 * user proposals then apply directly, agent/master proposals are screenshotted on the frontend preview route and
 * reviewed as FRONTEND_CHANGE (no screenshot = escalate to the user, never silent apply). Rollback restores the
 * previous applied version, or the built-in defaults.
 */
@Service
public class UiThemeService {

    /** Proposal waiting for review. */
    public static final String PENDING = "PENDING";
    /** Escalated to the user. */
    public static final String NEEDS_USER = "NEEDS_USER";
    /** Rejected by hard rules, the safety officer or the user. */
    public static final String DENIED = "DENIED";
    /** The live version. */
    public static final String APPLIED = "APPLIED";
    /** Replaced by a newer applied version (restorable). */
    public static final String SUPERSEDED = "SUPERSEDED";
    /** Removed by rollback. */
    public static final String ROLLED_BACK = "ROLLED_BACK";
    /** Decision board for theme/layout questions. */
    public static final String BOARD = "ui-theme";

    private static final Logger log = LoggerFactory.getLogger(UiThemeService.class);
    private static final Duration DECISION_WATCH = Duration.ofHours(24);

    private final UiThemeStore store;
    private final ObjectProvider<SafetyGate> safety;
    private final DecisionService decisions;
    private final ScreenshotProvider screenshots;
    private final MonitorBus bus;
    private final Path home;
    private final String previewBaseUrl;
    private final ThemeValidator validator = new ThemeValidator();
    private final Map<String, Object> kindLocks = Map.of(UiDocument.THEME, new Object(), UiDocument.LAYOUT, new Object());
    private final Set<String> watching = ConcurrentHashMap.newKeySet();

    /** Spring constructor reading {@code mobius.uiext.preview-base-url}. */
    @Autowired
    public UiThemeService(UiThemeStore store, ObjectProvider<SafetyGate> safety, DecisionService decisions,
                          ScreenshotProvider screenshots, MonitorBus bus, MobiusProperties props,
                          @Value("${mobius.uiext.preview-base-url:http://127.0.0.1:55173}") String previewBaseUrl) {
        this(store, safety, decisions, screenshots, bus, props.homePath().resolve("uitheme"), previewBaseUrl);
    }

    /** Full constructor (tests). */
    public UiThemeService(UiThemeStore store, ObjectProvider<SafetyGate> safety, DecisionService decisions,
                          ScreenshotProvider screenshots, MonitorBus bus, Path home, String previewBaseUrl) {
        this.store = store;
        this.safety = safety;
        this.decisions = decisions;
        this.screenshots = screenshots;
        this.bus = bus;
        this.home = home.toAbsolutePath().normalize();
        this.previewBaseUrl = previewBaseUrl.endsWith("/") ? previewBaseUrl.substring(0, previewBaseUrl.length() - 1)
                : previewBaseUrl;
    }

    /** The applied theme, or the built-in default (version 0). */
    public UiDocument theme() {
        return current(UiDocument.THEME);
    }

    /** The applied layout, or the built-in default (version 0). */
    public UiDocument layout() {
        return current(UiDocument.LAYOUT);
    }

    /** The applied document of a kind, or its default. */
    public UiDocument current(String kind) {
        checkKind(kind);
        return store.current(kind).orElseGet(() -> defaults(kind));
    }

    /** A proposal or version by id. */
    public UiDocument get(String id) {
        return store.find(id).orElseThrow(() -> MobiusException.notFound("ui document", id));
    }

    /** All versions of a kind, newest first. */
    public List<UiDocument> history(String kind) {
        checkKind(kind);
        return store.history(kind);
    }

    /**
     * Proposes a theme patch ({@code {"paper":{token:value|null}, "ink":{...}}}, null resets a token to its default)
     * or a layout patch (top-level keys replace the current ones). Returns the stored proposal with its outcome.
     */
    public UiDocument propose(Actor actor, String kind, String projectId, Map<String, Object> patch, String reason) {
        if (actor == null) {
            throw MobiusException.invalid("actor is required");
        }
        checkKind(kind);
        Map<String, Object> clean = patch == null ? Map.of() : patch;
        List<String> reasons = new ArrayList<>();
        Map<String, Object> merged;
        if (UiDocument.THEME.equals(kind)) {
            reasons.addAll(validator.validateThemePatch(clean));
            merged = reasons.isEmpty() ? mergeTheme(theme().content(), clean) : theme().content();
            if (reasons.isEmpty()) {
                reasons.addAll(validator.validateTheme(merged));
            }
        } else {
            merged = new LinkedHashMap<>(layout().content());
            merged.putAll(clean);
            reasons.addAll(validator.validateLayout(clean, merged));
        }
        UiDocument doc = store.insert(new UiDocument(Ids.newId("uit"), kind, 0, projectId, merged,
                reasons.isEmpty() ? PENDING : DENIED, reason, List.copyOf(reasons), null, actor.asString(),
                Instant.now()), actor);
        if (!reasons.isEmpty()) {
            emit(doc, EventType.SAFETY_VERDICT, "ui " + kind + " proposal rejected by hard rules");
            return doc;
        }
        if (actor.kind() == Actor.Kind.USER) {
            return apply(doc, actor, List.of("requested by the user"));
        }
        return previewAndReview(doc, actor);
    }

    /** Restores the previous applied version of a kind (or the defaults when none) and returns the live document. */
    public UiDocument rollback(String kind, Actor actor, String reason) {
        checkKind(kind);
        synchronized (kindLocks.get(kind)) {
            UiDocument cur = store.current(kind).orElseThrow(() -> MobiusException.notFound("applied ui " + kind, kind));
            store.update(cur.id(), ROLLED_BACK, cur.screenshotPath(),
                    List.of("rolled back" + (reason == null || reason.isBlank() ? "" : ": " + reason)), actor);
            Optional<UiDocument> prev = store.history(kind).stream()
                    .filter(d -> SUPERSEDED.equals(d.status()) && d.version() < cur.version()).findFirst();
            prev.ifPresent(p -> store.update(p.id(), APPLIED, p.screenshotPath(), p.reasons(), actor));
            UiDocument live = current(kind);
            emit(live, EventType.STATE_CHANGE, "ui " + kind + " v" + cur.version() + " rolled back to v" + live.version());
            return live;
        }
    }

    /** Applies the user's answer to a NEEDS_USER proposal (approve applies, anything else denies); idempotent. */
    public UiDocument resolve(String id, Actor actor) {
        UiDocument d = get(id);
        if (!NEEDS_USER.equals(d.status())) {
            return d;
        }
        Optional<UserDecision> dec = store.decisionId(id).flatMap(did -> decisions.await(did, Duration.ZERO));
        if (dec.isEmpty() || dec.get().status() == DecisionStatus.OPEN) {
            return d;
        }
        String answer = dec.get().status() == DecisionStatus.ANSWERED && dec.get().answer() != null
                ? dec.get().answer().trim().toLowerCase() : "";
        return "approve".equals(answer) ? apply(d, actor, List.of("approved by the user"))
                : deny(d, actor, List.of("denied by the user"));
    }

    /** Answers the open decision of a proposal (if still open) and resolves it. */
    public UiDocument answerAndResolve(String id, String answer, Actor user) {
        if (answer != null && !answer.isBlank()) {
            store.decisionId(id).ifPresent(did -> {
                if (decisions.await(did, Duration.ZERO).isEmpty()) {
                    decisions.answer(did, answer, user);
                }
            });
        }
        return resolve(id, user);
    }

    /** The reviewed screenshot of a proposal, if any. */
    public Optional<Path> screenshot(String id) {
        String shot = get(id).screenshotPath();
        return shot == null ? Optional.empty() : Optional.of(Path.of(shot)).filter(Files::isRegularFile);
    }

    /** Frontend preview route rendering the shell with a proposal's document. */
    public String previewUrl(UiDocument d) {
        return previewBaseUrl + "/__preview__/" + d.kind() + "/" + d.id();
    }

    private UiDocument previewAndReview(UiDocument d, Actor actor) {
        Path png = home.resolve("staging").resolve(d.id() + ".png");
        ScreenshotProvider.Result shot = screenshots.capture(previewUrl(d), png);
        if (!shot.ok()) {
            List<String> why = List.of("screenshot unavailable: " + shot.reason());
            return escalate(store.update(d.id(), NEEDS_USER, null, why, actor), actor,
                    "The " + d.kind() + " change requested by " + d.requestedBy() + " could not be screenshotted for"
                            + " the safety officer (" + shot.reason() + "). Approve it without a screenshot, or deny it.");
        }
        String shotPath = shot.path().toAbsolutePath().toString();
        SafetyVerdict v = gate().review(new ActionProposal(d.id() + "-r" + System.nanoTime(), actor,
                ActionKind.FRONTEND_CHANGE, d.kind(), "ui " + d.kind() + " change" + (d.reason() == null ? ""
                : ": " + d.reason()), Json.write(d.content()),
                Map.of("screenshotPath", shotPath, "previewUrl", previewUrl(d))));
        UiDocument reviewed = store.update(d.id(), PENDING, shotPath, v.reasons(), actor);
        return switch (v.decision()) {
            case ALLOW -> apply(reviewed, actor, v.reasons());
            case DENY -> deny(reviewed, actor, v.reasons());
            case ESCALATE -> escalate(store.update(d.id(), NEEDS_USER, shotPath, v.reasons(), actor), actor,
                    "Apply the " + d.kind() + " change requested by " + d.requestedBy() + "? The safety officer"
                            + " escalated it: " + String.join("; ", v.reasons()));
        };
    }

    private UiDocument escalate(UiDocument d, Actor actor, String question) {
        Map<String, Object> ctx = new LinkedHashMap<>();
        ctx.put("documentId", d.id());
        ctx.put("kind", d.kind());
        ctx.put("previewUrl", previewUrl(d));
        if (d.screenshotPath() != null) {
            ctx.put("screenshotUrl", "/api/ui/proposals/" + d.id() + "/screenshot");
        }
        UserDecision dec = decisions.request(BOARD, actor, question, List.of("approve", "deny"), ctx);
        store.setDecision(d.id(), dec.id(), actor);
        watch(d.id(), dec.id());
        emit(d, EventType.USER_ESCALATION, "ui " + d.kind() + " change needs the user");
        return get(d.id());
    }

    private UiDocument apply(UiDocument d, Actor actor, List<String> reasons) {
        synchronized (kindLocks.get(d.kind())) {
            UiDocument cur = get(d.id());
            if (APPLIED.equals(cur.status()) || DENIED.equals(cur.status()) || ROLLED_BACK.equals(cur.status())) {
                return cur;
            }
            store.current(d.kind()).ifPresent(live -> store.update(live.id(), SUPERSEDED, live.screenshotPath(),
                    live.reasons(), actor));
            UiDocument done = store.update(d.id(), APPLIED, cur.screenshotPath(), reasons, actor);
            emit(done, EventType.STATE_CHANGE, "ui " + d.kind() + " v" + done.version() + " applied");
            return done;
        }
    }

    private UiDocument deny(UiDocument d, Actor actor, List<String> reasons) {
        UiDocument out = store.update(d.id(), DENIED, d.screenshotPath(), reasons, actor);
        emit(out, EventType.SAFETY_VERDICT, "ui " + d.kind() + " change denied");
        return out;
    }

    private void watch(String id, String decisionId) {
        if (!watching.add(decisionId)) {
            return;
        }
        Thread.ofVirtual().name("uitheme-decision-" + id).start(() -> {
            try {
                decisions.await(decisionId, DECISION_WATCH).ifPresent(x -> resolve(id, Actor.USER));
            } catch (RuntimeException e) {
                log.warn("Resolving ui document {} failed: {}", id, e.getMessage());
            } finally {
                watching.remove(decisionId);
            }
        });
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> mergeTheme(Map<String, Object> current, Map<String, Object> patch) {
        Map<String, Object> defaults = defaultTheme();
        Map<String, Object> out = new LinkedHashMap<>();
        for (String mode : ThemeValidator.MODES) {
            Map<String, Object> tokens = new LinkedHashMap<>((Map<String, Object>) current.getOrDefault(mode,
                    defaults.get(mode)));
            Object p = patch.get(mode);
            if (p instanceof Map<?, ?> pm) {
                pm.forEach((k, v) -> tokens.put(String.valueOf(k), v == null
                        ? ((Map<String, Object>) defaults.get(mode)).get(String.valueOf(k)) : String.valueOf(v)));
            }
            // Semantic colours are never taken from proposals.
            for (String prot : ThemeValidator.PROTECTED_TOKENS) {
                tokens.put(prot, ((Map<String, Object>) defaults.get(mode)).get(prot));
            }
            out.put(mode, tokens);
        }
        return out;
    }

    /** Built-in default document of a kind (version 0). */
    public static UiDocument defaults(String kind) {
        Map<String, Object> content = UiDocument.THEME.equals(kind) ? defaultTheme() : defaultLayout();
        return new UiDocument(null, kind, 0, null, content, APPLIED, "built-in default", List.of(), null,
                Actor.SYSTEM.asString(), null);
    }

    /** Default paper/ink tokens (frontend/DESIGN.md). */
    public static Map<String, Object> defaultTheme() {
        Map<String, Object> shared = new LinkedHashMap<>();
        shared.put("--radius-chip", "4px");
        shared.put("--radius-control", "6px");
        shared.put("--radius-drawer", "12px");
        int[] space = {4, 8, 12, 16, 24, 32, 48, 64};
        for (int i = 0; i < space.length; i++) {
            shared.put("--space-" + (i + 1), space[i] + "px");
        }
        for (int fs : new int[]{11, 12, 13, 15, 20, 28}) {
            shared.put("--fs-" + fs, fs + "px");
        }
        shared.put("--dur-fast", "120ms");
        shared.put("--dur-base", "200ms");
        shared.put("--dur-slow", "320ms");
        Map<String, Object> paper = new LinkedHashMap<>();
        paper.put("--surface", "#ffffff");
        paper.put("--surface-2", "#f7f7f7");
        paper.put("--surface-3", "#efefef");
        paper.put("--ink", "#111111");
        paper.put("--ink-2", "#3a3a3a");
        paper.put("--muted", "#6b6b6b");
        paper.put("--line", "rgb(0 0 0 / 0.12)");
        paper.put("--line-strong", "rgb(0 0 0 / 0.24)");
        paper.put("--accent", "#111111");
        paper.put("--warn", "#b7791f");
        paper.put("--alert", "#c53030");
        paper.put("--ok", "#4a7c59");
        paper.putAll(shared);
        Map<String, Object> ink = new LinkedHashMap<>();
        ink.put("--surface", "#0e0e0e");
        ink.put("--surface-2", "#161616");
        ink.put("--surface-3", "#1f1f1f");
        ink.put("--ink", "#f2f2f2");
        ink.put("--ink-2", "#c8c8c8");
        ink.put("--muted", "#8a8a8a");
        ink.put("--line", "rgb(255 255 255 / 0.12)");
        ink.put("--line-strong", "rgb(255 255 255 / 0.24)");
        ink.put("--accent", "#f2f2f2");
        ink.put("--warn", "#d69e2e");
        ink.put("--alert", "#f56565");
        ink.put("--ok", "#68a17a");
        ink.putAll(shared);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("paper", paper);
        out.put("ink", ink);
        return out;
    }

    /** Default panel order, open state, dock width and canvas layers. */
    public static Map<String, Object> defaultLayout() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("panelOrder", List.of("chat", "progress", "knowledge", "evolution", "monitor", "decisions"));
        Map<String, Object> panels = new LinkedHashMap<>();
        panels.put("chat", Map.of("open", true));
        panels.put("progress", Map.of("open", true));
        panels.put("knowledge", Map.of("open", false));
        panels.put("evolution", Map.of("open", false));
        panels.put("monitor", Map.of("open", false));
        panels.put("decisions", Map.of("open", false));
        out.put("panels", panels);
        out.put("dockWidth", 380);
        out.put("canvasLayers", List.of("agents", "edges", "flow", "modules"));
        return out;
    }

    private static void checkKind(String kind) {
        if (!UiDocument.THEME.equals(kind) && !UiDocument.LAYOUT.equals(kind)) {
            throw MobiusException.invalid("kind must be theme or layout");
        }
    }

    private SafetyGate gate() {
        SafetyGate g = safety.getIfAvailable();
        if (g == null) {
            throw new MobiusException(ErrorCode.SAFETY_DENIED, "no safety gate available; UI changes are blocked");
        }
        return g;
    }

    private void emit(UiDocument d, EventType type, String summary) {
        bus.emit(MonitorEvent.of(SourceKind.MODULE, "uitheme", null, type, summary).withTarget("ui/" + d.kind()));
    }
}
