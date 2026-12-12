package ai.mobiuslab.people;

import ai.mobiuslab.common.Actor;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** In-memory {@link ResearcherStore} for unit tests. */
public final class InMemoryResearcherStore implements ResearcherStore {

    private final Map<String, Researcher> rows = new ConcurrentHashMap<>();
    private final Map<String, String> notes = new ConcurrentHashMap<>();

    @Override
    public Optional<Researcher> find(String id) {
        return Optional.ofNullable(rows.get(id));
    }

    @Override
    public List<Researcher> list() {
        return rows.values().stream().sorted(Comparator.comparing(Researcher::displayName)).toList();
    }

    @Override
    public Researcher save(Researcher r, Actor actor) {
        Researcher stored = new Researcher(r.id(), r.displayName(), r.role(), r.description(), r.preferences(),
                r.lastSeenAt(), Instant.now());
        rows.put(r.id(), stored);
        return stored;
    }

    @Override
    public void touch(String id, Instant at) {
        rows.computeIfPresent(id, (k, r) -> new Researcher(r.id(), r.displayName(), r.role(), r.description(),
                r.preferences(), at, r.createdAt()));
    }

    @Override
    public Optional<String> personNote(String researcherId, String agentId) {
        return Optional.ofNullable(notes.get(researcherId + "/" + agentId));
    }

    @Override
    public void setPersonNote(String researcherId, String agentId, String noteId, Actor actor) {
        notes.put(researcherId + "/" + agentId, noteId);
    }
}
