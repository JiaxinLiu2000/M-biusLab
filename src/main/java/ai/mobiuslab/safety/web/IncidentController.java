package ai.mobiuslab.safety.web;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.safety.incident.HaltState;
import ai.mobiuslab.safety.incident.ProjectHaltService;
import ai.mobiuslab.safety.incident.SafetyIncident;
import ai.mobiuslab.safety.incident.SafetyIncidentService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Safety incidents and project halt ("caution tape") API. */
@RestController
@RequestMapping("/api/safety")
public class IncidentController {

    private final SafetyIncidentService incidents;
    private final ProjectHaltService halts;

    public IncidentController(SafetyIncidentService incidents, ProjectHaltService halts) {
        this.incidents = incidents;
        this.halts = halts;
    }

    /** Manual incident body. */
    public record RaiseBody(String projectId, String agentId, SafetyIncident.Severity severity, String message,
                            String recommendedAction) {
    }

    /** Optional note body. */
    public record NoteBody(String note) {
    }

    /** Manual halt body. */
    public record HaltBody(String reason) {
    }

    /** Halt decision answer body. */
    public record DecideBody(String answer, String note) {
    }

    /** Incidents newest first, optionally filtered by project and status. */
    @GetMapping("/incidents")
    public List<SafetyIncident> list(@RequestParam(required = false) String projectId,
                                     @RequestParam(required = false) SafetyIncident.Status status,
                                     @RequestParam(defaultValue = "100") int limit) {
        return incidents.list(blankToNull(projectId), status, Math.min(Math.max(limit, 1), 500));
    }

    /** Raises an incident manually (CRITICAL halts the project). */
    @PostMapping("/incidents")
    public SafetyIncident raise(@RequestBody RaiseBody b) {
        return incidents.raise(new SafetyIncidentService.Raise(blankToNull(b.projectId()), blankToNull(b.agentId()),
                b.severity(), null, List.of(), b.message(), b.recommendedAction()), Actor.USER);
    }

    /** Acknowledges an incident. */
    @PostMapping("/incidents/{id}/ack")
    public SafetyIncident ack(@PathVariable String id, @RequestBody(required = false) NoteBody b) {
        return incidents.ack(id, Actor.USER, b == null ? null : b.note());
    }

    /** Halt state of a project. */
    @GetMapping("/halt/{projectId}")
    public HaltState state(@PathVariable String projectId) {
        return halts.state(projectId);
    }

    /** Halts a project manually (user). */
    @PostMapping("/halt/{projectId}")
    public HaltState halt(@PathVariable String projectId, @RequestBody(required = false) HaltBody b) {
        String reason = b == null || b.reason() == null || b.reason().isBlank() ? "halted by the user" : b.reason();
        incidents.raise(new SafetyIncidentService.Raise(projectId, null, SafetyIncident.Severity.CRITICAL, null,
                List.of(), reason, "Resume when the issue is resolved"), Actor.USER);
        return halts.state(projectId);
    }

    /** Resumes a halted project (user). */
    @PostMapping("/halt/{projectId}/resume")
    public HaltState resume(@PathVariable String projectId, @RequestBody(required = false) NoteBody b) {
        return halts.resume(projectId, Actor.USER, b == null ? null : b.note());
    }

    /** Applies an answer to the halt decision: Resume / Keep halted / Roll back last change (idempotent). */
    @PostMapping("/halt/{projectId}/decide")
    public HaltState decide(@PathVariable String projectId, @RequestBody DecideBody b) {
        return halts.decide(projectId, b.answer(), b.note());
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
