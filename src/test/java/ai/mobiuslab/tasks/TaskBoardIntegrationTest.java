package ai.mobiuslab.tasks;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.Ids;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.common.MobiusProperties;
import ai.mobiuslab.common.audit.RevisionLog;
import ai.mobiuslab.monitor.AsyncMonitorBus;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorEvent;
import ai.mobiuslab.monitor.MonitorRepository;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** TaskBoard and DecisionService against the local MySQL (docker compose). */
@Tag("integration")
class TaskBoardIntegrationTest {

    private static JdbcClient jdbc;
    private static JdbcTaskBoard board;
    private static JdbcDecisionService decisions;
    private static final List<MonitorEvent> events = new CopyOnWriteArrayList<>();

    @BeforeAll
    static void setUp() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:mysql://localhost:53306/mobiuslab?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC",
                "mobiuslab", "mobiuslab");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V12__tasks.sql")).execute(ds);
        jdbc = JdbcClient.create(ds);
        MobiusProperties props = new MobiusProperties("test", "./runtime", null, null, new MobiusProperties.Monitor(1000, 100, Duration.ofSeconds(1), 1000), null);
        AsyncMonitorBus bus = new AsyncMonitorBus(mock(MonitorRepository.class), props);
        bus.subscribe(events::add);
        RevisionLog revisions = new RevisionLog(jdbc);
        TasksProperties tasksProps = new TasksProperties(Duration.ofMinutes(5), Duration.ofMillis(100));
        board = new JdbcTaskBoard(jdbc, new DataSourceTransactionManager(ds), revisions, bus, tasksProps);
        decisions = new JdbcDecisionService(jdbc, revisions, bus, tasksProps);
        assertThat(new JdbcTemplate(ds).queryForObject("SELECT 1", Integer.class)).isEqualTo(1);
    }

    private static String newBoard() {
        return Ids.newId("brd");
    }

    @Test
    void fourOpsHaveDistinctStylesAndStrikeLinksReplacement() {
        String b = newBoard();
        Actor agent = Actor.agent("agt_test");
        TaskItem added = board.add(b, "collect data", null, agent);
        assertThat(added.displayStyle()).isEqualTo(DisplayStyle.NEW);
        assertThat(added.ownerAgentId()).isEqualTo("agt_test");

        TaskItem done = board.complete(board.add(b, "t2", null, agent).id(), agent, "ok");
        TaskItem failed = board.fail(board.add(b, "t3", null, agent).id(), agent, "boom");
        TaskItem toStrike = board.add(b, "t4", null, agent);
        TaskItem replacement = board.strikeAndReplace(toStrike.id(), "t4 v2", "better", agent, "wrong approach");

        TaskItem struck = board.board(b, false).stream().filter(t -> t.id().equals(toStrike.id())).findFirst()
                .orElseThrow();
        assertThat(struck.status()).isEqualTo(TaskStatus.STRUCK);
        assertThat(struck.replacedBy()).isEqualTo(replacement.id());
        assertThat(replacement.displayStyle()).isEqualTo(DisplayStyle.REPLACEMENT);
        assertThat(List.of(added.displayStyle(), done.displayStyle(), failed.displayStyle(), struck.displayStyle()))
                .doesNotHaveDuplicates()
                .containsExactly(DisplayStyle.NEW, DisplayStyle.DONE, DisplayStyle.FAILED, DisplayStyle.STRUCK);

        assertThatThrownBy(() -> board.complete(struck.id(), agent, null))
                .isInstanceOfSatisfying(MobiusException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(events).anyMatch(e -> e.type() == EventType.STATE_CHANGE && replacement.id().equals(e.targetId()));
    }

    @Test
    void restructureRequiresValidToken() {
        String b = newBoard();
        TaskItem old = board.add(b, "old plan", null, Actor.USER);
        List<TaskDraft> plan = List.of(new TaskDraft("A", null, null), new TaskDraft("B", null, "A"));

        assertThatThrownBy(() -> board.restructure(null, plan))
                .isInstanceOfSatisfying(MobiusException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.FORBIDDEN));
        assertThatThrownBy(() -> board.restructure(board.resolveToken(b, "cvt_forged"), plan))
                .isInstanceOfSatisfying(MobiusException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.FORBIDDEN));

        UserConversationToken expired = board.openConversation(b, "sess");
        jdbc.sql("UPDATE conversation_token SET expires_at = :t WHERE token = :token")
                .param("t", Timestamp.from(Instant.now().minusSeconds(60))).param("token", expired.token()).update();
        assertThatThrownBy(() -> board.restructure(expired, plan))
                .isInstanceOfSatisfying(MobiusException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.FORBIDDEN));

        UserConversationToken valid = board.openConversation(b, "sess");
        List<TaskItem> created = board.restructure(valid, plan);
        assertThat(created).extracting(TaskItem::title).containsExactly("A", "B");
        assertThat(created.get(1).parentId()).isEqualTo(created.get(0).id());
        assertThat(board.board(b, false)).extracting(TaskItem::id).doesNotContain(old.id());
        assertThat(board.board(b, true)).filteredOn(TaskItem::archived).extracting(TaskItem::id).contains(old.id());

        board.complete(created.get(0).id(), Actor.USER, null);
        assertThat(board.archiveCompleted(valid)).isEqualTo(1);
        board.closeConversation(valid);
        assertThatThrownBy(() -> board.archiveCompleted(valid))
                .isInstanceOfSatisfying(MobiusException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.FORBIDDEN));
    }

    @Test
    void eventsSinceReturnsOpsInOrder() {
        String b = newBoard();
        TaskItem t = board.add(b, "x", null, Actor.agent("a1"));
        board.start(t.id(), Actor.agent("a1"));
        board.complete(t.id(), Actor.agent("a1"), "fine");
        List<TaskEvent> all = board.eventsSince(b, 0, 100);
        assertThat(all).extracting(TaskEvent::op).containsExactly(TaskOp.ADD, TaskOp.START, TaskOp.COMPLETE);
        assertThat(board.eventsSince(b, all.get(0).id(), 100)).extracting(TaskEvent::op)
                .containsExactly(TaskOp.START, TaskOp.COMPLETE);
    }

    @Test
    void decisionAwaitWakesOnAnswerAndTimesOut() throws Exception {
        String b = newBoard();
        UserDecision d = decisions.request(b, Actor.agent("a1"), "Proceed?", List.of("yes", "no"), Map.of("k", 1));
        assertThat(events).anyMatch(e -> e.type() == EventType.USER_ESCALATION && d.id().equals(e.targetId()));
        assertThat(decisions.open()).extracting(UserDecision::id).contains(d.id());

        assertThat(decisions.await(d.id(), Duration.ofMillis(300))).isEmpty();

        Thread answerer = Thread.ofVirtual().start(() -> {
            try {
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            decisions.answer(d.id(), "yes", Actor.USER);
        });
        long start = System.nanoTime();
        Optional<UserDecision> answered = decisions.await(d.id(), Duration.ofSeconds(10));
        answerer.join();
        assertThat(answered).isPresent();
        assertThat(answered.get().answer()).isEqualTo("yes");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
        assertThatThrownBy(() -> decisions.answer(d.id(), "no", Actor.USER))
                .isInstanceOfSatisfying(MobiusException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.CONFLICT));
    }
}
