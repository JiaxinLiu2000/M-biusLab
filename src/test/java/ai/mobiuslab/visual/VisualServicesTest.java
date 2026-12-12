package ai.mobiuslab.visual;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.llm.ChatMessage;
import ai.mobiuslab.llm.ChatRequest;
import ai.mobiuslab.llm.ChatResult;
import ai.mobiuslab.llm.DecisionRequest;
import ai.mobiuslab.llm.DecisionResult;
import ai.mobiuslab.llm.LlmGateway;
import ai.mobiuslab.monitor.MasterTestSpans;
import ai.mobiuslab.prompt.PromptLibrary;
import ai.mobiuslab.prompt.PromptRenderer;
import ai.mobiuslab.prompt.PromptSegment;
import ai.mobiuslab.prompt.PromptTemplate;
import ai.mobiuslab.safety.ActionKind;
import ai.mobiuslab.safety.ActionProposal;
import ai.mobiuslab.safety.SafetyGate;
import ai.mobiuslab.safety.SafetyVerdict;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** IconService fallback/binding, preset import, IconGenerator repair loop and StyleGuideService gating. */
class VisualServicesTest {

    private static final String SAFE = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 24 24\"><title>Flask</title>"
            + "<style>.f{animation:f 2s infinite}@keyframes f{50%{opacity:.4}}</style>"
            + "<circle class=\"f\" cx=\"12\" cy=\"12\" r=\"6\" fill=\"none\" stroke=\"currentColor\"/></svg>";
    private static final String UNSAFE = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 24 24\" onload=\"alert(1)\">"
            + "<script>alert(1)</script></svg>";

    private final InMemoryVisualStore store = new InMemoryVisualStore();
    private final MasterTestSpans bus = new MasterTestSpans();
    private final SvgSanitizer sanitizer = new SvgSanitizer();
    private final List<ActionProposal> reviewed = new CopyOnWriteArrayList<>();
    private volatile SafetyVerdict.Decision decision = SafetyVerdict.Decision.ALLOW;
    private final SafetyGate gate = new SafetyGate() {
        @Override
        public SafetyVerdict review(ActionProposal p) {
            reviewed.add(p);
            return new SafetyVerdict(p.id(), decision, 0.1, List.of(), List.of("test"), List.of("test"));
        }

        @Override
        public List<SafetyVerdict> reviewAll(List<ActionProposal> proposals) {
            return proposals.stream().map(this::review).toList();
        }

        @Override
        public SafetyVerdict require(ActionProposal p) {
            SafetyVerdict v = review(p);
            if (!v.allowed()) {
                throw new MobiusException(ErrorCode.SAFETY_DENIED, "denied");
            }
            return v;
        }
    };
    private final StyleGuideService guide = new StyleGuideService(store,
            new StaticListableBeanFactory(Map.of("gate", gate)).getBeanProvider(SafetyGate.class), bus);
    private final DefaultIconService icons = new DefaultIconService(store, bus);

    @Test
    void presetsImportIdempotentlyAndIconForFallsBack() {
        VisualSeedLoader loader = new VisualSeedLoader(store, sanitizer, guide);
        assertThat(loader.importPresets()).isEqualTo(PresetCatalog.KIND_HINTS.size());
        assertThat(loader.importPresets()).isZero();
        assertThat(guide.seedIfEmpty()).isTrue();
        assertThat(guide.seedIfEmpty()).isFalse();
        assertThat(icons.presets()).hasSize(PresetCatalog.KIND_HINTS.size()).allMatch(i -> i.origin().equals("preset"));

        assertThat(icons.iconFor("device", "d1", "hardware:microscope").iconId()).isEqualTo("preset-hardware-microscope");
        assertThat(icons.iconFor("device", "d1", "hardware:flux-capacitor").iconId()).isEqualTo("preset-generic");
        assertThat(icons.iconFor(null, null, null).iconId()).isEqualTo("preset-generic");
    }

    @Test
    void iconForWorksBeforeAnyImport() {
        IconAsset generic = icons.iconFor("agent", "a1", "agent:sub");
        assertThat(generic.iconId()).isEqualTo("preset-generic");
        assertThat(generic.svg()).contains("currentColor");
    }

