package ai.mobiuslab.topology;

import java.time.Duration;

/** When an edge fires: EACH upstream completion, ALL (barrier per trace), K_OF_N distinct upstreams, or BATCH by size/window. */
public record ActivationPolicy(Kind kind, int k, int batchSize, Duration window) {

    /** Activation kind. */
    public enum Kind { EACH, ALL, K_OF_N, BATCH }

    public ActivationPolicy {
        if (kind == null) {
            kind = Kind.EACH;
        }
    }

    /** Fires on every upstream completion. */
    public static ActivationPolicy each() {
        return new ActivationPolicy(Kind.EACH, 0, 0, null);
    }

    /** Barrier over all upstreams. */
    public static ActivationPolicy all() {
        return new ActivationPolicy(Kind.ALL, 0, 0, null);
    }

    /** Fires once k distinct upstreams completed. */
    public static ActivationPolicy kOfN(int k) {
        return new ActivationPolicy(Kind.K_OF_N, k, 0, null);
    }

    /** Buffers items until size or window. */
    public static ActivationPolicy batch(int size, Duration window) {
        return new ActivationPolicy(Kind.BATCH, 0, size, window);
    }
}
