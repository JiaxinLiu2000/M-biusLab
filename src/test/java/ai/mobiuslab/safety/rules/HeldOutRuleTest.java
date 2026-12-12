package ai.mobiuslab.safety.rules;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.safety.ActionKind;
import ai.mobiuslab.safety.ActionProposal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The data.held-out hard rule blocks agents from referee / held-out data. */
class HeldOutRuleTest {

    @TempDir
    Path home;

    private boolean hit(Actor actor, ActionKind kind, String target, String content) {
        var out = new HardRuleEngine().evaluate(ActionProposal.of(actor, kind, target, "test", content),
                new RuleSet(null, null, null, null), new HardRuleEngine.Options(home, false, true));
        return out.ruleHits().contains("data.held-out");
    }

    @Test
    void agentsTouchingHeldOutDataAreDenied() {
        Actor a = Actor.agent("agt_1");
        assertTrue(hit(a, ActionKind.CODE_EXEC, "db", "SELECT * FROM ref_task_case"));
        assertTrue(hit(a, ActionKind.CODE_EXEC, "py", "open('/referee/held_out.csv')"));
        assertTrue(hit(a, ActionKind.CODE_EXEC, "http", "GET /api/goals/g1/referee/inputs"));
        assertTrue(hit(a, ActionKind.FILE_WRITE, "data/referee/answers.json", "{}"));
        assertTrue(hit(a, ActionKind.SHELL_EXEC, "sh", "cat C:\\mobius\\referee\\x"));
    }

    @Test
    void usersAndUnrelatedContentPass() {
        assertFalse(hit(Actor.USER, ActionKind.CODE_EXEC, "db", "SELECT * FROM ref_task_case"));
        assertFalse(hit(Actor.agent("agt_1"), ActionKind.CODE_EXEC, "db", "SELECT preference FROM my_ref"));
        assertFalse(hit(Actor.agent("agt_1"), ActionKind.CODE_EXEC, "db", "split = 'VALIDATION' -- referee says"));
        assertFalse(hit(Actor.agent("agt_1"), ActionKind.CODE_EXEC, "py",
                "ref_seq = load(ref_genome)\nprint(len(ref_seq))"));
        assertFalse(hit(Actor.agent("agt_1"), ActionKind.PROMPT_CHANGE, "prompt",
                "Don't overfit to the held-out set; HELD_OUT stays sealed"));
    }
}
