package ai.mobiuslab.master;

import static org.assertj.core.api.Assertions.assertThat;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.llm.DecisionAnswer;
import ai.mobiuslab.llm.DecisionResult;
import ai.mobiuslab.monitor.MasterTestSpans;
import ai.mobiuslab.people.InMemoryMemory;
import ai.mobiuslab.people.InMemoryResearcherStore;
import ai.mobiuslab.people.ResearcherService;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** Researcher identity in the project chat: per-researcher history, speaker prompt variable, non-blocking chat. */
class ResearcherChatTest {

    private final InMemoryMasterStore store = new InMemoryMasterStore();
    private final MasterFakes.Llm llm = new MasterFakes.Llm();
    private final MasterTestSpans bus = new MasterTestSpans();
    private final MasterProperties props = MasterProperties.defaults();
    private final ResearcherService researchers = new ResearcherService(new InMemoryResearcherStore(), new InMemoryMemory(), bus);
    private final MasterInbox inbox = new MasterInbox(store, llm, new MasterFakes.Prompts(), null, bus, props, new MasterFakes.Board());
    private final ChatModule chat = new ChatModule(llm, new MasterFakes.Prompts(), store, new MasterFakes.Board(),
            new MasterFakes.Usage(), bus, new MasterFakes.Memory(), inbox, props);
    private final ProjectService projects = new ProjectService(store, null, chat, null, null, llm, new MasterFakes.Prompts(),
            null, bus, props);

    ResearcherChatTest() {
        store.insertProject(new Project("p1", "P", null, ProjectPhase.DEPLOYED, "goal", "p1", "p1", "master-p1", null, null,
                Instant.now(), Instant.now()), Actor.USER);
        chat.setResearchers(researchers);
        inbox.setResearchers(researchers);
        projects.setResearchers(researchers);
        researchers.save("alice", "Alice Chen", "PI", "Leads the promoter project", Map.of(), Actor.USER);
        researchers.save("bob", "Bob Ito", "Lab technician", null, Map.of(), Actor.USER);
    }

    private void intent(String label) {
        llm.decision = r -> new DecisionResult("m", Map.of(
                "intent", new DecisionAnswer("choice", null, label, null, null, 0.9),
                "needs_master", new DecisionAnswer("noul", 0.1, null, null, null, 0.9)), null, 1, 0, "r");
    }

    @Test
    void historyIsFilteredPerResearcherAndRepliesInheritTheAsker() {
        intent("progress");
        projects.postUserMessage("p1", "how far are we?", "alice");
        projects.postUserMessage("p1", "is the sequencer free?", "bob");

        List<ProjectMessage> alice = projects.messages("p1", 0, "alice");
        assertThat(alice).extracting(ProjectMessage::role).containsExactly(MessageRole.USER, MessageRole.CHAT_MODULE);
        assertThat(alice.getFirst().content()).isEqualTo("how far are we?");
        assertThat(alice).allMatch(m -> "alice".equals(m.researcherId()));
        assertThat(projects.messages("p1", 0, "bob")).hasSize(2).allMatch(m -> "bob".equals(m.researcherId()));
        assertThat(projects.messages("p1", 0, null)).hasSize(4);
    }

    @Test
    void chatPromptReceivesTheSpeaker() {
        intent("progress");
        projects.postUserMessage("p1", "how far are we?", "alice");
        String rendered = MasterFakes.text(llm.chats.getLast());
        assertThat(rendered).contains("speaker=").contains("Alice Chen").contains("PI").contains("Leads the promoter project");
    }

    @Test
    void chatReplyCompletesWhileTheMasterInboxIsBusy() throws Exception {
        CountDownLatch inboxStarted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        llm.structured = r -> {
            inboxStarted.countDown();
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new MasterInbox.InboxReply("done", null, null);
        };
        try {
            intent("architecture_change");
            projects.postUserMessage("p1", "add a critic agent", "alice");
            assertThat(inboxStarted.await(5, TimeUnit.SECONDS)).isTrue();

            intent("progress");
            llm.chatReply = "3 tasks done";
            List<ProjectMessage> out = CompletableFuture
                    .supplyAsync(() -> projects.postUserMessage("p1", "how far are we?", "bob"))
                    .get(Duration.ofSeconds(5).toMillis(), TimeUnit.MILLISECONDS);
            assertThat(out.getLast().content()).isEqualTo("3 tasks done");
            assertThat(release.getCount()).isEqualTo(1);
        } finally {
            release.countDown();
            inbox.shutdown();
        }
    }
}
