package ai.mobiuslab.knowledge;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.memory.MemoryNote;

/**
 * System-only write path for PUBLIC knowledge notes. Agent writes go through the ACL-checked
 * {@code MemoryService}; seeding and safety-approved skill versions are written by the platform itself,
 * which has no agent row and therefore no PUBLIC grant. Never exposed to agents directly.
 */
public interface SystemNoteWriter {

    /** Persists a fully built note (caller picks the id so links resolve up front); returns the stored note. */
    MemoryNote persist(MemoryNote note, Actor actor);

    /** Marks a note invalid, superseded by {@code supersededBy}. */
    void invalidate(String noteId, String reason, String supersededBy, Actor actor);
}
