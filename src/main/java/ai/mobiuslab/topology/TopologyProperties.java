package ai.mobiuslab.topology;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Topology module settings (prefix mobius.topology).
 *
 * @param syncRunTimeout   max wait for a sync edge run when the edge has no timeout
 * @param stateTtl         how long fired barrier/k-of-n state is kept to suppress refires
 * @param schedulerThreads threads for timers (timeouts, batch windows, scheduled triggers)
 */
@ConfigurationProperties(prefix = "mobius.topology")
public record TopologyProperties(Duration syncRunTimeout, Duration stateTtl, int schedulerThreads) {

    public TopologyProperties {
        if (syncRunTimeout == null) {
            syncRunTimeout = Duration.ofMinutes(10);
        }
        if (stateTtl == null) {
            stateTtl = Duration.ofHours(2);
        }
        if (schedulerThreads <= 0) {
            schedulerThreads = 2;
        }
    }

    /** All defaults. */
    public static TopologyProperties defaults() {
        return new TopologyProperties(null, null, 0);
    }
}
