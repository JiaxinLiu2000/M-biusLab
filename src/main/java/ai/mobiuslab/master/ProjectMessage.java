package ai.mobiuslab.master;

import java.time.Instant;

/** One message of the project conversation; {@code seq} is a monotonic cursor, {@code researcherId} the human it belongs to. */
public record ProjectMessage(String id, long seq, String projectId, MessageRole role, String content, String triage,
                             boolean forwarded, String replyTo, Instant createdAt, String researcherId) {
}
