package ai.mobiuslab.visual;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.llm.ChatMessage;
import ai.mobiuslab.llm.ChatRequest;
import ai.mobiuslab.llm.LlmGateway;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.SourceKind;
import ai.mobiuslab.monitor.Span;
import ai.mobiuslab.prompt.PromptLibrary;
import ai.mobiuslab.prompt.PromptTemplate;
import ai.mobiuslab.safety.ActionKind;
import ai.mobiuslab.safety.ActionProposal;
import ai.mobiuslab.safety.SafetyGate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/** Agent-drawn icons: prompt -> structured LLM SVG -> sanitizer (one repair round) -> safety gate -> new version. */
@Service
public class IconGenerator {

    /** Prompt key rendered for every generation. */
    public static final String PROMPT_KEY = "visual.icon.generate";

    static final String SCHEMA = """
            {"type":"object","required":["svg","name","rationale"],"properties":{
              "svg":{"type":"string","minLength":20},"name":{"type":"string","minLength":1},
              "rationale":{"type":"string"}}}""";

    /** Structured reply of the drawing model. */
    public record Drawing(String svg, String name, String rationale) {
    }

    private final LlmGateway llm;
    private final PromptLibrary prompts;
    private final ObjectProvider<SafetyGate> safety;
    private final SvgSanitizer sanitizer;
    private final VisualStore store;
    private final StyleGuideService guide;
    private final MonitorBus bus;

    /** Creates the generator. */
    public IconGenerator(LlmGateway llm, PromptLibrary prompts, ObjectProvider<SafetyGate> safety,
                         SvgSanitizer sanitizer, VisualStore store, StyleGuideService guide, MonitorBus bus) {
        this.llm = llm;
        this.prompts = prompts;
        this.safety = safety;
        this.sanitizer = sanitizer;
        this.store = store;
        this.guide = guide;
        this.bus = bus;
    }

    /** Icon id under which agent-drawn icons for a kind hint are versioned ({@code agent-<kind>}). */
    public static String iconId(String kindHint) {
        return "agent-" + PresetCatalog.stem(kindHint);
    }

    /** Draws, sanitizes, safety-reviews and stores a new agent icon version for {@code kindHint}. */
    public IconAsset generate(String requestedBy, String kindHint, String description) {
        if (requestedBy == null || requestedBy.isBlank() || kindHint == null || kindHint.isBlank()
                || PresetCatalog.stem(kindHint).isEmpty()) {
            throw MobiusException.invalid("requestedBy and kindHint are required");
        }
        String desc = description == null ? "" : description.strip();
        Actor actor = Actor.agent(requestedBy);
        try (Span span = bus.start(SourceKind.MODULE, "visual.icon", requestedBy, "draw icon " + kindHint)) {
            try {
                PromptTemplate t = prompts.latest(PROMPT_KEY);
                int version = t == null ? 1 : t.version();
                List<ChatMessage> messages = prompts.render(PROMPT_KEY, version, Map.of(
                        "styleGuide", guide.current().text(), "kindHint", kindHint, "description", desc));
                ChatRequest req = ChatRequest.of("visual.icon", requestedBy, messages).withPrompt(PROMPT_KEY, version);
                Drawing d = llm.chatStructured(req, SCHEMA, Drawing.class);
                String svg;
                try {
                    svg = sanitizer.sanitize(d.svg());
                } catch (SvgSanitizer.SvgRejectedException first) {
                    ChatRequest retry = req.appending(List.of(ChatMessage.assistant(d.svg()), ChatMessage.user(
                            "The SVG was rejected by the sanitizer:\n- " + String.join("\n- ", first.reasons())
                                    + "\nReturn a corrected icon that follows the style guide and the safety rules.")));
                    d = llm.chatStructured(retry, SCHEMA, Drawing.class);
                    svg = sanitizer.sanitize(d.svg());
                }
                safety.getObject().require(ActionProposal.of(actor, ActionKind.UI_ASSET_CHANGE, kindHint,
                        "agent-drawn icon '" + d.name() + "': " + d.rationale(), svg));
                IconAsset icon = store.addVersion(iconId(kindHint), cap(d.name(), 200), kindHint, svg, IconAsset.AGENT,
                        actor);
                span.ok("icon " + icon.iconId() + " v" + icon.version());
                return icon;
            } catch (RuntimeException e) {
                span.fail(e);
                throw e;
            }
        }
    }

    private static String cap(String s, int max) {
        String v = s == null || s.isBlank() ? "icon" : s.strip();
        return v.length() <= max ? v : v.substring(0, max);
    }
}
