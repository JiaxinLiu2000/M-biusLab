package ai.mobiuslab.safety.incident;

import java.time.Instant;
import java.util.List;

/**
 * A safety incident raised by the officer (from verdicts, referee advisories) or manually by the user.
 *
 * @param id                incident id
 * @param projectId         affected project, nullable when the agent belongs to no project
 * @param agentId           offending agent, nullable
 * @param severity          INFO, WARN or CRITICAL (CRITICAL halts the project)
 * @param status            OPEN, ACKNOWLEDGED or RESOLVED
 * @param verdictId         source safety verdict (proposal id) or advisory id, nullable
 * @param ruleIds           hard-rule ids that fired
 * @param message           what happened
 * @param recommendedAction what the officer recommends
 * @param resolution        resolution note, nullable
 * @param createdBy         actor string of the raiser
 * @param createdAt         creation time
 * @param updatedAt         last change time
 */
public record SafetyIncident(String id, String projectId, String agentId, Severity severity, Status status,
                             String verdictId, List<String> ruleIds, String message, String recommendedAction,
                             String resolution, String createdBy, Instant createdAt, Instant updatedAt) {

    public SafetyIncident {
        ruleIds = ruleIds == null ? List.of() : List.copyOf(ruleIds);
    }

    /** Incident severity. */
    public enum Severity { INFO, WARN, CRITICAL }

    /** Incident lifecycle. */
    public enum Status { OPEN, ACKNOWLEDGED, RESOLVED }

    /** Copy with a new status and resolution note. */
    public SafetyIncident with(Status s, String note) {
        return new SafetyIncident(id, projectId, agentId, severity, s, verdictId, ruleIds, message, recommendedAction,
                note == null ? resolution : note, createdBy, createdAt, Instant.now());
    }
}
