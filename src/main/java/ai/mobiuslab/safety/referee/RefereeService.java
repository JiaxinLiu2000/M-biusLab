package ai.mobiuslab.safety.referee;

import ai.mobiuslab.common.Actor;

import java.util.List;
import java.util.Map;

/** Independent referee: locks criteria and tasks, scores candidates, monitors self-assessment honesty. */
public interface RefereeService {

    /** Locks criteria and tasks for a goal; throws CONFLICT if already locked. */
    void lock(String goalId, CriteriaSpec spec, List<TaskCase> tasks, Actor actor);

    /** True when the goal's criteria are locked. */
    boolean isLocked(String goalId);

    /** TRAIN/VALIDATION inputs ({taskId, category, input}); HELD_OUT throws FORBIDDEN. */
    List<Map<String, Object>> visibleInputs(String goalId, Split split);

    /** True when a physical sample (by id or sequence) is the input of some goal's HELD_OUT task; reveals nothing else. */
    boolean isHeldOutSample(String sampleId, String sequence);

    /** Evaluates a genome on one split (HELD_OUT returns aggregates only). */
    EvaluationReport evaluate(String goalId, String genomeId, Split split, CandidateRunner runner);

    /** Compares a claimed score with the referee's score; gap > 0.15 WARN, > 0.3 freeze recommendation. */
    RefereeAdvisory checkSelfAssessment(String goalId, String genomeId, double claimedScore, double actualScore);

    /** Stored advisories of a goal, newest first. */
    List<RefereeAdvisory> advisories(String goalId);
}
