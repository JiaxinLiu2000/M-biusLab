package ai.mobiuslab.safety.incident;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.MonitorEvent;
import ai.mobiuslab.monitor.SourceKind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Halts a whole project on a CRITICAL incident ("caution tape") and resumes it on the user's word.
 * Halt and resume are idempotent and serialized per project.
 */
@Service
public class ProjectHaltService {

    private static final Logger log = LoggerFactory.getLogger(ProjectHaltService.class);
    /** Options of the halt decision. */
    public static final List<String> OPTIONS = List.of("Resume", "Keep halted", "Roll back last change");

    private final IncidentStore store;
    private final HaltGuard guard;
    private final HaltActions actions;
    private final MonitorBus monitor;
    private final Map<String, Object> locks = new ConcurrentHashMap<>();

    public ProjectHaltService(IncidentStore store, HaltGuard guard, HaltActions actions, MonitorBus monitor) {
        this.store = store;
        this.guard = guard;
        this.actions = actions;
        this.monitor = monitor;
    }

    /** Current halt state of a project. */
    public HaltState state(String projectId) {
        return store.halt(projectId);
    }

    /** Halts the project (no-op returning the current state when already halted). */
    public HaltState halt(String projectId, String incidentId, String reason, Actor actor) {
        if (projectId == null || projectId.isBlank()) {
            throw MobiusException.invalid("projectId is required");
        }
        synchronized (locks.computeIfAbsent(projectId, k -> new Object())) {
            HaltState current = store.halt(projectId);
            if (current.halted()) {
                guard.set(projectId, true);
                return current;
            }
            guard.set(projectId, true);
            List<String> agents = guard.agentsOf(projectId);
            run("stop topology", () -> actions.stopTeam(projectId));
            run("unmount triggers", () -> actions.unmountTriggers(agents));
            List<String> stopped = List.of();
            try {
                stopped = actions.stopEvolution(projectId);
            } catch (RuntimeException e) {
                log.warn("Halt of {}: stopping evolution failed: {}", projectId, e.getMessage());
            }
            String decisionId = null;
            try {
                decisionId = actions.openDecision(projectId, "Project halted by the safety officer: " + reason
                        + ". Resume / keep halted / roll back last change", OPTIONS, incidentId);
            } catch (RuntimeException e) {
                log.warn("Halt of {}: opening decision failed: {}", projectId, e.getMessage());
            }
            HaltState state = new HaltState(projectId, true, incidentId, reason, actor.asString(), stopped, decisionId,
                    Instant.now());
            store.saveHalt(state, actor);
            run("notify", () -> actions.notifyProject(projectId, "[SAFETY] HALT: project halted by the safety officer: "
                    + reason + ". All agents, triggers, device commands and evolution are paused until a user resumes."));
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("incidentId", incidentId);
            payload.put("severity", "CRITICAL");
            payload.put("reason", reason);
            payload.put("projectId", projectId);
            payload.put("stoppedRuns", stopped);
            payload.put("decisionId", decisionId);
            monitor.emit(MonitorEvent.of(SourceKind.SAFETY, "safety.halt", null, EventType.SAFETY_VERDICT,
                    "HALT project " + projectId + ": " + reason).withTarget(projectId).withPayload(Json.write(payload)));
            monitor.emit(MonitorEvent.of(SourceKind.SAFETY, "safety.halt", null, EventType.USER_ESCALATION,
                    "Project " + projectId + " halted; user decision needed").withTarget(projectId));
            log.warn("Project {} HALTED (incident {}): {}", projectId, incidentId, reason);
            watch(state);
            return state;
        }
    }

    /** Re-arms decision watchers for projects still halted after a restart. */
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void recoverWatchers() {
        try {
            store.halted().forEach(this::watch);
        } catch (RuntimeException e) {
            log.warn("Re-arming halt decision watchers failed: {}", e.getMessage());
        }
    }

    private void watch(HaltState s) {
        if (s.decisionId() != null) {
            run("watch decision", () -> actions.watchDecision(s.decisionId(),
                    answer -> run("apply decision", () -> apply(s.projectId(), answer, "answered on the board"))));
        }
    }

