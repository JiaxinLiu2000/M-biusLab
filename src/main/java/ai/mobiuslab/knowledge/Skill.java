package ai.mobiuslab.knowledge;

import java.time.Instant;

/**
 * A reusable, versioned capability description (how to do something on this platform or in research
 * work), stored as an Obsidian note of kind SKILL and retrieved on demand instead of living in prompts.
 *
 * @param skillId     stable id, e.g. "skill.experiment-design"
 * @param version     1-based version
 * @param name        short name
 * @param summary     one or two sentences shown in retrieval results
 * @param whenToUse   trigger description used for retrieval and routing
 * @param body        full Markdown instructions (read only when the skill is selected)
 * @param origin      "seed" (shipped with the platform) or "agent" (learned)
 * @param authorAgentId agent that wrote this version, null for seeds
 * @param noteId      backing memory note id
 * @param uses        how often agents used it
 * @param successRate fraction of uses reported successful (0 when unused)
 * @param createdAt   creation time of this version
 */
public record Skill(String skillId, int version, String name, String summary, String whenToUse, String body,
                    String origin, String authorAgentId, String noteId, long uses, double successRate,
                    Instant createdAt) {
}
