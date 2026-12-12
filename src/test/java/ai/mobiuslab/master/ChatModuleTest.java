package ai.mobiuslab.master;

import static org.assertj.core.api.Assertions.assertThat;

import ai.mobiuslab.llm.DecisionAnswer;
import ai.mobiuslab.llm.DecisionResult;
import ai.mobiuslab.monitor.MasterTestSpans;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;

/** Chat module routing: direct answers vs. forwarding to the master inbox. */
class ChatModuleTest {

    private final InMemoryMasterStore store = new InMemoryMasterStore();
    private final MasterFakes.Llm llm = new MasterFakes.Llm();
    private final MasterTestSpans bus = new MasterTestSpans();
    private final MasterProperties props = MasterProperties.defaults();
    private final List<String> enqueued = new CopyOnWriteArrayList<>();
    private final MasterInbox inbox = new MasterInbox(store, llm, new MasterFakes.Prompts(), null, bus, props, new MasterFakes.Board()) {
        @Override
        public void enqueue(String projectId, String messageId) {
            enqueued.add(messageId);
        }
    };
    private final ChatModule chat = new ChatModule(llm, new MasterFakes.Prompts(), store, new MasterFakes.Board(),
            new MasterFakes.Usage(), bus, new MasterFakes.Memory(), inbox, props);

    ChatModuleTest() {
        store.insertProject(new Project("p1", "P", null, ProjectPhase.DEPLOYED, "goal", "p1", "p1", "master-p1", null, null,
                Instant.now(), Instant.now()), ai.mobiuslab.common.Actor.USER);
    }

    private void intent(String label) {
        llm.decision = r -> new DecisionResult("m", Map.of(
                "intent", new DecisionAnswer("choice", null, label, null, null, 0.9),
                "needs_master", new DecisionAnswer("noul", 0.1, null, null, null, 0.9)), null, 1, 0, "r");
    }

    @Test
    void progressIsAnsweredDirectly() {
        intent("progress");
        llm.chatReply = "3 tasks done";
        ProjectMessage user = store.addMessage("p1", MessageRole.USER, "how far are we?", null, false, null);
        ProjectMessage reply = chat.handle("p1", user);
        assertThat(reply.role()).isEqualTo(MessageRole.CHAT_MODULE);
        assertThat(reply.content()).isEqualTo("3 tasks done");
        assertThat(store.message(user.id()).forwarded()).isFalse();
        assertThat(enqueued).isEmpty();
    }

    @Test
    void architectureChangeIsForwardedToInbox() {
        intent("architecture_change");
        ProjectMessage user = store.addMessage("p1", MessageRole.USER, "add a critic agent", null, false, null);
        ProjectMessage reply = chat.handle("p1", user);
        assertThat(reply.role()).isEqualTo(MessageRole.CHAT_MODULE);
        assertThat(store.message(user.id()).forwarded()).isTrue();
        assertThat(store.message(user.id()).triage()).isEqualTo("architecture_change");
        assertThat(enqueued).containsExactly(user.id());
        assertThat(llm.chats).isEmpty();
    }

    @Test
    void decisionFailureForwardsAsComplexRequestAndNoulKeysAreBoolean() {
        List<ai.mobiuslab.llm.DecisionRequest> seen = new CopyOnWriteArrayList<>();
        llm.decision = r -> {
            seen.add(r);
            throw new IllegalStateException("decision down");
        };
        ProjectMessage user = store.addMessage("p1", MessageRole.USER, "what's up?", null, false, null);
        chat.handle("p1", user);
        assertThat(store.message(user.id()).triage()).isEqualTo("complex_request");
        assertThat(enqueued).containsExactly(user.id());
        ai.mobiuslab.llm.DecisionQuestion.Noul q = (ai.mobiuslab.llm.DecisionQuestion.Noul) seen.get(0).questions().get("needs_master");
        assertThat(q.criteria()).containsOnlyKeys("true", "false");
    }

    @Test
    void deployedDesignOmitsHeldOutTasks() {
        store.addDesign("p1", new DesignDoc("g", "a", "r", List.of(), null, List.of(
                new DesignDoc.Task("t1", "TRAIN", "c", Map.of("q", 1), Map.of("v", 1)),
                new DesignDoc.Task("t3", "HELD_OUT", "c", Map.of("q", 3), Map.of("v", "secret")))),
                ai.mobiuslab.common.Actor.USER);
        ProjectService svc = new ProjectService(store, null, chat, null, null, llm, new MasterFakes.Prompts(), null, bus, props);
        DesignVersion v = svc.design("p1");
        assertThat(v.body().tasks()).extracting(DesignDoc.Task::id).containsExactly("t1");
        assertThat(ai.mobiuslab.common.Json.write(v)).doesNotContain("secret");
    }
}