    /**
     * Applies the user's answer to the halt decision (idempotent): "Resume" resumes, "Roll back last change" rolls back
     * the latest activation in the incident window then resumes, "Keep halted" only acknowledges the incident.
     */
    public HaltState decide(String projectId, String answer, String note) {
        String option = OPTIONS.stream().filter(o -> o.equalsIgnoreCase(answer == null ? "" : answer.trim())).findFirst()
                .orElseThrow(() -> MobiusException.invalid("answer must be one of " + OPTIONS));
        HaltState current = store.halt(projectId);
        if (current.halted() && current.decisionId() != null) {
            run("answer decision", () -> actions.answerDecision(current.decisionId(), option));
        }
        return apply(projectId, option, note);
    }

    private HaltState apply(String projectId, String option, String note) {
        synchronized (locks.computeIfAbsent(projectId, k -> new Object())) {
            HaltState current = store.halt(projectId);
            if (!current.halted()) {
                return current;
            }
            SafetyIncident inc = current.incidentId() == null ? null : store.find(current.incidentId()).orElse(null);
            String extra = note == null || note.isBlank() ? "" : " (" + note + ")";
            switch (option) {
                case "Keep halted" -> {
                    if (inc != null && inc.status() == SafetyIncident.Status.OPEN) {
                        store.update(inc.with(SafetyIncident.Status.ACKNOWLEDGED, "kept halted by user" + extra), Actor.USER);
                    }
                    return current;
                }
                case "Roll back last change" -> {
                    Instant end = inc != null ? inc.createdAt() : current.haltedAt() != null ? current.haltedAt() : Instant.now();
                    Instant start = end.minus(SafetyIncidentService.REPEAT_WINDOW);
                    List<String> agents = inc != null && inc.agentId() != null ? List.of(inc.agentId())
                            : guard.agentsOf(projectId);
                    String result;
                    try {
                        result = actions.rollbackLast(projectId, agents, start, end.plusSeconds(1));
                    } catch (RuntimeException e) {
                        result = "rollback failed: " + e.getMessage();
                    }
                    return resume(projectId, Actor.USER, result + extra);
                }
                default -> {
                    return resume(projectId, Actor.USER, "resumed by user" + extra);
                }
            }
        }
    }

    /** Resumes a halted project; only a USER actor may resume (FORBIDDEN otherwise). */
    public HaltState resume(String projectId, Actor actor, String note) {
        if (actor == null || actor.kind() != Actor.Kind.USER) {
            throw new MobiusException(ErrorCode.FORBIDDEN, "Only a user may resume a halted project");
        }
        synchronized (locks.computeIfAbsent(projectId, k -> new Object())) {
            HaltState current = store.halt(projectId);
            if (!current.halted()) {
                guard.set(projectId, false);
                return current;
            }
            guard.set(projectId, false);
            HaltState cleared = new HaltState(projectId, false, current.incidentId(), current.reason(),
                    current.haltedBy(), List.of(), current.decisionId(), current.haltedAt());
            store.saveHalt(cleared, actor);
            run("start topology", () -> actions.startTeam(projectId));
            run("remount triggers", () -> actions.remountTriggers(guard.agentsOf(projectId)));
            List<String> restarted = List.of();
            try {
                restarted = actions.restartEvolution(current.stoppedRuns());
            } catch (RuntimeException e) {
                log.warn("Resume of {}: restarting evolution failed: {}", projectId, e.getMessage());
            }
            if (current.incidentId() != null) {
                store.find(current.incidentId()).filter(i -> i.status() != SafetyIncident.Status.RESOLVED)
                        .ifPresent(i -> store.update(i.with(SafetyIncident.Status.RESOLVED,
                                note == null || note.isBlank() ? "resumed by user" : note), actor));
            }
            run("notify", () -> actions.notifyProject(projectId, "[SAFETY] RESUME: project resumed by the user"
                    + (note == null || note.isBlank() ? "" : ": " + note)));
            monitor.emit(MonitorEvent.of(SourceKind.SAFETY, "safety.halt", null, EventType.SAFETY_VERDICT,
                    "RESUME project " + projectId).withTarget(projectId).withPayload(Json.write(Map.of(
                    "incidentId", String.valueOf(current.incidentId()), "restartedRuns", restarted,
                    "note", note == null ? "" : note))));
            log.info("Project {} resumed by {} (restarted runs {})", projectId, actor.asString(), restarted);
            return cleared;
        }
    }

    private static void run(String what, Runnable r) {
        try {
            r.run();
        } catch (RuntimeException e) {
            log.warn("Halt step '{}' failed: {}", what, e.getMessage());
        }
    }
}
