package ai.mobiuslab.safety.referee;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

/**
 * Referee tuning ({@code mobius.referee.*}).
 *
 * @param parallelism  concurrent tasks per evaluation
 * @param panelModels  judge models for PANEL criteria (cycled over 3 calls); empty = gateway default
 * @param judgeTimeout timeout of one judge call
 */
@ConfigurationProperties(prefix = "mobius.referee")
public record RefereeProperties(Integer parallelism, List<String> panelModels, Duration judgeTimeout) {

    public RefereeProperties {
        parallelism = parallelism == null || parallelism < 1 ? 4 : parallelism;
        panelModels = panelModels == null ? List.of() : List.copyOf(panelModels);
        judgeTimeout = judgeTimeout == null ? Duration.ofSeconds(60) : judgeTimeout;
    }

    /** All defaults. */
    public static RefereeProperties defaults() {
        return new RefereeProperties(null, null, null);
    }
}
