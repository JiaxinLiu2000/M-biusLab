package ai.mobiuslab.safety.referee;

import java.util.Map;

/** Runs the candidate genome on one task input and returns its output. Key "_costUsd" (number) is summed as cost. */
@FunctionalInterface
public interface CandidateRunner {

    /** Produces the output for one task. */
    Map<String, Object> run(String taskId, Map<String, Object> input);
}
