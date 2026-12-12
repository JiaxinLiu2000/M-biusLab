package ai.mobiuslab.tasks;

import ai.mobiuslab.common.Actor;

import java.util.List;

/**
 * Persistent task board. Agents may only add, start, complete, fail and strike-and-replace items;
 * rewriting the plan requires a {@link UserConversationToken} issued inside a user conversation.
 */
public interface TaskBoard {

    /** Adds a PENDING item (style NEW). */
    TaskItem add(String boardId, String title, String detail, Actor actor);

    /** Marks an item RUNNING (style IN_PROGRESS). */
    TaskItem start(String taskId, Actor actor);

    /** Marks an item DONE (style DONE). */
    TaskItem complete(String taskId, Actor actor, String note);

    /** Marks an item FAILED (style FAILED). */
    TaskItem fail(String taskId, Actor actor, String reason);

    /** Strikes an item (STRUCK, replaced_by set) and returns the new REPLACEMENT item. */
    TaskItem strikeAndReplace(String taskId, String newTitle, String newDetail, Actor actor, String reason);

    /** Issues a conversation token for the board. */
    UserConversationToken openConversation(String boardId, String userSessionId);

    /** Rebuilds a token handle from its opaque value (validity is checked when it is used). */
    UserConversationToken resolveToken(String boardId, String token);

    /** Revokes a conversation token. */
    void closeConversation(UserConversationToken t);

    /** Archives every active item and inserts the new plan; requires a valid token (else FORBIDDEN). */
    List<TaskItem> restructure(UserConversationToken t, List<TaskDraft> newPlan);

    /** Archives DONE and STRUCK items; requires a valid token. Returns the number archived. */
    int archiveCompleted(UserConversationToken t);

    /** Items of a board in display order. */
    List<TaskItem> board(String boardId, boolean includeArchived);

    /** Events after {@code afterEventId} in order (what happened while the user was away). */
    List<TaskEvent> eventsSince(String boardId, long afterEventId, int limit);
}
