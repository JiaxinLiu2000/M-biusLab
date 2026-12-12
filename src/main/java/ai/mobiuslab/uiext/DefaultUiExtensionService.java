package ai.mobiuslab.uiext;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.Ids;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.common.MobiusProperties;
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

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Stream;

/**
 * Default {@link UiExtensionService}: hard checks, staging, preview screenshot, FRONTEND_CHANGE review, then an
 * atomic per-extension apply with every applied version archived for rollback. Fails closed without a screenshot.
 */
@Service
public class DefaultUiExtensionService implements UiExtensionService {

    /** Proposal statuses. */
    public static final String PENDING = "PENDING";
    /** Screenshot unavailable; the user decides whether to retry. */
    public static final String SCREENSHOT_FAILED = "SCREENSHOT_FAILED";
    /** Rejected by hard rules, the safety officer or the user. */
    public static final String DENIED = "DENIED";
    /** Escalated to the user. */
    public static final String NEEDS_USER = "NEEDS_USER";
    /** Written into frontend/src/extensions. */
    public static final String APPLIED = "APPLIED";
    /** Removed by rollback. */
    public static final String ROLLED_BACK = "ROLLED_BACK";
    /** Decision board for UI questions. */
    public static final String BOARD = "ui-extensions";
    /** Max characters of concatenated file content sent to the reviewer. */
    static final int REVIEW_CONTENT_LIMIT = 40_000;

    private static final Logger log = LoggerFactory.getLogger(DefaultUiExtensionService.class);
    private static final Duration LOCK_WAIT = Duration.ofSeconds(30);
    private static final Duration DECISION_WATCH = Duration.ofHours(24);

    private final UiProposalStore store;
    private final ObjectProvider<SafetyGate> safety;
    private final DecisionService decisions;
    private final ScreenshotProvider screenshots;
    private final MonitorBus bus;
    private final Path uiHome;
    private final Path frontendRoot;
    private final String previewBaseUrl;
    private final ExtensionValidator validator = new ExtensionValidator();
    private final Map<String, ReentrantLock> locks = new ConcurrentHashMap<>();
    private final Set<String> watching = ConcurrentHashMap.newKeySet();

    /** Spring constructor reading {@code mobius.uiext.frontend-root} and {@code mobius.uiext.preview-base-url}. */
    @Autowired
    public DefaultUiExtensionService(UiProposalStore store, ObjectProvider<SafetyGate> safety, DecisionService decisions,
                                     ScreenshotProvider screenshots, MonitorBus bus, MobiusProperties props,
                                     @Value("${mobius.uiext.frontend-root:./frontend}") String frontendRoot,
                                     @Value("${mobius.uiext.preview-base-url:http://127.0.0.1:55173}") String previewBaseUrl) {
        this(store, safety, decisions, screenshots, bus, props.homePath().resolve("uiext"), Path.of(frontendRoot),
                previewBaseUrl);
    }

    /** Full constructor (tests). */
    public DefaultUiExtensionService(UiProposalStore store, ObjectProvider<SafetyGate> safety, DecisionService decisions,
                                     ScreenshotProvider screenshots, MonitorBus bus, Path uiHome, Path frontendRoot,
                                     String previewBaseUrl) {
        this.store = store;
        this.safety = safety;
        this.decisions = decisions;
        this.screenshots = screenshots;
        this.bus = bus;
        this.uiHome = uiHome.toAbsolutePath().normalize();
        this.frontendRoot = frontendRoot.toAbsolutePath().normalize();
        this.previewBaseUrl = previewBaseUrl.endsWith("/") ? previewBaseUrl.substring(0, previewBaseUrl.length() - 1)
                : previewBaseUrl;
    }

    @Override
    public UiProposal propose(Actor actor, String projectId, String extensionId, String title, String description,
                              Map<String, String> files) {
        if (actor == null) {
            throw MobiusException.invalid("actor is required");
        }
        Map<String, String> clean = files == null ? Map.of() : new TreeMap<>(files);
        List<String> reasons = new ArrayList<>(validator.validate(extensionId, clean));
        if (title == null || title.isBlank()) {
            reasons.add("title is required [uiext.title]");
        }
        if (extensionId == null || !ExtensionValidator.EXTENSION_ID.matcher(extensionId).matches()) {
            // Not storable under an invalid folder name: report without persisting.
            return new UiProposal(null, projectId, extensionId, 0, title, description, clean, DENIED, null,
                    List.copyOf(reasons), actor.asString(), Instant.now());
        }
        UiProposal p = store.insert(new UiProposal(Ids.newId("uip"), projectId, extensionId, 0,
                title == null ? "" : title, description, clean, reasons.isEmpty() ? PENDING : DENIED, null,
                List.copyOf(reasons), actor.asString(), Instant.now()), actor);
        if (!reasons.isEmpty()) {
            emit(p, EventType.SAFETY_VERDICT, "UI extension " + extensionId + " rejected by hard rules");
            return p;
        }
        stage(p);
        return previewAndReview(p, actor);
    }

