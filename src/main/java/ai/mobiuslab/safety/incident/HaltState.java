package ai.mobiuslab.safety.incident;

import java.time.Instant;
import java.util.List;

/**
 * Halt state of a project.
 *
 * @param projectId   project
 * @param halted      true while the project is halted
 * @param incidentId  incident that caused the (last) halt, nullable
 * @param reason      halt reason, nullable
 * @param haltedBy    actor string of whoever halted, nullable
 * @param stoppedRuns evolution run ids stopped by the halt (restarted on resume)
 * @param decisionId  user decision opened for the halt, nullable
 * @param haltedAt    halt time, nullable
 */
public record HaltState(String projectId, boolean halted, String incidentId, String reason, String haltedBy,
                        List<String> stoppedRuns, String decisionId, Instant haltedAt) {

    public HaltState {
        stoppedRuns = stoppedRuns == null ? List.of() : List.copyOf(stoppedRuns);
    }

    /** State of a project that was never halted. */
    public static HaltState running(String projectId) {
        return new HaltState(projectId, false, null, null, null, List.of(), null, null);
    }
}
