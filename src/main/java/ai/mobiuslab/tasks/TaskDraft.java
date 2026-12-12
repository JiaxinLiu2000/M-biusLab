package ai.mobiuslab.tasks;

/**
 * A planned item for {@link TaskBoard#restructure}; {@code parentRef} is null, an earlier draft's title,
 * {@code #n} (0-based index of an earlier draft) or an existing task id.
 */
public record TaskDraft(String title, String detail, String parentRef) {
}