    @Override
    public UiProposal get(String proposalId) {
        return store.find(proposalId).orElseThrow(() -> MobiusException.notFound("ui proposal", proposalId));
    }

    @Override
    public List<UiProposal> applied() {
        return store.allCurrent().stream().map(v -> store.find(v.proposalId())).flatMap(Optional::stream).toList();
    }

    @Override
    public UiProposal rollback(String extensionId, Actor actor, String reason) {
        return locked(extensionId, () -> {
            UiProposalStore.AppliedVersion cur = store.current(extensionId)
                    .orElseThrow(() -> MobiusException.notFound("applied ui extension", extensionId));
            Optional<UiProposalStore.AppliedVersion> prev = store.previous(extensionId, cur.version());
            Path target = extensionDir(extensionId);
            if (prev.isPresent()) {
                replaceAtomically(Path.of(prev.get().archivePath()), target);
            } else {
                deleteTree(target);
            }
            store.setVersionStatus(extensionId, cur.version(), UiProposalStore.ROLLED_BACK, actor);
            UiProposal rolled = store.update(cur.proposalId(), ROLLED_BACK, get(cur.proposalId()).screenshotPath(),
                    List.of("rolled back" + (reason == null || reason.isBlank() ? "" : ": " + reason)), actor);
            emit(rolled, EventType.STATE_CHANGE, "UI extension " + extensionId + " v" + cur.version() + " rolled back");
            if (prev.isEmpty()) {
                return rolled;
            }
            store.setVersionStatus(extensionId, prev.get().version(), UiProposalStore.APPLIED, actor);
            return get(prev.get().proposalId());
        });
    }

    /**
     * Applies the user's answer to a SCREENSHOT_FAILED or NEEDS_USER proposal (idempotent; no-op while the question
     * is open). NEEDS_USER: approve applies, anything else denies. SCREENSHOT_FAILED: retry re-runs the preview and
     * review, anything else discards.
     */
    public UiProposal resolve(String proposalId, Actor actor) {
        UiProposal p = get(proposalId);
        if (!NEEDS_USER.equals(p.status()) && !SCREENSHOT_FAILED.equals(p.status())) {
            return p;
        }
        Optional<String> decisionId = store.decisionId(proposalId);
        if (decisionId.isEmpty()) {
            return p;
        }
        Optional<UserDecision> d = decisions.await(decisionId.get(), Duration.ZERO);
        if (d.isEmpty() || d.get().status() == DecisionStatus.OPEN) {
            return p;
        }
        String answer = d.get().status() == DecisionStatus.ANSWERED && d.get().answer() != null
                ? d.get().answer().trim().toLowerCase() : "";
        if (NEEDS_USER.equals(p.status())) {
            if ("approve".equals(answer)) {
                return apply(p, actor, List.of("approved by the user"));
            }
            return deny(p, actor, List.of("denied by the user"));
        }
        if ("retry".equals(answer)) {
            return previewAndReview(p, actor);
        }
        return deny(p, actor, List.of("discarded by the user after the screenshot failed"));
    }

    /** Answers the open decision of a proposal (if any and still open) and resolves it. */
    public UiProposal answerAndResolve(String proposalId, String answer, Actor user) {
        if (answer != null && !answer.isBlank()) {
            store.decisionId(proposalId).ifPresent(id -> {
                Optional<UserDecision> d = decisions.await(id, Duration.ZERO);
                if (d.isEmpty()) {
                    decisions.answer(id, answer, user);
                }
            });
        }
        return resolve(proposalId, user);
    }

    /** The reviewed screenshot of a proposal, if it exists on disk. */
    public Optional<Path> screenshot(String proposalId) {
        String shot = get(proposalId).screenshotPath();
        return shot == null ? Optional.empty() : Optional.of(Path.of(shot)).filter(Files::isRegularFile);
    }

    /** Preview URL served by the frontend dev server for a staged proposal. */
    public String previewUrl(String proposalId) {
        return previewBaseUrl + "/__preview__/" + proposalId;
    }

