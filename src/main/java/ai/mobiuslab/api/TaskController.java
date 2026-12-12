package ai.mobiuslab.api;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.tasks.TaskBoard;
import ai.mobiuslab.tasks.TaskDraft;
import ai.mobiuslab.tasks.TaskEvent;
import ai.mobiuslab.tasks.TaskItem;
import ai.mobiuslab.tasks.UserConversationToken;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Task board endpoints; all user-initiated operations act as {@link Actor#USER}. */
@RestController
@RequestMapping("/api/tasks/{boardId}")
public class TaskController {

    /** Header carrying the conversation token for restructure / archive. */
    public static final String TOKEN_HEADER = "X-Conversation-Token";

    private final TaskBoard board;

    public TaskController(TaskBoard board) {
        this.board = board;
    }

    /** Body for add / strike-and-replace. */
    public record TaskBody(@NotBlank String title, String detail, String reason) {
    }

    /** Optional note / reason body. */
    public record NoteBody(String note) {
    }

    /** Body for opening a conversation. */
    public record ConversationBody(String userSessionId) {
    }

    /** Token response. */
    public record TokenResponse(String token, String boardId, Instant expiresAt) {
    }

    /** Lists the board. */
    @GetMapping
    public List<TaskItem> list(@PathVariable String boardId,
                               @RequestParam(defaultValue = "false") boolean includeArchived) {
        return board.board(boardId, includeArchived);
    }

    /** Events after a cursor. */
    @GetMapping("/events")
    public List<TaskEvent> events(@PathVariable String boardId, @RequestParam(defaultValue = "0") long after,
                                  @RequestParam(defaultValue = "200") int limit) {
        return board.eventsSince(boardId, after, limit);
    }

    /** Adds an item. */
    @PostMapping("/items")
    public TaskItem add(@PathVariable String boardId, @Valid @RequestBody TaskBody body) {
        return board.add(boardId, body.title(), body.detail(), Actor.USER);
    }

    /** Starts an item. */
    @PostMapping("/items/{taskId}/start")
    public TaskItem start(@PathVariable String boardId, @PathVariable String taskId) {
        return board.start(taskId, Actor.USER);
    }

    /** Completes an item. */
    @PostMapping("/items/{taskId}/complete")
    public TaskItem complete(@PathVariable String boardId, @PathVariable String taskId,
                             @RequestBody(required = false) NoteBody body) {
        return board.complete(taskId, Actor.USER, body == null ? null : body.note());
    }

    /** Fails an item. */
    @PostMapping("/items/{taskId}/fail")
    public TaskItem fail(@PathVariable String boardId, @PathVariable String taskId,
                         @RequestBody(required = false) NoteBody body) {
        return board.fail(taskId, Actor.USER, body == null ? null : body.note());
    }

    /** Strikes an item and returns its replacement. */
    @PostMapping("/items/{taskId}/strike-replace")
    public TaskItem strikeReplace(@PathVariable String boardId, @PathVariable String taskId,
                                  @Valid @RequestBody TaskBody body) {
        return board.strikeAndReplace(taskId, body.title(), body.detail(), Actor.USER, body.reason());
    }

    /** Opens a user conversation and returns its token. */
    @PostMapping("/conversation")
    public TokenResponse openConversation(@PathVariable String boardId,
                                          @RequestBody(required = false) ConversationBody body) {
        UserConversationToken t = board.openConversation(boardId, body == null ? null : body.userSessionId());
        return new TokenResponse(t.token(), t.boardId(), t.expiresAt());
    }

    /** Revokes a conversation token. */
    @DeleteMapping("/conversation")
    public Map<String, Boolean> closeConversation(@PathVariable String boardId,
                                                  @RequestHeader(TOKEN_HEADER) String token) {
        board.closeConversation(board.resolveToken(boardId, token));
        return Map.of("closed", true);
    }

    /** Rewrites the board (requires a conversation token). */
    @PostMapping("/restructure")
    public List<TaskItem> restructure(@PathVariable String boardId, @RequestHeader(TOKEN_HEADER) String token,
                                      @RequestBody List<TaskDraft> plan) {
        return board.restructure(board.resolveToken(boardId, token), plan);
    }

    /** Archives completed items (requires a conversation token). */
    @PostMapping("/archive-completed")
    public Map<String, Integer> archiveCompleted(@PathVariable String boardId,
                                                 @RequestHeader(TOKEN_HEADER) String token) {
        return Map.of("archived", board.archiveCompleted(board.resolveToken(boardId, token)));
    }
}
