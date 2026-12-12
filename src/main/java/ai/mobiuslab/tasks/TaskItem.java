package ai.mobiuslab.tasks;

import java.time.Instant;

/** One entry on a task board. */
public record TaskItem(String id, String boardId, String parentId, String title, String detail, TaskStatus status,
                       DisplayStyle displayStyle, String replacedBy, String origin, String ownerAgentId, int sortOrder,
                       boolean archived, Instant createdAt, Instant updatedAt) {
}
