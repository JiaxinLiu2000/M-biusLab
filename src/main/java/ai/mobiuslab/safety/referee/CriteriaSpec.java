package ai.mobiuslab.safety.referee;

import java.util.List;
import java.util.Objects;

/** The locked success criteria of a goal; {@code noiseThreshold} is the score delta considered noise. */
public record CriteriaSpec(String goalId, String description, List<Criterion> criteria, double noiseThreshold) {

    public CriteriaSpec {
        Objects.requireNonNull(goalId, "goalId");
        criteria = criteria == null ? List.of() : List.copyOf(criteria);
    }
}
