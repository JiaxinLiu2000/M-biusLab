package ai.mobiuslab.tasks;

import java.time.Instant;
import java.util.Objects;

/** Opaque capability proving a live user conversation; only {@link TaskBoard} implementations mint it. */
public final class UserConversationToken {

    private final String token;
    private final String boardId;
    private final Instant expiresAt;

    UserConversationToken(String token, String boardId, Instant expiresAt) {
        this.token = Objects.requireNonNull(token, "token");
        this.boardId = Objects.requireNonNull(boardId, "boardId");
        this.expiresAt = expiresAt;
    }

    /** Opaque token value (sent back by the UI as X-Conversation-Token). */
    public String token() {
        return token;
    }

    /** Board this token was issued for. */
    public String boardId() {
        return boardId;
    }

    /** Expiry as known when this handle was created (null for handles rebuilt from a header). */
    public Instant expiresAt() {
        return expiresAt;
    }

    @Override
    public String toString() {
        return "UserConversationToken[board=" + boardId + ", expiresAt=" + expiresAt + "]";
    }
}
