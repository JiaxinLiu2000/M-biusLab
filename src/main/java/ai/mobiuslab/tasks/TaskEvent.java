package ai.mobiuslab.tasks;

import java.time.Instant;

/** One logged board operation; ids increase monotonically so they serve as a keyset cursor. */
public record TaskEvent(long id, String taskId, String boardId, TaskOp op, String actor, String note, Instant ts) {
}
