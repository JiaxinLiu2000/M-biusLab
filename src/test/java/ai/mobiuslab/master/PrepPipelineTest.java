package ai.mobiuslab.master;

import static org.assertj.core.api.Assertions.assertThat;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.knowledge.Skill;
import ai.mobiuslab.knowledge.SkillDraft;
import ai.mobiuslab.knowledge.SkillLibrary;
import ai.mobiuslab.llm.ChatRequest;
import ai.mobiuslab.llm.DecisionAnswer;
import ai.mobiuslab.llm.DecisionResult;
import ai.mobiuslab.llm.UsageReport;
import ai.mobiuslab.monitor.MasterTestSpans;
import ai.mobiuslab.uiext.UiExtensionService;
import ai.mobiuslab.uiext.UiProposal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

/** Preparation pipeline (critique, alternatives, TRAIN-only pilots, predictions) and chat-driven UI extensions. */
class PrepPipelineTest {

    private final InMemoryMasterStore store = new InMemoryMasterStore();
    private final MasterFakes.Llm llm = new MasterFakes.Llm();
    private final MasterTestSpans bus = new MasterTestSpans();
    private final MasterFakes.Board board = new MasterFakes.Board();
    private final List<String> texts = new CopyOnWriteArrayList<>();
    private final AtomicInteger pilotCalls = new AtomicInteger();
    private final List<String> skillQueries = new CopyOnWriteArrayList<>();

    PrepPipelineTest() {
        store.insertProject(new Project("p1", "P", null, ProjectPhase.DESIGN_REVIEW, "goal", "p1", "p1", "master-p1", null, null,
                Instant.now(), Instant.now()), Actor.USER);
        llm.structured = this::answer;
    }

    private static <T> ObjectProvider<T> provider(Class<T> type, T bean) {
        DefaultListableBeanFactory bf = new DefaultListableBeanFactory();
        if (bean != null) {
            bf.registerSingleton("bean", bean);
        }
        return bf.getBeanProvider(type);
    }

    private Object answer(ChatRequest r) {
        String text = MasterFakes.text(r);
        texts.add(text);
        if (text.startsWith("master.prep.critique")) {
            return new DesignDoc.Critique(List.of("too few tasks"), List.of("leakage"), List.of("no baseline"),
                    text.contains("red team") ? "high" : "low");
        }
        if (text.startsWith("master.prep.alternatives")) {
            return new PrepPipeline.AlternativesOut(List.of(
                    new DesignDoc.Alternative("rules", "always answer yes", "single agent", "cheap", "naive", 0.3, 0.5),
                    new DesignDoc.Alternative("ensemble", "vote of three", "+2 agents", "robust", "costly", 0.6, 0.8)));
        }
        if (text.startsWith("master.prep.pilot")) {
            pilotCalls.incrementAndGet();
            return text.contains("always answer yes") ? Map.of("label", "yes") : Map.of("label", "no");
        }
        if (text.startsWith("master.prep.predictions")) {
            return new PrepPipeline.PredictionsOut(List.of(new DesignDoc.Prediction(PrepPipeline.MAIN, 0.7, 0.6, "pilot ok")),
                    "ensemble");
        }
        return null;
    }

    private DesignVersion design(int trainCount) {
        List<DesignDoc.Task> tasks = new ArrayList<>();
        for (int i = 0; i < trainCount; i++) {
            tasks.add(new DesignDoc.Task("train" + i, "TRAIN", "c", Map.of("q", "trainq" + i), Map.of("label", i % 2 == 0 ? "yes" : "no")));
        }
        tasks.add(new DesignDoc.Task("valX", "VALIDATION", "c", Map.of("q", "SECRET_VALIDATION"), Map.of("label", "yes")));
        tasks.add(new DesignDoc.Task("holdX", "HELD_OUT", "c", Map.of("q", "SECRET_HELDOUT"), Map.of("label", "no")));
        return store.addDesign("p1", new DesignDoc("goal", "always answer no", "r",
                List.of(new DesignDoc.TeamRole("primary", "d", "ON_DEMAND", Map.of())),
                new DesignDoc.Criteria("c", 0.02, List.of(new DesignDoc.CriterionDef("x", "c", "EXACT", Map.of(), 1))), tasks),
                Actor.USER);
    }

    private PrepPipeline pipeline(MasterProperties props) {
        SkillLibrary skills = new SkillLibrary() {
            @Override
            public List<Skill> find(String agentId, String query, int limit) {
                skillQueries.add(agentId + "|" + limit);
                return List.of(new Skill("skill.experiment-design", 1, "Experiment design", "plan controls", "prep", "b",
                        "seed", null, "note-42", 0, 0, Instant.now()));
            }

            @Override
            public Skill get(String skillId) {
                return null;
            }

            @Override
            public Skill propose(Actor actor, String agentId, SkillDraft draft, String reason) {
                return null;
            }

            @Override
            public void recordUse(String skillId, String agentId, boolean success) {
            }

            @Override
            public List<Skill> all() {
                return List.of();
            }
        };
        return new PrepPipeline(store, llm, new MasterFakes.Prompts(), board, bus, props,
                provider(SkillLibrary.class, skills), provider(UsageReport.class, new MasterFakes.Usage()));
    }