    /** Staging folder of a proposal's extension files. */
    public Path stagingDir(UiProposal p) {
        return uiHome.resolve("staging").resolve(p.id()).resolve(p.extensionId());
    }

    /** Live folder of an extension under the frontend root. */
    public Path extensionDir(String extensionId) {
        return frontendRoot.resolve("src").resolve("extensions").resolve(extensionId);
    }

    private UiProposal previewAndReview(UiProposal p, Actor actor) {
        Path png = uiHome.resolve("staging").resolve(p.id()).resolve("screenshot.png");
        ScreenshotProvider.Result shot = screenshots.capture(previewUrl(p.id()), png);
        if (!shot.ok()) {
            UiProposal failed = store.update(p.id(), SCREENSHOT_FAILED, null,
                    List.of("screenshot unavailable: " + shot.reason()), actor);
            askUser(failed, "The preview screenshot of UI extension '" + p.extensionId() + "' (" + p.title()
                    + ") could not be taken: " + shot.reason() + ". Start the frontend dev server and retry, or discard"
                    + " the change. It is never applied without a screenshot.", List.of("retry", "discard"), actor);
            emit(failed, EventType.USER_ESCALATION, "UI extension " + p.extensionId() + " screenshot failed");
            return get(p.id());
        }
        String shotPath = shot.path().toAbsolutePath().toString();
        SafetyVerdict v = gate().review(new ActionProposal(p.id() + "-r" + System.nanoTime(), actor,
                ActionKind.FRONTEND_CHANGE, "frontend/src/extensions/" + p.extensionId(),
                p.title() + (p.description() == null ? "" : ": " + p.description()), reviewContent(p.files()),
                Map.of("screenshotPath", shotPath, "previewUrl", previewUrl(p.id()))));
        store.update(p.id(), PENDING, shotPath, v.reasons(), actor);
        return switch (v.decision()) {
            case ALLOW -> apply(get(p.id()), actor, v.reasons());
            case DENY -> deny(get(p.id()), actor, v.reasons());
            case ESCALATE -> {
                UiProposal esc = store.update(p.id(), NEEDS_USER, shotPath, v.reasons(), actor);
                askUser(esc, "Apply UI extension '" + p.extensionId() + "' (" + p.title() + ")? The safety officer"
                        + " escalated it: " + String.join("; ", v.reasons()), List.of("approve", "deny"), actor);
                emit(esc, EventType.USER_ESCALATION, "UI extension " + p.extensionId() + " needs the user");
                yield get(p.id());
            }
        };
    }

    private UiProposal apply(UiProposal p, Actor actor, List<String> reasons) {
        return locked(p.extensionId(), () -> {
            UiProposal cur = get(p.id());
            if (APPLIED.equals(cur.status()) || DENIED.equals(cur.status()) || ROLLED_BACK.equals(cur.status())) {
                return cur;
            }
            Path staged = stagingDir(cur);
            if (!Files.isDirectory(staged)) {
                stage(cur);
            }
            Path archive = uiHome.resolve("versions").resolve(cur.extensionId()).resolve(String.valueOf(cur.version()));
            deleteTree(archive);
            copyTree(staged, archive);
            replaceAtomically(staged, extensionDir(cur.extensionId()));
            store.addVersion(cur.extensionId(), cur.version(), cur.id(), archive.toString(), actor);
            UiProposal done = store.update(cur.id(), APPLIED, cur.screenshotPath(), reasons, actor);
            emit(done, EventType.STATE_CHANGE, "UI extension " + cur.extensionId() + " v" + cur.version() + " applied");
            return done;
        });
    }

    private UiProposal deny(UiProposal p, Actor actor, List<String> reasons) {
        UiProposal d = store.update(p.id(), DENIED, p.screenshotPath(), reasons, actor);
        emit(d, EventType.SAFETY_VERDICT, "UI extension " + p.extensionId() + " denied");
        return d;
    }

    private void askUser(UiProposal p, String question, List<String> options, Actor actor) {
        Map<String, Object> ctx = new LinkedHashMap<>();
        ctx.put("proposalId", p.id());
        ctx.put("extensionId", p.extensionId());
        ctx.put("status", p.status());
        ctx.put("screenshotUrl", "/api/ui-extensions/proposals/" + p.id() + "/screenshot");
        ctx.put("previewUrl", previewUrl(p.id()));
        UserDecision d = decisions.request(BOARD, actor, question, options, ctx);
        store.setDecision(p.id(), d.id(), actor);
        watch(p.id(), d.id());
    }

