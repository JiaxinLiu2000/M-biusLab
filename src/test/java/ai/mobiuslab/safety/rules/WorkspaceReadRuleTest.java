package ai.mobiuslab.safety.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.safety.ActionKind;
import ai.mobiuslab.safety.ActionProposal;
import ai.mobiuslab.safety.SafetyVerdict.Decision;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** WORKSPACE_READ proposals are path-checked: protected (referee / held-out / secret) paths are denied. */
class WorkspaceReadRuleTest {

    @TempDir
    Path home;

    private HardRuleEngine.Outcome read(String target) {
        return new HardRuleEngine().evaluate(
                ActionProposal.of(Actor.USER, ActionKind.WORKSPACE_READ, target, "test", null),
                RuleSetLoader.loadDefault(), new HardRuleEngine.Options(home, false, true));
    }

    @Test
    void protectedPathsAreDenied() {
        for (String rel : new String[] {"workspaces/shared/referee/answers.png", "workspaces/agents/a1/held-out/x.png",
                "workspaces/agents/a1/held_out/x.png", "workspaces/shared/secrets/k.png", "workspaces/agents/a1/.env"}) {
            HardRuleEngine.Outcome out = read(home.resolve(rel).toString());
            assertEquals(Decision.DENY, out.decision(), rel);
            assertTrue(out.ruleHits().contains("path.protected"), rel);
        }
    }

    @Test
    void escapesAreDeniedAndPlainWorkspaceFilesPass() {
        assertEquals(Decision.DENY, read(home.getParent().resolve("outside.png").toString()).decision());
        assertEquals(Decision.DENY, read("workspaces/../../etc/passwd").decision());
        assertTrue(read(home.resolve("workspaces/agents/a1/plot.png").toString()).passed());
    }
}
