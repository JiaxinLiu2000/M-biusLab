package ai.mobiuslab.people;

import java.time.Instant;
import java.util.Map;

/**
 * A human researcher using the shared platform; identifies who is talking to the agents.
 *
 * @param id          stable id sent by clients in the {@code X-Mobius-Researcher} header
 * @param displayName human-readable name
 * @param role        role or title (PI, postdoc, lab technician, ...)
 * @param description free-text background the AI may use
 * @param preferences arbitrary UI / communication preferences
 * @param lastSeenAt  last request time, nullable
 * @param createdAt   creation time, nullable for unsaved drafts
 */
public record Researcher(String id, String displayName, String role, String description, Map<String, Object> preferences,
                         Instant lastSeenAt, Instant createdAt) {

    /** Id of the default researcher used when a client sends no identity. */
    public static final String DEFAULT_ID = "user";
}
