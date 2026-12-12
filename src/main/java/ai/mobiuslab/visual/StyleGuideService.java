package ai.mobiuslab.visual;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.MonitorEvent;
import ai.mobiuslab.monitor.SourceKind;
import ai.mobiuslab.safety.ActionKind;
import ai.mobiuslab.safety.ActionProposal;
import ai.mobiuslab.safety.SafetyGate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

/** Versioned icon style guide (seeded from {@code visual/style-guide.md}); agents improve it via safety-reviewed proposals. */
@Service
public class StyleGuideService {

    /** Classpath location of the seed guide. */
    public static final String RESOURCE = "visual/style-guide.md";
    /** Safety target used for style-guide proposals. */
    public static final String TARGET = "style-guide";

    private static final int MAX_LENGTH = 40_000;

    private final VisualStore store;
    private final ObjectProvider<SafetyGate> safety;
    private final MonitorBus bus;

    /** Creates the service. */
    public StyleGuideService(VisualStore store, ObjectProvider<SafetyGate> safety, MonitorBus bus) {
        this.store = store;
        this.safety = safety;
        this.bus = bus;
    }

    /** Latest guide; falls back to the bundled resource before the seed has been imported. */
    public StyleGuideVersion current() {
        return store.latestGuide().orElseGet(() -> new StyleGuideVersion(0, seedText(), "bundled", "SYSTEM:system",
                Instant.EPOCH));
    }

    /** Imports the bundled guide as version 1 when the table is empty; returns true when imported. */
    public boolean seedIfEmpty() {
        if (store.latestGuide().isPresent()) {
            return false;
        }
        store.addGuide(seedText(), "seed from " + RESOURCE, Actor.SYSTEM);
        return true;
    }

    /** Proposes a new guide version; requires SafetyGate ALLOW for UI_ASSET_CHANGE on "style-guide". */
    public StyleGuideVersion propose(String newText, Actor actor, String reason) {
        if (newText == null || newText.isBlank() || newText.length() > MAX_LENGTH) {
            throw MobiusException.invalid("style guide text must be 1.." + MAX_LENGTH + " characters");
        }
        StyleGuideVersion base = current();
        if (base.text().equals(newText)) {
            return base;
        }
        safety.getObject().require(ActionProposal.of(actor, ActionKind.UI_ASSET_CHANGE, TARGET,
                reason == null ? "update icon style guide" : reason, newText));
        StyleGuideVersion v = store.addGuide(newText, reason, actor);
        bus.emit(MonitorEvent.of(SourceKind.MODULE, "visual", actor.id(), EventType.STATE_CHANGE,
                "style guide v" + v.version()).withTarget(TARGET));
        return v;
    }

    /** All stored versions, newest first. */
    public List<StyleGuideVersion> history() {
        return store.guideHistory();
    }

    /** Text of the bundled seed guide. */
    static String seedText() {
        try (InputStream in = StyleGuideService.class.getClassLoader().getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw MobiusException.notFound("style guide resource", RESOURCE);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
