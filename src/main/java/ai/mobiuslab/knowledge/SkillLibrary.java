package ai.mobiuslab.knowledge;

import ai.mobiuslab.common.Actor;

import java.util.List;

/**
 * Library of skills every agent starts with (seeded at startup) and can extend. Retrieval is
 * permission-checked through memory scopes; proposals by agents pass the safety gate.
 */
public interface SkillLibrary {

    /** Best matching latest-version skills for a task description, visible to {@code agentId}. */
    List<Skill> find(String agentId, String query, int limit);

    /** Latest version of a skill; throws NOT_FOUND. */
    Skill get(String skillId);

    /** Stores a new skill or a new version (old version superseded, never deleted). */
    Skill propose(Actor actor, String agentId, SkillDraft draft, String reason);

    /** Records one use and its outcome (feeds successRate). */
    void recordUse(String skillId, String agentId, boolean success);

    /** All latest-version skills (for UI / master overview). */
    List<Skill> all();
}
