package ai.mobiuslab.knowledge;

/** Input for proposing a new skill or a new version of an existing one ({@code skillId} null = new). */
public record SkillDraft(String skillId, String name, String summary, String whenToUse, String body) {
}
