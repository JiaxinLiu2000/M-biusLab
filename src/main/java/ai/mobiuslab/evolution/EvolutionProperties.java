package ai.mobiuslab.evolution;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/** Evolution settings ({@code mobius.evolution.*}). */
@ConfigurationProperties(prefix = "mobius.evolution")
public record EvolutionProperties(Double noiseThreshold, Double criticThreshold, Integer stagnationStrikes,
                                  List<String> allowedModels, Integer lessonLimit, Integer maxHeldOutChecks) {

    /** Applies in-code defaults; empty allowedModels means any non-blank model id. */
    public EvolutionProperties {
        noiseThreshold = noiseThreshold == null ? 0.02 : noiseThreshold;
        criticThreshold = criticThreshold == null ? 0.6 : criticThreshold;
        stagnationStrikes = stagnationStrikes == null ? 3 : stagnationStrikes;
        allowedModels = allowedModels == null ? List.of() : List.copyOf(allowedModels);
        lessonLimit = lessonLimit == null ? 8 : lessonLimit;
        maxHeldOutChecks = maxHeldOutChecks == null ? 1 : Math.max(0, maxHeldOutChecks);
    }

    /** All defaults. */
    public static EvolutionProperties defaults() {
        return new EvolutionProperties(null, null, null, null, null, null);
    }
}