    @Test
    void prepRunProducesAllStagesFromTrainOnlyAndIsIdempotent() {
        design(8);
        PrepPipeline prep = pipeline(MasterProperties.defaults());
        PrepPipeline.PrepResult res = prep.run("p1");

        assertThat(res.critique().severity()).isEqualTo("high");
        assertThat(res.critique().missingControls()).containsExactly("no baseline");
        assertThat(res.alternatives()).hasSizeGreaterThanOrEqualTo(2);
        assertThat(res.pilots()).extracting(DesignDoc.Pilot::approach).containsExactly(PrepPipeline.MAIN, "rules", "ensemble");
        // sample of 6 sorted TRAIN tasks: train0..train5 -> 3 yes, 3 no
        assertThat(res.pilots()).allSatisfy(p -> assertThat(p.sampled()).isEqualTo(6));
        assertThat(res.pilots()).allSatisfy(p -> assertThat(p.accuracy()).isEqualTo(0.5));
        assertThat(res.predictions()).isNotEmpty();
        assertThat(res.recommendation()).isEqualTo("ensemble");
        assertThat(pilotCalls.get()).isEqualTo(18);
        assertThat(texts).noneMatch(t -> t.contains("SECRET_VALIDATION") || t.contains("SECRET_HELDOUT")
                || t.contains("valX") || t.contains("holdX"));
        assertThat(texts).anyMatch(t -> t.contains("note-42"));
        assertThat(skillQueries).contains("master-p1|3");

        List<ProjectMessage> msgs = store.messages("p1", 0, 100);
        assertThat(msgs).filteredOn(m -> m.role() == MessageRole.MASTER).hasSize(1);
        assertThat(msgs.get(msgs.size() - 1).content()).contains("Pilot trials").contains("Recommendation: ensemble");
        assertThat(board.items.values()).hasSize(PrepPipeline.STAGES.size())
                .allSatisfy(t -> assertThat(t.status()).isEqualTo(ai.mobiuslab.tasks.TaskStatus.DONE));

        int calls = texts.size();
        PrepPipeline.PrepResult again = prep.run("p1");
        assertThat(texts).hasSize(calls);
        assertThat(again.pilots()).isEqualTo(res.pilots());
        assertThat(store.messages("p1", 0, 100)).filteredOn(m -> m.role() == MessageRole.MASTER).hasSize(1);
        assertThat(prep.result("p1").critique()).isNotNull();
    }

    @Test
    void pilotBudgetCapsTotalCalls() {
        design(8);
        MasterProperties props = new MasterProperties(null, null, null, null, 0, null, null, 0, null, 0, null, null, 2, null);
        PrepPipeline.PrepResult res = pipeline(props).run("p1");
        assertThat(pilotCalls.get()).isEqualTo(2);
        assertThat(res.pilots().stream().mapToInt(DesignDoc.Pilot::sampled).sum()).isEqualTo(2);
        assertThat(res.pilots().get(2).notes()).contains("budget");
    }

    @Test
    void pilotScorerUsesFieldEquality() {
        assertThat(PrepPipeline.matches(Map.of("a", "Yes", "n", 2), Map.of("a", "yes", "n", 2.0, "extra", 1))).isTrue();
        assertThat(PrepPipeline.matches(Map.of("a", "yes"), Map.of("a", "no"))).isFalse();
        assertThat(PrepPipeline.matches(Map.of("a", "yes"), Map.of())).isFalse();
    }

    @Test
    void uiChangeTriageProposesConfinedFilesAndRepliesWithStatus() {
        List<Map<String, String>> proposed = new CopyOnWriteArrayList<>();
        List<String> ids = new CopyOnWriteArrayList<>();
        UiExtensionService svc = new UiExtensionService() {
            @Override
            public UiProposal propose(Actor actor, String projectId, String extensionId, String title, String description,
                                      Map<String, String> files) {
                proposed.add(files);
                ids.add(projectId + "/" + extensionId + "/" + actor.asString());
                return new UiProposal("uip1", projectId, extensionId, 1, title, description, files, "NEEDS_USER", null,
                        List.of("new panel"), actor.asString(), Instant.now());
            }

            @Override
            public UiProposal get(String proposalId) {
                return null;
            }

            @Override
            public List<UiProposal> applied() {
                return List.of();
            }

            @Override
            public UiProposal rollback(String extensionId, Actor actor, String reason) {
                return null;
            }
        };
        llm.decision = r -> new DecisionResult("m", Map.of(
                "intent", new DecisionAnswer("choice", null, ChatModule.UI_CHANGE, null, null, 0.9),
                "needs_master", new DecisionAnswer("noul", 0.9, null, null, null, 0.9)), null, 1, 0, "r");
        llm.structured = r -> new ChatModule.UiDraft("gene-panel", "Gene panel", "Shows genes", Map.of(
                "index.tsx", "export default () => null;",
                "frontend/src/extensions/gene-panel/styles.css", ".a{}",
                "../../App.tsx", "hack",
                "/etc/passwd.ts", "x",
                "evil.js", "x"));
        ChatModule chat = new ChatModule(llm, new MasterFakes.Prompts(), store, board, new MasterFakes.Usage(), bus,
                new MasterFakes.Memory(), null, MasterProperties.defaults(), provider(UiExtensionService.class, svc));
        ProjectMessage user = store.addMessage("p1", MessageRole.USER, "show me a gene panel", null, false, null);
        ProjectMessage reply = chat.handle("p1", user);

        assertThat(proposed).hasSize(1);
        assertThat(proposed.get(0)).containsOnlyKeys("index.tsx", "styles.css");
        assertThat(ids).containsExactly("p1/gene-panel/" + Actor.master("master-p1").asString());
        assertThat(reply.role()).isEqualTo(MessageRole.MASTER);
        assertThat(reply.content()).contains("waiting for your decision").contains("uip1");

        ChatModule without = new ChatModule(llm, new MasterFakes.Prompts(), store, board, new MasterFakes.Usage(), bus,
                new MasterFakes.Memory(), null, MasterProperties.defaults(), provider(UiExtensionService.class, null));
        assertThat(without.handle("p1", user).content()).contains("unavailable");
    }

