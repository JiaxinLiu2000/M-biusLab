package ai.mobiuslab.master;

import java.time.Instant;

/** A persisted version of a project's design document. */
public record DesignVersion(String id, String projectId, int version, DesignDoc body, DesignStatus status,
                            String createdBy, Instant createdAt) {
}
