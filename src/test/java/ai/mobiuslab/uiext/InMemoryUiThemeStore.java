package ai.mobiuslab.uiext;

import ai.mobiuslab.common.Actor;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** In-memory {@link UiThemeStore} for tests. */
public final class InMemoryUiThemeStore implements UiThemeStore {

    private final Map<String, UiDocument> docs = new ConcurrentHashMap<>();
    private final Map<String, String> decisions = new ConcurrentHashMap<>();

    @Override
    public synchronized UiDocument insert(UiDocument d, Actor actor) {
        int next = (int) docs.values().stream().filter(x -> x.kind().equals(d.kind())).count() + 1;
        UiDocument stored = new UiDocument(d.id(), d.kind(), next, d.projectId(), d.content(), d.status(), d.reason(),
                d.reasons(), d.screenshotPath(), d.requestedBy(), d.createdAt());
        docs.put(d.id(), stored);
        return stored;
    }

    @Override
    public Optional<UiDocument> find(String id) {
        return Optional.ofNullable(docs.get(id));
    }

    @Override
    public UiDocument update(String id, String status, String shot, List<String> reasons, Actor actor) {
        return docs.compute(id, (k, d) -> d.with(status, shot, reasons == null ? List.of() : reasons));
    }

    @Override
    public void setDecision(String id, String decisionId, Actor actor) {
        decisions.put(id, decisionId);
    }

    @Override
    public Optional<String> decisionId(String id) {
        return Optional.ofNullable(decisions.get(id));
    }

    @Override
    public Optional<UiDocument> current(String kind) {
        return history(kind).stream().filter(d -> UiThemeService.APPLIED.equals(d.status())).findFirst();
    }

    @Override
    public List<UiDocument> history(String kind) {
        return docs.values().stream().filter(d -> d.kind().equals(kind))
                .sorted(Comparator.comparingInt(UiDocument::version).reversed()).toList();
    }
}