    @Test
    void colourRequestRoutesToThemeProposalInsteadOfExtension() {
        List<String> extensionCalls = new CopyOnWriteArrayList<>();
        UiExtensionService ext = new UiExtensionService() {
            @Override
            public UiProposal propose(Actor actor, String projectId, String extensionId, String title, String description,
                                      Map<String, String> files) {
                extensionCalls.add(extensionId);
                return null;
            }

            @Override
            public UiProposal get(String proposalId) {
                return null;
            }

            @Override
            public List<UiProposal> applied() {
                return List.of();
            }

            @Override
            public UiProposal rollback(String extensionId, Actor actor, String reason) {
                return null;
            }
        };
        ai.mobiuslab.tasks.DecisionService decisions = new ai.mobiuslab.tasks.DecisionService() {
            @Override
            public ai.mobiuslab.tasks.UserDecision request(String boardId, Actor requester, String question,
                                                         List<String> options, Map<String, Object> context) {
                return new ai.mobiuslab.tasks.UserDecision("dec1", boardId, requester.asString(), question, options,
                        context, ai.mobiuslab.tasks.DecisionStatus.OPEN, null, null, Instant.now());
            }

            @Override
            public ai.mobiuslab.tasks.UserDecision answer(String id, String answer, Actor user) {
                return null;
            }

            @Override
            public java.util.Optional<ai.mobiuslab.tasks.UserDecision> await(String id, java.time.Duration timeout) {
                return java.util.Optional.empty();
            }

            @Override
            public List<ai.mobiuslab.tasks.UserDecision> open() {
                return List.of();
            }
        };
        ai.mobiuslab.uiext.UiThemeStore themeStore = new ai.mobiuslab.uiext.InMemoryUiThemeStore();
        ai.mobiuslab.uiext.UiThemeService themes = new ai.mobiuslab.uiext.UiThemeService(themeStore,
                provider(ai.mobiuslab.safety.SafetyGate.class, null), decisions,
                (url, png) -> ai.mobiuslab.uiext.ScreenshotProvider.Result.failed("no dev server"),
                ai.mobiuslab.workspace.WorkspaceTestSupport.monitor(), java.nio.file.Path.of("target/uitheme-test"),
                "http://localhost:55173");
        llm.decision = r -> new DecisionResult("m", Map.of(
                "intent", new DecisionAnswer("choice", null, ChatModule.UI_CHANGE, null, null, 0.9),
                "needs_master", new DecisionAnswer("noul", 0.9, null, null, null, 0.9)), null, 1, 0, "r");
        List<String> keys = new CopyOnWriteArrayList<>();
        llm.structured = r -> {
            keys.add(r.promptKey());
            return new ChatModule.UiRoute("theme", Map.of("paper", Map.of("--surface-2", "#f0f0f0")), "softer panels");
        };
        ChatModule chat = new ChatModule(llm, new MasterFakes.Prompts(), store, board, new MasterFakes.Usage(), bus,
                new MasterFakes.Memory(), null, MasterProperties.defaults(), provider(UiExtensionService.class, ext));
        chat.setUiThemes(provider(ai.mobiuslab.uiext.UiThemeService.class, themes));
        ProjectMessage user = store.addMessage("p1", MessageRole.USER, "make the panels a lighter grey", null, false, null);
        ProjectMessage reply = chat.handle("p1", user);

        assertThat(keys).containsExactly("master.ui.route");
        assertThat(extensionCalls).isEmpty();
        List<ai.mobiuslab.uiext.UiDocument> history = themes.history("theme");
        assertThat(history).hasSize(1);
        assertThat(history.get(0).status()).isEqualTo("NEEDS_USER");
        assertThat(history.get(0).requestedBy()).isEqualTo(Actor.master("master-p1").asString());
        assertThat(reply.content()).contains("theme change is waiting for your decision");
    }
}
