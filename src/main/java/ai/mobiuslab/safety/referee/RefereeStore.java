package ai.mobiuslab.safety.referee;

import ai.mobiuslab.common.Actor;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Referee persistence (package-private; nothing outside the referee may read its tables). */
interface RefereeStore {

    /** Inserts spec and tasks atomically; returns false when the goal is already locked. */
    boolean insertLocked(CriteriaSpec spec, List<TaskCase> tasks, Actor actor);

    /** Locked spec of a goal. */
    Optional<CriteriaSpec> spec(String goalId);

    /** Tasks of one split ordered by task id. */
    List<TaskCase> tasks(String goalId, Split split);

    /** Inputs of every live HELD_OUT task across all goals (referee-internal; used only for sample guarding). */
    List<Map<String, Object>> heldOutInputs();

    /** Stores an evaluation aggregate. */
    void saveEvaluation(EvaluationReport report);

    /** Stores an advisory. */
    void saveAdvisory(RefereeAdvisory advisory, String genomeId);

    /** Advisories of a goal, newest first. */
    List<RefereeAdvisory> advisories(String goalId, int limit);
}
