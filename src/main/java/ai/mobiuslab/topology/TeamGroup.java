package ai.mobiuslab.topology;

/** A (possibly nested) group of team members. */
public record TeamGroup(String id, String name, String parentGroupId) {
}
