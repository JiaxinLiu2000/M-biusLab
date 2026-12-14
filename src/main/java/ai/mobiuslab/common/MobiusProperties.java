package ai.mobiuslab.common;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;
import java.time.Duration;

/** Typed view of the {@code mobius.*} configuration tree in application.yml. */
@ConfigurationProperties(prefix = "mobius")
public record MobiusProperties(
        String version,
        String home,
        Claude claude,
        Qdrant qdrant,
        Monitor monitor,
        Budget budget) {

    /**
     * Local Claude Code CLI configuration: the only model transport on the platform.
     *
     * @param cliPath         executable name on PATH or an absolute path
     * @param timeout         wall-clock limit for one chat call
     * @param decisionTimeout wall-clock limit for one typed decision call
     * @param maxRetries      attempts per call before the gateway gives up
     * @param outputLanguage  language every model reply must be written in, enforced on each call
     */
    public record Claude(String cliPath, Duration timeout, Duration decisionTimeout, int maxRetries,
                         String outputLanguage) {

        public Claude {
            cliPath = cliPath == null || cliPath.isBlank() ? "claude" : cliPath;
            timeout = timeout == null ? Duration.ofMinutes(5) : timeout;
            decisionTimeout = decisionTimeout == null ? Duration.ofSeconds(90) : decisionTimeout;
            maxRetries = maxRetries < 1 ? 4 : maxRetries;
            outputLanguage = outputLanguage == null || outputLanguage.isBlank() ? "English" : outputLanguage;
        }

        /** All defaults. */
        public static Claude defaults() {
            return new Claude(null, null, null, 4, null);
        }
    }

    /** Qdrant REST endpoint. */
    public record Qdrant(String url, Duration timeout) {
    }

    /** Monitor bus tuning. */
    public record Monitor(int queueCapacity, int batchSize, Duration flushInterval, int recentBuffer) {
    }

    /** Inference budget used for cost warnings. */
    public record Budget(double creditUsd, double warnRatio) {
    }

    /** Absolute platform home directory (workspaces, vault, artifacts). */
    public Path homePath() {
        return Path.of(home).toAbsolutePath().normalize();
    }
}
