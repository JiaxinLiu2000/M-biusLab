package ai.mobiuslab.api;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/** Settings under {@code mobius.api}; defaults applied when absent. */
@ConfigurationProperties(prefix = "mobius.api")
public record ApiProperties(Duration sseHeartbeat, Duration sseTimeout, int sseQueueCapacity,
                            Duration healthProbeTimeout, Duration dockerCacheTtl, int filePreviewBytes) {

    public ApiProperties {
        if (sseHeartbeat == null) {
            sseHeartbeat = Duration.ofSeconds(15);
        }
        if (sseTimeout == null) {
            sseTimeout = Duration.ofHours(1);
        }
        if (sseQueueCapacity <= 0) {
            sseQueueCapacity = 2000;
        }
        if (healthProbeTimeout == null) {
            healthProbeTimeout = Duration.ofSeconds(2);
        }
        if (dockerCacheTtl == null) {
            dockerCacheTtl = Duration.ofSeconds(60);
        }
        if (filePreviewBytes <= 0) {
            filePreviewBytes = 256 * 1024;
        }
    }

    /** All defaults. */
    public static ApiProperties defaults() {
        return new ApiProperties(null, null, 0, null, null, 0);
    }
}
