package ai.mobiuslab.tasks;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.Ids;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.common.audit.RevisionLog;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.SourceKind;
import ai.mobiuslab.monitor.Span;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** MySQL-backed {@link TaskBoard} with optimistic locking, event log, revision history and monitoring. */
@Service
public class JdbcTaskBoard implements TaskBoard {

    private static final Logger log = LoggerFactory.getLogger(JdbcTaskBoard.class);
    private static final String ENTITY = "task_item";
    private static final String COLUMNS = "id, board_id, parent_id, title, detail, status, display_style, replaced_by, "
            + "origin, owner_agent_id, sort_order, archived, created_at, updated_at, row_version";
    private static final Set<TaskStatus> OPEN = EnumSet.of(TaskStatus.PENDING, TaskStatus.RUNNING);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final RevisionLog revisions;
    private final MonitorBus monitor;
    private final TasksProperties props;

    public JdbcTaskBoard(JdbcClient jdbc, PlatformTransactionManager txManager, RevisionLog revisions,
                         MonitorBus monitor, TasksProperties props) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(txManager);
        this.revisions = revisions;
        this.monitor = monitor;
        this.props = props;
    }

    private record Row(TaskItem item, int version) {
    }

    private static final RowMapper<Row> MAPPER = (rs, i) -> new Row(new TaskItem(
            rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
            TaskStatus.valueOf(rs.getString(6)), DisplayStyle.valueOf(rs.getString(7)), rs.getString(8),
            rs.getString(9), rs.getString(10), rs.getInt(11), rs.getBoolean(12),
            rs.getTimestamp(13).toInstant(), rs.getTimestamp(14).toInstant()), rs.getInt(15));

    @Override
    public TaskItem add(String boardId, String title, String detail, Actor actor) {
        requireText(boardId, "boardId");
        requireText(title, "title");
        return traced(boardId, actor, "add task: " + title, span -> tx.execute(s -> {
            TaskItem item = insert(boardId, null, title, detail, DisplayStyle.NEW, actor, nextSortOrder(boardId));
            logEvent(item.id(), boardId, TaskOp.ADD, actor, title);
            span.event(EventType.STATE_CHANGE, item.id(), "task added: " + title, null);
            return item;
        }));
    }

    @Override
    public TaskItem start(String taskId, Actor actor) {
        return transition(taskId, actor, TaskOp.START, TaskStatus.RUNNING, DisplayStyle.IN_PROGRESS,
                EnumSet.of(TaskStatus.PENDING), null);
    }

    @Override
    public TaskItem complete(String taskId, Actor actor, String note) {
        return transition(taskId, actor, TaskOp.COMPLETE, TaskStatus.DONE, DisplayStyle.DONE, OPEN, note);
    }

    @Override
    public TaskItem fail(String taskId, Actor actor, String reason) {
        return transition(taskId, actor, TaskOp.FAIL, TaskStatus.FAILED, DisplayStyle.FAILED, OPEN, reason);
    }

    @Override
    public TaskItem strikeAndReplace(String taskId, String newTitle, String newDetail, Actor actor, String reason) {
        requireText(newTitle, "newTitle");
        Row current = load(taskId);
        String boardId = current.item().boardId();
        return traced(boardId, actor, "strike and replace " + taskId, span -> tx.execute(s -> {
            Row old = load(taskId);
            checkTransition(old.item(), EnumSet.of(TaskStatus.PENDING, TaskStatus.RUNNING, TaskStatus.FAILED),
                    TaskStatus.STRUCK);
            TaskItem replacement = insert(boardId, old.item().parentId(), newTitle, newDetail,
                    DisplayStyle.REPLACEMENT, actor, old.item().sortOrder());
            TaskItem struck = update(old, actor, TaskStatus.STRUCK, DisplayStyle.STRUCK, replacement.id(), false,
                    "STRIKE_REPLACE", reason);
            logEvent(taskId, boardId, TaskOp.STRIKE_REPLACE, actor,
                    "-> " + replacement.id() + (reason == null ? "" : ": " + reason));
            span.event(EventType.STATE_CHANGE, replacement.id(), "task " + struck.id() + " struck, replaced by "
                    + replacement.id(), null);
            return replacement;
        }));
    }

    @Override
    public UserConversationToken openConversation(String boardId, String userSessionId) {
        requireText(boardId, "boardId");
        byte[] random = new byte[24];
        RANDOM.nextBytes(random);
        String token = "cvt_" + HexFormat.of().formatHex(random);
        Instant now = Instant.now();
        Instant expires = now.plus(props.conversationTtl());
        jdbc.sql("""
                        INSERT INTO conversation_token (token, board_id, user_session_id, issued_at, expires_at, revoked)
                        VALUES (:token, :board, :session, :issued, :expires, 0)""")
                .param("token", token).param("board", boardId)
                .param("session", userSessionId == null ? "anonymous" : userSessionId)
                .param("issued", Timestamp.from(now)).param("expires", Timestamp.from(expires))
                .update();
        monitor.emit(ai.mobiuslab.monitor.MonitorEvent.of(SourceKind.TASKS, "tasks/" + boardId, null,
                EventType.STATE_CHANGE, "conversation token issued for session " + userSessionId));
        log.info("conversation opened on board {} (session {}) until {}", boardId, userSessionId, expires);
        return new UserConversationToken(token, boardId, expires);
    }

    @Override
    public UserConversationToken resolveToken(String boardId, String token) {
        if (token == null || token.isBlank()) {
            throw new MobiusException(ErrorCode.FORBIDDEN, "missing conversation token for board " + boardId);
        }
        return new UserConversationToken(token, boardId, null);
    }

    @Override
    public void closeConversation(UserConversationToken t) {
        if (t == null) {
            return;
        }
        jdbc.sql("UPDATE conversation_token SET revoked = 1 WHERE token = :token")
                .param("token", t.token()).update();
        monitor.emit(ai.mobiuslab.monitor.MonitorEvent.of(SourceKind.TASKS, "tasks/" + t.boardId(), null,
                EventType.STATE_CHANGE, "conversation token revoked"));
        log.info("conversation closed on board {}", t.boardId());
    }

    @Override
    public List<TaskItem> restructure(UserConversationToken t, List<TaskDraft> newPlan) {
        validate(t);
        if (newPlan == null) {
            throw MobiusException.invalid("newPlan is required");
        }
        String boardId = t.boardId();
        return traced(boardId, Actor.USER, "restructure board " + boardId, span -> tx.execute(s -> {
            List<Row> active = loadBoard(boardId, false);
            for (Row row : active) {
                update(row, Actor.USER, row.item().status(), row.item().displayStyle(), row.item().replacedBy(),
                        true, "ARCHIVE", "restructure");
            }
            List<TaskItem> created = new ArrayList<>(newPlan.size());
            Map<String, String> byTitle = new HashMap<>();
            int order = 0;
            for (TaskDraft draft : newPlan) {
                requireText(draft.title(), "draft.title");
                String parent = resolveParent(draft.parentRef(), created, byTitle);
                TaskItem item = insert(boardId, parent, draft.title(), draft.detail(), DisplayStyle.PLANNED,
                        Actor.USER, order++);
                created.add(item);
                byTitle.putIfAbsent(item.title(), item.id());
            }
            logEvent(null, boardId, TaskOp.RESTRUCTURE, Actor.USER,
                    "archived " + active.size() + ", planned " + created.size());
            span.event(EventType.STATE_CHANGE, boardId, "board restructured: " + created.size() + " items", null);
            return created;
        }));
    }

    @Override
    public int archiveCompleted(UserConversationToken t) {
        validate(t);
        String boardId = t.boardId();
        return traced(boardId, Actor.USER, "archive completed on " + boardId, span -> tx.execute(s -> {
            int n = 0;
            for (Row row : loadBoard(boardId, false)) {
                TaskStatus st = row.item().status();
                if (st == TaskStatus.DONE || st == TaskStatus.STRUCK) {
                    update(row, Actor.USER, st, row.item().displayStyle(), row.item().replacedBy(), true,
                            "ARCHIVE", "archive completed");
                    n++;
                }
            }
            logEvent(null, boardId, TaskOp.ARCHIVE, Actor.USER, "archived " + n);
            span.event(EventType.STATE_CHANGE, boardId, "archived " + n + " completed items", null);
            return n;
        }));
    }

    @Override
    public List<TaskItem> board(String boardId, boolean includeArchived) {
        return loadBoard(boardId, includeArchived).stream().map(Row::item).toList();
    }

    @Override
    public List<TaskEvent> eventsSince(String boardId, long afterEventId, int limit) {
        int capped = Math.max(1, Math.min(limit, 1000));
        return jdbc.sql("""
                        SELECT id, task_id, board_id, op, actor, note, ts FROM task_event
                        WHERE board_id = :board AND id > :after ORDER BY id LIMIT :limit""")
                .param("board", boardId).param("after", afterEventId).param("limit", capped)
                .query((rs, i) -> new TaskEvent(rs.getLong(1), rs.getString(2), rs.getString(3),
                        TaskOp.valueOf(rs.getString(4)), rs.getString(5), rs.getString(6),
                        rs.getTimestamp(7).toInstant()))
                .list();
    }

    private TaskItem transition(String taskId, Actor actor, TaskOp op, TaskStatus to, DisplayStyle style,
                                Set<TaskStatus> allowedFrom, String note) {
        String boardId = load(taskId).item().boardId();
        return traced(boardId, actor, op + " " + taskId, span -> tx.execute(s -> {
            Row row = load(taskId);
            checkTransition(row.item(), allowedFrom, to);
            TaskItem updated = update(row, actor, to, style, row.item().replacedBy(), false, op.name(), note);
            logEvent(taskId, boardId, op, actor, note);
            span.event(EventType.STATE_CHANGE, taskId, "task " + op + ": " + updated.title(), null);
            return updated;
        }));
    }

    private static void checkTransition(TaskItem item, Set<TaskStatus> allowedFrom, TaskStatus to) {
        if (item.archived()) {
            throw new MobiusException(ErrorCode.CONFLICT, "task " + item.id() + " is archived");
        }
        if (!allowedFrom.contains(item.status())) {
            throw new MobiusException(ErrorCode.CONFLICT,
                    "task " + item.id() + " cannot go from " + item.status() + " to " + to);
        }
    }

    private void validate(UserConversationToken t) {
        if (t == null) {
            throw new MobiusException(ErrorCode.FORBIDDEN, "a user conversation token is required");
        }
        record TokenRow(String boardId, Instant expiresAt, boolean revoked) {
        }
        TokenRow row = jdbc.sql("SELECT board_id, expires_at, revoked FROM conversation_token WHERE token = :token")
                .param("token", t.token())
                .query((rs, i) -> new TokenRow(rs.getString(1), rs.getTimestamp(2).toInstant(), rs.getBoolean(3)))
                .optional().orElse(null);
        if (row == null || row.revoked() || !row.boardId().equals(t.boardId())
                || !row.expiresAt().isAfter(Instant.now())) {
            log.warn("rejected conversation token for board {} (unknown, revoked, mismatched or expired)", t.boardId());
            throw new MobiusException(ErrorCode.FORBIDDEN, "invalid or expired conversation token for board "
                    + t.boardId());
        }
    }

    private Row load(String taskId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM task_item WHERE id = :id AND deleted = 0")
                .param("id", taskId).query(MAPPER).optional()
                .orElseThrow(() -> MobiusException.notFound("task", taskId));
    }

    private List<Row> loadBoard(String boardId, boolean includeArchived) {
        String filter = includeArchived ? "" : " AND archived = 0";
        return jdbc.sql("SELECT " + COLUMNS + " FROM task_item WHERE board_id = :board AND deleted = 0" + filter
                        + " ORDER BY archived, sort_order, created_at, id")
                .param("board", boardId).query(MAPPER).list();
    }

    private int nextSortOrder(String boardId) {
        Integer max = jdbc.sql("SELECT MAX(sort_order) FROM task_item WHERE board_id = :board AND archived = 0")
                .param("board", boardId).query(Integer.class).optional().orElse(null);
        return max == null ? 0 : max + 1;
    }

    private TaskItem insert(String boardId, String parentId, String title, String detail, DisplayStyle style,
                            Actor actor, int sortOrder) {
        String id = Ids.newId("tsk");
        String origin = actor.kind() == Actor.Kind.USER ? "USER_CONVERSATION" : "AGENT";
        String owner = actor.kind() == Actor.Kind.AGENT ? actor.id() : null;
        jdbc.sql("""
                        INSERT INTO task_item (id, board_id, parent_id, title, detail, status, display_style, replaced_by,
                            origin, owner_agent_id, sort_order, archived, created_by, updated_by)
                        VALUES (:id, :board, :parent, :title, :detail, 'PENDING', :style, NULL, :origin, :owner, :sort, 0,
                            :actor, :actor)""")
                .param("id", id).param("board", boardId).param("parent", parentId).param("title", title)
                .param("detail", detail).param("style", style.name()).param("origin", origin).param("owner", owner)
                .param("sort", sortOrder).param("actor", actor.asString())
                .update();
        TaskItem item = load(id).item();
        revisions.record(ENTITY, id, "INSERT", actor, null, null, item);
        return item;
    }

    private TaskItem update(Row row, Actor actor, TaskStatus status, DisplayStyle style, String replacedBy,
                            boolean archived, String operation, String reason) {
        int n = jdbc.sql("""
                        UPDATE task_item SET status = :status, display_style = :style, replaced_by = :replaced,
                            archived = :archived, updated_by = :actor, row_version = row_version + 1
                        WHERE id = :id AND row_version = :version AND deleted = 0""")
                .param("status", status.name()).param("style", style.name()).param("replaced", replacedBy)
                .param("archived", archived).param("actor", actor.asString())
                .param("id", row.item().id()).param("version", row.version())
                .update();
        if (n == 0) {
            throw new MobiusException(ErrorCode.CONFLICT, "task " + row.item().id()
                    + " was modified concurrently (row_version " + row.version() + ")", true, null);
        }
        TaskItem after = load(row.item().id()).item();
        revisions.record(ENTITY, after.id(), operation, actor, reason, row.item(), after);
        return after;
    }

    private void logEvent(String taskId, String boardId, TaskOp op, Actor actor, String note) {
        jdbc.sql("""
                        INSERT INTO task_event (task_id, board_id, op, actor, note, ts)
                        VALUES (:task, :board, :op, :actor, :note, :ts)""")
                .param("task", taskId).param("board", boardId).param("op", op.name())
                .param("actor", actor.asString())
                .param("note", note == null ? null : (note.length() > 2000 ? note.substring(0, 2000) : note))
                .param("ts", Timestamp.from(Instant.now()))
                .update();
    }

    private static String resolveParent(String ref, List<TaskItem> created, Map<String, String> byTitle) {
        if (ref == null || ref.isBlank()) {
            return null;
        }
        if (ref.startsWith("#")) {
            try {
                int idx = Integer.parseInt(ref.substring(1));
                if (idx >= 0 && idx < created.size()) {
                    return created.get(idx).id();
                }
            } catch (NumberFormatException ignored) {
                // fall through to title / id lookup
            }
        }
        return byTitle.getOrDefault(ref, ref);
    }

    private <T> T traced(String boardId, Actor actor, String summary, java.util.function.Function<Span, T> body) {
        String agentId = actor.kind() == Actor.Kind.AGENT ? actor.id() : null;
        try (Span span = monitor.start(SourceKind.TASKS, "tasks/" + boardId, agentId, summary)) {
            try {
                T result = body.apply(span);
                span.ok(summary);
                return result;
            } catch (RuntimeException e) {
                span.fail(e);
                throw e;
            }
        }
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw MobiusException.invalid(name + " is required");
        }
    }
}
