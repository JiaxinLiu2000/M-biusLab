package ai.mobiuslab.visual;

/**
 * An icon bound to a canvas entity. Entity types in use: {@code device}, {@code tool}, {@code agent},
 * {@code module} (moduleId) and {@code node} ({@code agentId + "/" + geneId}).
 *
 * @param entityType entity category
 * @param entityId   entity id
 * @param iconId     bound icon id (latest version is served)
 */
public record IconBinding(String entityType, String entityId, String iconId) {
}
