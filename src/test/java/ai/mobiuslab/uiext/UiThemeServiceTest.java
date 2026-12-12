package ai.mobiuslab.uiext;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.safety.ActionKind;
import ai.mobiuslab.safety.SafetyGate;
import ai.mobiuslab.safety.SafetyVerdict;
import ai.mobiuslab.workspace.WorkspaceTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tests hard rules (colour syntax, protected, contrast), escalation without screenshot, review and rollback. */
class UiThemeServiceTest {

    @TempDir
    Path tmp;

    UiExtensionServiceTest.FakeGate gate;
    UiExtensionServiceTest.FakeDecisions decisions;
    UiExtensionServiceTest.FakeShots shots;
    UiThemeService svc;
    final Actor agent = Actor.agent("agt-1");

    @BeforeEach
    void setUp() {
        gate = new UiExtensionServiceTest.FakeGate();
        decisions = new UiExtensionServiceTest.FakeDecisions();
        shots = new UiExtensionServiceTest.FakeShots();
        StaticListableBeanFactory bf = new StaticListableBeanFactory();
        bf.addBean("gate", gate);
        svc = new UiThemeService(new InMemoryUiThemeStore(), bf.getBeanProvider(SafetyGate.class), decisions, shots,
                WorkspaceTestSupport.monitor(), tmp, "http://localhost:55173");
    }

    private static Map<String, Object> paper(String token, String value) {
        return Map.of("paper", Map.of(token, value));
    }

    private static boolean has(UiDocument d, String rule) {
        return d.reasons().stream().anyMatch(r -> r.contains("[" + rule + "]"));
    }

    @Test
    void chromaticColoursPass() {
        for (String c : List.of("#f5f5f5", "rgb(240, 240, 240)", "hsl(210 50% 96%)", "rgba(0,0,0,0.1)", "#e8f1f8")) {
            UiDocument d = svc.propose(Actor.USER, UiDocument.THEME, null, paper("--surface-2", c), "tint");
            assertEquals(UiThemeService.APPLIED, d.status(), c + " " + d.reasons());
        }
        UiDocument accent = svc.propose(Actor.USER, UiDocument.THEME, null, paper("--accent", "#0072B2"), "blue");
        assertEquals(UiThemeService.APPLIED, accent.status(), accent.reasons().toString());
    }

    @Test
    void injectionAndInvalidColoursAreRejected() {
        for (String c : List.of("url(javascript:alert(1))", "expression(alert(1))", "red; background:url(x)", "#12")) {
            UiDocument d = svc.propose(agent, UiDocument.THEME, null, paper("--surface-2", c), "x");
            assertEquals(UiThemeService.DENIED, d.status(), c);
            assertTrue(has(d, "theme.color"), c + " " + d.reasons());
        }
        assertTrue(gate.seen.isEmpty());
    }

    @Test
    void warningTokensAreImmutable() {
        for (String t : List.of("--warn", "--alert", "--ok")) {
            UiDocument d = svc.propose(Actor.USER, UiDocument.THEME, null, paper(t, "#777777"), "x");
            assertEquals(UiThemeService.DENIED, d.status());
            assertTrue(has(d, "theme.protected"), d.reasons().toString());
        }
        UiDocument unknown = svc.propose(Actor.USER, UiDocument.THEME, null, paper("--brand", "#777777"), "x");
        assertTrue(has(unknown, "theme.token"));
    }

    @Test
    void contrastIsEnforced() {
        UiDocument d = svc.propose(agent, UiDocument.THEME, null, paper("--ink", "#999999"), "soft ink");
        assertEquals(UiThemeService.DENIED, d.status());
        assertTrue(has(d, "theme.contrast"), d.reasons().toString());
        UiDocument mutedAccent = svc.propose(agent, UiDocument.THEME, null, paper("--accent", "#E69F00"), "orange");
        assertTrue(has(mutedAccent, "theme.contrast"), mutedAccent.reasons().toString());
        UiDocument ok = svc.propose(Actor.USER, UiDocument.THEME, null, paper("--ink", "#222222"), "ink");
        assertEquals(UiThemeService.APPLIED, ok.status(), ok.reasons().toString());
    }

    @Test
    void agentProposalWithoutScreenshotEscalatesThenUserApproves() {
        shots.ok = false;
        UiDocument d = svc.propose(agent, UiDocument.THEME, "p1", paper("--surface-2", "#f2f2f2"), "denser");
        assertEquals(UiThemeService.NEEDS_USER, d.status());
        assertTrue(gate.seen.isEmpty(), "no review without a screenshot");
        assertEquals(1, decisions.open().size());
        assertEquals(0, svc.theme().version());
        UiDocument approved = svc.answerAndResolve(d.id(), "approve", Actor.USER);
        assertEquals(UiThemeService.APPLIED, approved.status());
        assertEquals("#f2f2f2", ((Map<?, ?>) svc.theme().content().get("paper")).get("--surface-2"));
    }

    @Test
    void agentProposalWithScreenshotIsReviewedAsFrontendChange() {
        UiDocument d = svc.propose(agent, UiDocument.LAYOUT, null, Map.of("dockWidth", 420), "wider dock");
        assertEquals(UiThemeService.APPLIED, d.status());
        assertEquals(ActionKind.FRONTEND_CHANGE, gate.seen.getFirst().kind());
        assertEquals("layout", gate.seen.getFirst().target());
        assertTrue(gate.seen.getFirst().attachments().containsKey("screenshotPath"));
        gate.decision = SafetyVerdict.Decision.DENY;
        UiDocument denied = svc.propose(agent, UiDocument.LAYOUT, null, Map.of("dockWidth", 500), "x");
        assertEquals(UiThemeService.DENIED, denied.status());
        assertEquals(420, svc.layout().content().get("dockWidth"));
    }

    @Test
    void layoutKeepsChatAndBounds() {
        UiDocument d = svc.propose(Actor.USER, UiDocument.LAYOUT, null,
                Map.of("panelOrder", List.of("progress"), "dockWidth", 1000), "x");
        assertTrue(has(d, "layout.core-panel"));
        assertTrue(has(d, "layout.dock-width"));
    }

    @Test
    void rollbackRestoresPreviousThenDefaults() {
        svc.propose(Actor.USER, UiDocument.THEME, null, paper("--surface-2", "#f0f0f0"), "v1");
        svc.propose(Actor.USER, UiDocument.THEME, null, paper("--surface-2", "#e8e8e8"), "v2");
        assertEquals(2, svc.theme().version());
        UiDocument back = svc.rollback(UiDocument.THEME, Actor.USER, "too dark");
        assertEquals(1, back.version());
        assertEquals("#f0f0f0", ((Map<?, ?>) back.content().get("paper")).get("--surface-2"));
        assertEquals(0, svc.rollback(UiDocument.THEME, Actor.USER, null).version());
        assertEquals(3, svc.history(UiDocument.THEME).size() + 1);
    }
}
