package ai.mobiuslab.people;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.Ids;
import ai.mobiuslab.memory.MemoryBackend;
import ai.mobiuslab.memory.MemoryHit;
import ai.mobiuslab.memory.MemoryNote;
import ai.mobiuslab.memory.MemoryQuery;
import ai.mobiuslab.memory.MemoryService;
import ai.mobiuslab.memory.MemoryWrite;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** In-memory {@link MemoryService} recording writes and invalidations for unit tests. */
public final class InMemoryMemory implements MemoryService {

    /** Notes by id. */
    public final Map<String, MemoryNote> notes = new ConcurrentHashMap<>();

    @Override
    public MemoryNote write(Actor actor, String agentId, MemoryWrite w) {
        MemoryNote n = new MemoryNote(Ids.newId("mem"), w.scope(), agentId, w.groupId(), w.kind(), w.title(), w.body(),
                w.tags(), w.links(), w.source(), w.confidence(), Instant.now(), false, null);
        notes.put(n.id(), n);
        return n;
    }

    @Override
    public List<MemoryHit> search(String agentId, MemoryQuery query) {
        return List.of();
    }

    @Override
    public MemoryNote get(String agentId, String noteId) {
        return notes.get(noteId);
    }

    @Override
    public void invalidate(Actor actor, String agentId, String noteId, String reason, String supersededBy) {
        notes.computeIfPresent(noteId, (k, n) -> new MemoryNote(n.id(), n.scope(), n.ownerAgentId(), n.groupId(), n.kind(),
                n.title(), n.body(), n.tags(), n.links(), n.source(), n.confidence(), n.createdAt(), true, supersededBy));
    }

    @Override
    public GraphView graph(Map<String, String> filter) {
        return new GraphView(List.of(), List.of());
    }

    @Override
    public void registerBackend(MemoryBackend backend, Actor actor) {
    }
}
