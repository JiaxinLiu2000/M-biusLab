package ai.mobiuslab.visual;

import ai.mobiuslab.common.Actor;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Thread-safe in-memory {@link VisualStore} for unit tests. */
final class InMemoryVisualStore implements VisualStore {

    final List<IconAsset> icons = new ArrayList<>();
    final Map<String, String> bindings = new ConcurrentHashMap<>();
    final List<StyleGuideVersion> guides = new ArrayList<>();
    int bindWrites;

    @Override
    public synchronized Optional<IconAsset> latest(String iconId) {
        return icons.stream().filter(i -> i.iconId().equals(iconId)).max(Comparator.comparingInt(IconAsset::version));
    }

    @Override
    public synchronized Optional<IconAsset> version(String iconId, int version) {
        return icons.stream().filter(i -> i.iconId().equals(iconId) && i.version() == version).findFirst();
    }

    @Override
    public synchronized List<IconAsset> latestByOrigin(String origin) {
        return icons.stream().filter(i -> i.origin().equals(origin)).map(i -> latest(i.iconId()).orElseThrow())
                .distinct().toList();
    }

    @Override
    public synchronized IconAsset addVersion(String iconId, String name, String kindHint, String svg, String origin,
                                             Actor actor) {
        IconAsset a = new IconAsset(iconId, latest(iconId).map(IconAsset::version).orElse(0) + 1, name, kindHint, svg,
                origin);
        icons.add(a);
        return a;
    }

    @Override
    public Optional<String> binding(String entityType, String entityId) {
        return Optional.ofNullable(bindings.get(entityType + "/" + entityId));
    }

    @Override
    public List<IconBinding> bindings(String entityType) {
        return bindings.entrySet().stream().map(e -> {
            int at = e.getKey().indexOf('/');
            return new IconBinding(e.getKey().substring(0, at), e.getKey().substring(at + 1), e.getValue());
        }).filter(b -> entityType == null || b.entityType().equals(entityType))
                .sorted(Comparator.comparing(IconBinding::entityId)).toList();
    }

    @Override
    public synchronized boolean bind(String entityType, String entityId, String iconId, Actor actor) {
        String prev = bindings.put(entityType + "/" + entityId, iconId);
        if (iconId.equals(prev)) {
            return false;
        }
        bindWrites++;
        return true;
    }

    @Override
    public synchronized Optional<StyleGuideVersion> latestGuide() {
        return guides.isEmpty() ? Optional.empty() : Optional.of(guides.get(guides.size() - 1));
    }

    @Override
    public synchronized StyleGuideVersion addGuide(String text, String reason, Actor actor) {
        StyleGuideVersion v = new StyleGuideVersion(guides.size() + 1, text, reason, actor.asString(), Instant.now());
        guides.add(v);
        return v;
    }

    @Override
    public synchronized List<StyleGuideVersion> guideHistory() {
        return guides.reversed();
    }
}
