package ai.mobiuslab.visual;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.MonitorEvent;
import ai.mobiuslab.monitor.SourceKind;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

/** Default {@link IconService}: binding, then preset, then latest agent-drawn icon for the kind, then generic. */
@Service
public class DefaultIconService implements IconService {

    private final VisualStore store;
    private final MonitorBus bus;

    /** Creates the service. */
    public DefaultIconService(VisualStore store, MonitorBus bus) {
        this.store = store;
        this.bus = bus;
    }

    @Override
    public IconAsset iconFor(String entityType, String entityId, String kindHint) {
        if (entityType != null && entityId != null) {
            Optional<IconAsset> bound = store.binding(entityType, entityId).flatMap(store::latest);
            if (bound.isPresent()) {
                return bound.get();
            }
        }
        if (kindHint != null && !kindHint.isBlank()) {
            Optional<IconAsset> preset = store.latest(PresetCatalog.iconId(kindHint));
            if (preset.isPresent()) {
                return preset.get();
            }
            Optional<IconAsset> drawn = store.latest(IconGenerator.iconId(kindHint));
            if (drawn.isPresent()) {
                return drawn.get();
            }
        }
        return store.latest(PresetCatalog.iconId(PresetCatalog.GENERIC))
                .orElseGet(() -> {
                    PresetCatalog.Preset p = PresetCatalog.loadOne(PresetCatalog.GENERIC);
                    return new IconAsset(p.iconId(), 1, p.name(), p.kindHint(), p.svg(), IconAsset.PRESET);
                });
    }

    @Override
    public IconAsset bind(String entityType, String entityId, String iconId, Actor actor) {
        if (entityType == null || entityType.isBlank() || entityId == null || entityId.isBlank()) {
            throw MobiusException.invalid("entityType and entityId are required");
        }
        IconAsset icon = get(iconId, null);
        if (store.bind(entityType, entityId, iconId, actor)) {
            bus.emit(MonitorEvent.of(SourceKind.MODULE, "visual", null, EventType.STATE_CHANGE,
                    "icon " + iconId + " bound to " + entityType + "/" + entityId).withTarget(entityType + "/" + entityId));
        }
        return icon;
    }

    @Override
    public IconAsset get(String iconId, Integer version) {
        if (iconId == null || iconId.isBlank()) {
            throw MobiusException.invalid("iconId is required");
        }
        Optional<IconAsset> icon = version == null ? store.latest(iconId) : store.version(iconId, version);
        return icon.orElseThrow(() -> MobiusException.notFound("icon", version == null ? iconId : iconId + "@" + version));
    }

    @Override
    public List<IconAsset> presets() {
        return store.latestByOrigin(IconAsset.PRESET);
    }

    @Override
    public List<IconBinding> bindings(String entityType) {
        return store.bindings(entityType == null || entityType.isBlank() ? null : entityType);
    }
}
