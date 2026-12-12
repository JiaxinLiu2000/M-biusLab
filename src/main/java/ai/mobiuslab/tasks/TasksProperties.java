package ai.mobiuslab.tasks;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/** Settings under {@code mobius.tasks}; defaults applied when absent. */
@ConfigurationProperties(prefix = "mobius.tasks")
public record TasksProperties(Duration conversationTtl, Duration decisionPollInterval) {

    public TasksProperties {
        if (conversationTtl == null) {
            conversationTtl = Duration.ofMinutes(30);
        }
        if (decisionPollInterval == null) {
            decisionPollInterval = Duration.ofSeconds(1);
        }
    }

    /** All defaults. */
    public static TasksProperties defaults() {
        return new TasksProperties(null, null);
    }
}
