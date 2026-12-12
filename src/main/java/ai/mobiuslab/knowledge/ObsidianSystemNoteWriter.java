package ai.mobiuslab.knowledge;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.memory.MemoryNote;
import ai.mobiuslab.memory.ObsidianQdrantBackend;
import org.springframework.stereotype.Component;

/** {@link SystemNoteWriter} backed by the default Obsidian + Qdrant memory backend. */
@Component
public class ObsidianSystemNoteWriter implements SystemNoteWriter {

    private final ObsidianQdrantBackend backend;

    /** Creates the writer. */
    public ObsidianSystemNoteWriter(ObsidianQdrantBackend backend) {
        this.backend = backend;
    }

    /** {@inheritDoc} */
    @Override
    public MemoryNote persist(MemoryNote note, Actor actor) {
        return backend.persist(note, actor);
    }

    /** {@inheritDoc} */
    @Override
    public void invalidate(String noteId, String reason, String supersededBy, Actor actor) {
        backend.invalidate(noteId, reason, supersededBy, actor);
    }
}
