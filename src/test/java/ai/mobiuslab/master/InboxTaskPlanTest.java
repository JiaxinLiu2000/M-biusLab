package ai.mobiuslab.master;

import static org.assertj.core.api.Assertions.assertThat;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.monitor.MasterTestSpans;
import ai.mobiuslab.tasks.TaskDraft;
import ai.mobiuslab.tasks.TaskItem;
import ai.mobiuslab.tasks.UserConversationToken;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;

/** The planner may restructure the task board only inside a user turn, with a token opened and closed for it. */
class InboxTaskPlanTest {

    private final InMemoryMasterStore store = new InMemoryMasterStore();
    private final MasterFakes.Llm llm = new MasterFakes.Llm();
    private final List<String> calls = new CopyOnWriteArrayList<>();
    private final MasterFakes.Board board = new MasterFakes.Board() {
        @Override
        public UserConversationToken openConversation(String boardId, String userSessionId) {
            calls.add("open:" + boardId);
            return null;
        }

        @Override
        public void closeConversation(UserConversationToken t) {
            calls.add("close");
        }

        @Override
        public List<TaskItem> restructure(UserConversationToken t, List<TaskDraft> plan) {
            calls.add("restructure:" + plan.size());
            return super.restructure(t, plan);
        }

        @Override
        public int archiveCompleted(UserConversationToken t) {
            calls.add("archive");
            return 0;
        }
    };
    private final MasterInbox inbox = new MasterInbox(store, llm, new MasterFakes.Prompts(), null, new MasterTestSpans(),
            MasterProperties.defaults(), board);

    InboxTaskPlanTest() {
        store.insertProject(new Project("p1", "P", null, ProjectPhase.DEPLOYED, "goal", "p1", "p1", "master-p1", null, null,
                Instant.now(), Instant.now()), Actor.USER);
    }

    @Test
    void taskPlanRestructuresInsideTurnToken() {
        llm.structured = r -> new MasterInbox.InboxReply("sure", null,
                List.of(new MasterInbox.PlanItem("Collect data", "d"), new MasterInbox.PlanItem("Train", null)));
        ProjectMessage user = store.addMessage("p1", MessageRole.USER, "switch to plan B", null, true, null);
        inbox.process("p1", user.id());
        assertThat(calls).containsExactly("open:p1", "restructure:2", "archive", "close");
        assertThat(store.recentMessages("p1", 5).getLast().content()).contains("restructured (2 task(s))");
    }

    @Test
    void noTaskPlanLeavesBoardAlone() {
        llm.structured = r -> new MasterInbox.InboxReply("ok", null, null);
        ProjectMessage user = store.addMessage("p1", MessageRole.USER, "status?", null, true, null);
        inbox.process("p1", user.id());
        assertThat(calls).isEmpty();
    }
}
