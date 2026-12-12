package ai.mobiuslab.tasks;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.Ids;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.common.audit.RevisionLog;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.MonitorEvent;
import ai.mobiuslab.monitor.SourceKind;
import ai.mobiuslab.monitor.Span;
import com.fasterxml.jackson.core.type.TypeReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * MySQL-backed {@link DecisionService}. In-process waiters are woken via futures; waiters also re-check
 * the database every poll interval so answers written by another process are seen too.
 */
@Service
public class JdbcDecisionService implements DecisionService {

    private static final Logger log = LoggerFactory.getLogger(JdbcDecisionService.class);
    private static final String ENTITY = "user_decision";
    private static final String COLUMNS = "id, board_id, requested_by, question, options, context, status, answer, "
            + "answered_at, created_at, row_version";

    private final JdbcClient jdbc;
    private final RevisionLog revisions;
    private final MonitorBus monitor;
    private final TasksProperties props;
    private final ConcurrentHashMap<String, CompletableFuture<UserDecision>> waiters = new ConcurrentHashMap<>();

    public JdbcDecisionService(JdbcClient jdbc, RevisionLog revisions, MonitorBus monitor, TasksProperties props) {
        this.jdbc = jdbc;
        this.revisions = revisions;
        this.monitor = monitor;
        this.props = props;
    }

    private record Row(UserDecision decision, int version) {
    }

    private static final RowMapper<Row> MAPPER = (rs, i) -> {
        String options = rs.getString(5);
        String context = rs.getString(6);
        Timestamp answeredAt = rs.getTimestamp(9);
        return new Row(new UserDecision(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                options == null ? List.of() : Json.read(options, new TypeReference<List<String>>() { }),
                context == null ? Map.of() : Json.read(context, new TypeReference<Map<String, Object>>() { }),
                DecisionStatus.valueOf(rs.getString(7)), rs.getString(8),
                answeredAt == null ? null : answeredAt.toInstant(), rs.getTimestamp(10).toInstant()), rs.getInt(11));
    };

    @Override
    public UserDecision request(String boardId, Actor requester, String question, List<String> options,
                                Map<String, Object> context) {
        if (question == null || question.isBlank()) {
            throw MobiusException.invalid("question is required");
        }
        String agentId = requester.kind() == Actor.Kind.AGENT ? requester.id() : null;
        try (Span span = monitor.start(SourceKind.TASKS, "decisions/" + boardId, agentId, "user decision requested")) {
            String id = Ids.newId("dec");
            jdbc.sql("""
                            INSERT INTO user_decision (id, board_id, requested_by, question, options, context, status,
                                created_by, updated_by)
                            VALUES (:id, :board, :by, :question, :options, :context, 'OPEN', :by, :by)""")
                    .param("id", id).param("board", boardId == null ? "default" : boardId)
                    .param("by", requester.asString()).param("question", question)
                    .param("options", Json.write(options == null ? List.of() : options))
                    .param("context", Json.write(context == null ? Map.of() : context))
                    .update();
            UserDecision d = load(id).decision();
            revisions.record(ENTITY, id, "INSERT", requester, null, null, d);
            monitor.emit(MonitorEvent.of(SourceKind.TASKS, "decisions/" + d.boardId(), agentId,
                            EventType.USER_ESCALATION, question)
                    .withTrace(span.traceId(), Ids.newId("spn"), span.spanId())
                    .withTarget(id).withPayload(Json.write(Map.of("decisionId", id, "options", d.options()))));
            log.info("user decision {} requested by {}: {}", id, requester.asString(), question);
            span.ok("decision " + id);
            return d;
        }
    }

    @Override
    public UserDecision answer(String decisionId, String answer, Actor user) {
        if (answer == null || answer.isBlank()) {
            throw MobiusException.invalid("answer is required");
        }
        Span span = monitor.start(SourceKind.USER, "decisions", null, "answer decision " + decisionId);
        try {
            Row row = load(decisionId);
            UserDecision before = row.decision();
            if (before.status() != DecisionStatus.OPEN) {
                throw new MobiusException(ErrorCode.CONFLICT, "decision " + decisionId + " is " + before.status());
            }
            if (!before.options().isEmpty() && !before.options().contains(answer)) {
                throw MobiusException.invalid("answer must be one of " + before.options());
            }
            int n = jdbc.sql("""
                            UPDATE user_decision SET status = 'ANSWERED', answer = :answer, answered_at = :at,
                                updated_by = :by, row_version = row_version + 1
                            WHERE id = :id AND row_version = :version AND status = 'OPEN'""")
                    .param("answer", answer).param("at", Timestamp.from(Instant.now()))
                    .param("by", user.asString()).param("id", decisionId).param("version", row.version())
                    .update();
            if (n == 0) {
                throw new MobiusException(ErrorCode.CONFLICT, "decision " + decisionId + " was answered concurrently");
            }
            UserDecision after = load(decisionId).decision();
            revisions.record(ENTITY, decisionId, "ANSWER", user, null, before, after);
            span.event(EventType.DECISION, decisionId, "user answered: " + answer, null);
            CompletableFuture<UserDecision> f = waiters.remove(decisionId);
            if (f != null) {
                f.complete(after);
            }
            log.info("user decision {} answered", decisionId);
            span.ok("answered");
            return after;
        } catch (RuntimeException e) {
            span.fail(e);
            throw e;
        } finally {
            span.close();
        }
    }

    @Override
    public Optional<UserDecision> await(String decisionId, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        long pollNanos = Math.max(1, props.decisionPollInterval().toNanos());
        CompletableFuture<UserDecision> f = waiters.computeIfAbsent(decisionId, k -> new CompletableFuture<>());
        try {
            while (true) {
                UserDecision d = load(decisionId).decision();
                if (d.status() == DecisionStatus.ANSWERED) {
                    return Optional.of(d);
                }
                if (d.status() == DecisionStatus.EXPIRED) {
                    return Optional.empty();
                }
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) {
                    return Optional.empty();
                }
                try {
                    return Optional.of(f.get(Math.min(remaining, pollNanos), TimeUnit.NANOSECONDS));
                } catch (TimeoutException ignored) {
                    // re-check the database (answer may come from another process)
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (ExecutionException e) {
            throw new MobiusException(ErrorCode.INTERNAL, "decision wait failed for " + decisionId, e.getCause());
        }
    }

    @Override
    public List<UserDecision> open() {
        return jdbc.sql("SELECT " + COLUMNS + " FROM user_decision WHERE status = 'OPEN' AND deleted = 0 "
                        + "ORDER BY created_at, id LIMIT 500")
                .query(MAPPER).list().stream().map(Row::decision).toList();
    }

    private Row load(String id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM user_decision WHERE id = :id AND deleted = 0")
                .param("id", id).query(MAPPER).optional()
                .orElseThrow(() -> MobiusException.notFound("decision", id));
    }
}
