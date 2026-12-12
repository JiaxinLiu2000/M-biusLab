package ai.mobiuslab.master;

import java.time.Instant;

/** A user-uploaded file stored in the shared workspace. */
public record ProjectUpload(String id, String projectId, String fileName, String workspacePath, long sizeBytes,
                            String sha256, Instant createdAt) {
}