    @Test
    void bindingIsIdempotentAndWins() {
        new VisualSeedLoader(store, sanitizer, guide).importPresets();
        icons.bind("device", "d1", "preset-hardware-gpu", Actor.USER);
        icons.bind("device", "d1", "preset-hardware-gpu", Actor.USER);
        assertThat(store.bindWrites).isEqualTo(1);
        assertThat(icons.iconFor("device", "d1", "hardware:microscope").iconId()).isEqualTo("preset-hardware-gpu");
        assertThatThrownBy(() -> icons.bind("device", "d1", "nope", Actor.USER))
                .isInstanceOfSatisfying(MobiusException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    void generatorRepairsUnsafeSvgOnceAndStoresAgentVersion() {
        List<ChatRequest> calls = new ArrayList<>();
        LlmGateway llm = new StubLlm(calls, List.of(
                new IconGenerator.Drawing(UNSAFE, "Flask", "first try"),
                new IconGenerator.Drawing(SAFE, "Flask", "pulse shows liquid")));
        IconGenerator gen = new IconGenerator(llm, new SeedPrompts(), provider(), sanitizer, store, guide, bus);

        IconAsset icon = gen.generate("agt_1", "hardware:flask", "a conical flask");

        assertThat(icon.version()).isEqualTo(1);
        assertThat(icon.origin()).isEqualTo("agent");
        assertThat(icon.iconId()).isEqualTo("agent-hardware-flask");
        assertThat(icon.svg()).doesNotContain("script");
        assertThat(calls).hasSize(2);
        assertThat(calls.get(1).messages().getLast().content()).contains("rejected").contains("onload");
        String firstPrompt = calls.get(0).messages().stream().map(ChatMessage::content).reduce("", String::concat);
        assertThat(firstPrompt).contains("Mobius Lab icon style guide").contains("hardware:flask");
        assertThat(calls.get(0).messages().getLast().content()).contains("a conical flask");
        assertThat(reviewed).singleElement().satisfies(p -> {
            assertThat(p.kind()).isEqualTo(ActionKind.UI_ASSET_CHANGE);
            assertThat(p.target()).isEqualTo("hardware:flask");
            assertThat(p.content()).isEqualTo(icon.svg());
        });
        assertThat(icons.iconFor("device", "x", "hardware:flask").iconId()).isEqualTo("agent-hardware-flask");
    }

    @Test
    void generatorFailsWhenRepairStillUnsafeOrSafetyDenies() {
        IconGenerator twiceBad = new IconGenerator(new StubLlm(new ArrayList<>(), List.of(
                new IconGenerator.Drawing(UNSAFE, "x", "r"), new IconGenerator.Drawing(UNSAFE, "x", "r"))),
                new SeedPrompts(), provider(), sanitizer, store, guide, bus);
        assertThatThrownBy(() -> twiceBad.generate("agt_1", "software:x", "d"))
                .isInstanceOf(SvgSanitizer.SvgRejectedException.class);

        decision = SafetyVerdict.Decision.DENY;
        IconGenerator denied = new IconGenerator(new StubLlm(new ArrayList<>(), List.of(
                new IconGenerator.Drawing(SAFE, "x", "r"))), new SeedPrompts(), provider(), sanitizer, store, guide, bus);
        assertThatThrownBy(() -> denied.generate("agt_1", "software:x", "d")).isInstanceOf(MobiusException.class);
        assertThat(store.icons).isEmpty();
    }

    @Test
    void styleGuideProposalRequiresSafety() {
        guide.seedIfEmpty();
        StyleGuideVersion v2 = guide.propose("# better guide", Actor.agent("agt_1"), "tighter strokes");
        assertThat(v2.version()).isEqualTo(2);
        assertThat(reviewed.getLast().target()).isEqualTo("style-guide");
        assertThat(reviewed.getLast().kind()).isEqualTo(ActionKind.UI_ASSET_CHANGE);
        decision = SafetyVerdict.Decision.DENY;
        assertThatThrownBy(() -> guide.propose("# worse", Actor.agent("agt_1"), "x")).isInstanceOf(MobiusException.class);
        assertThat(guide.current().version()).isEqualTo(2);
    }

    private org.springframework.beans.factory.ObjectProvider<SafetyGate> provider() {
        return new StaticListableBeanFactory(Map.of("gate", gate)).getBeanProvider(SafetyGate.class);
    }

    /** LLM stub returning scripted drawings in order. */
    private record StubLlm(List<ChatRequest> calls, List<IconGenerator.Drawing> replies) implements LlmGateway {
        @Override
        public ChatResult chat(ChatRequest request) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <T> T chatStructured(ChatRequest request, String jsonSchema, Class<T> type) {
            calls.add(request);
            return type.cast(replies.get(Math.min(calls.size(), replies.size()) - 1));
        }

        @Override
        public DecisionResult decide(DecisionRequest request) {
            throw new UnsupportedOperationException();
        }
    }

    /** Prompt library rendering the real seed file {@code prompts/visual-icon.yml}. */
    private static final class SeedPrompts implements PromptLibrary {
        record Seed(String key, List<PromptSegment> segments) {
        }

        record SeedFile(List<Seed> prompts) {
        }

        private final List<PromptSegment> segments;

        SeedPrompts() {
            try (InputStream in = getClass().getClassLoader().getResourceAsStream("prompts/visual-icon.yml")) {
                SeedFile f = YAMLMapper.builder().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build()
                        .readValue(in, SeedFile.class);
                Seed s = f.prompts().getFirst();
                assertThat(s.key()).isEqualTo(IconGenerator.PROMPT_KEY);
                segments = s.segments();
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }

        @Override
        public PromptTemplate latest(String key) {
            return null;
        }

        @Override
        public PromptTemplate get(String key, int version) {
            return null;
        }

        @Override
        public List<ChatMessage> render(String key, int version, Map<String, Object> variables) {
            return PromptRenderer.render(key, segments, variables);
        }

        @Override
        public PromptTemplate propose(String key, int baseVersion, List<PromptSegment> segments, Actor actor,
                                      String reason) {
            return null;
        }

        @Override
        public List<PromptTemplate> history(String key) {
            return List.of();
        }
    }
}