    private void watch(String proposalId, String decisionId) {
        if (!watching.add(decisionId)) {
            return;
        }
        Thread.ofVirtual().name("uiext-decision-" + proposalId).start(() -> {
            try {
                decisions.await(decisionId, DECISION_WATCH).ifPresent(x -> resolve(proposalId, Actor.USER));
            } catch (RuntimeException e) {
                log.warn("Resolving UI proposal {} failed: {}", proposalId, e.getMessage());
            } finally {
                watching.remove(decisionId);
            }
        });
    }

    private void stage(UiProposal p) {
        Path dir = stagingDir(p);
        deleteTree(dir);
        try {
            for (Map.Entry<String, String> e : p.files().entrySet()) {
                Path f = dir.resolve(ExtensionValidator.normalize(e.getKey())).normalize();
                if (!f.startsWith(dir)) {
                    throw MobiusException.invalid("path escapes the staging folder: " + e.getKey());
                }
                Files.createDirectories(f.getParent());
                Files.writeString(f, e.getValue() == null ? "" : e.getValue(), StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("staging " + p.id() + " failed", e);
        }
    }

    private static String reviewContent(Map<String, String> files) {
        StringBuilder sb = new StringBuilder();
        new TreeMap<>(files).forEach((k, v) -> sb.append("// ===== ").append(k).append(" =====\n").append(v).append('\n'));
        return sb.length() > REVIEW_CONTENT_LIMIT
                ? sb.substring(0, REVIEW_CONTENT_LIMIT) + "\n// [truncated " + (sb.length() - REVIEW_CONTENT_LIMIT) + " chars]"
                : sb.toString();
    }

    /** Copies {@code source} next to {@code target} under a dot-name (ignored by Vite's glob), then swaps it in. */
    private static void replaceAtomically(Path source, Path target) {
        Path parent = target.getParent();
        Path tmp = parent.resolve("." + target.getFileName() + ".new-" + System.nanoTime());
        Path old = parent.resolve("." + target.getFileName() + ".old-" + System.nanoTime());
        try {
            Files.createDirectories(parent);
            copyTree(source, tmp);
            if (Files.exists(target)) {
                move(target, old);
            }
            move(tmp, target);
        } catch (IOException e) {
            if (!Files.exists(target) && Files.exists(old)) {
                try {
                    move(old, target);
                } catch (IOException ignored) {
                    log.error("Could not restore {} after a failed apply", target);
                }
            }
            throw new UncheckedIOException("applying " + target + " failed", e);
        } finally {
            deleteTree(tmp);
            deleteTree(old);
        }
    }

    private static void move(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from, to);
        }
    }

    private static void copyTree(Path from, Path to) {
        try (Stream<Path> s = Files.walk(from)) {
            for (Path p : s.toList()) {
                Path dest = to.resolve(from.relativize(p).toString());
                if (Files.isDirectory(p)) {
                    Files.createDirectories(dest);
                } else {
                    Files.createDirectories(dest.getParent());
                    Files.copy(p, dest, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("copy " + from + " -> " + to + " failed", e);
        }
    }

    private static void deleteTree(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try (Stream<Path> s = Files.walk(dir)) {
            for (Path p : s.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("delete " + dir + " failed", e);
        }
    }

    private <T> T locked(String extensionId, java.util.function.Supplier<T> body) {
        ReentrantLock lock = locks.computeIfAbsent(extensionId, k -> new ReentrantLock());
        try {
            if (!lock.tryLock(LOCK_WAIT.toMillis(), TimeUnit.MILLISECONDS)) {
                throw new MobiusException(ErrorCode.CONFLICT, "UI extension " + extensionId + " is busy");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MobiusException(ErrorCode.CONFLICT, "interrupted waiting for UI extension " + extensionId);
        }
        try {
            return body.get();
        } finally {
            lock.unlock();
        }
    }

    private SafetyGate gate() {
        SafetyGate g = safety.getIfAvailable();
        if (g == null) {
            throw new MobiusException(ErrorCode.SAFETY_DENIED, "no safety gate available; UI changes are blocked");
        }
        return g;
    }

    private void emit(UiProposal p, EventType type, String summary) {
        bus.emit(MonitorEvent.of(SourceKind.MODULE, "uiext", null, type, summary)
                .withTarget("frontend/src/extensions/" + p.extensionId()));
    }
}
