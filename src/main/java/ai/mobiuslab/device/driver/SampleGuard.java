package ai.mobiuslab.device.driver;

/** Decides whether a mock-lab sample may be served; implementations throw FORBIDDEN for held-out samples. */
@FunctionalInterface
public interface SampleGuard {

    /** Guard that serves every sample (worlds created without Spring). */
    SampleGuard ALLOW_ALL = (sampleId, sequence) -> {
    };

    /** Throws {@code MobiusException(FORBIDDEN)} when the sample (id or sequence) must not be disclosed. */
    void check(String sampleId, String sequence);
}
