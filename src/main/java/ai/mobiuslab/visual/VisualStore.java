package ai.mobiuslab.visual;

import ai.mobiuslab.common.Actor;

import java.util.List;
import java.util.Optional;

/** Persistence for icons, entity bindings and style-guide versions. */
public interface VisualStore {

    /** Latest ACTIVE version of an icon. */
    Optional<IconAsset> latest(String iconId);

    /** A specific version of an icon. */
    Optional<IconAsset> version(String iconId, int version);

    /** Latest version of every icon with the given origin. */
    List<IconAsset> latestByOrigin(String origin);

    /** Stores the next version of {@code iconId} (version 1 if new), superseding the previous one. */
    IconAsset addVersion(String iconId, String name, String kindHint, String svg, String origin, Actor actor);

    /** Icon id bound to an entity. */
    Optional<String> binding(String entityType, String entityId);

    /** Upserts a binding; returns false when it already pointed at {@code iconId} (no-op). */
    boolean bind(String entityType, String entityId, String iconId, Actor actor);

    /** All bindings of an entity type (all types when null), ordered by entity id. */
    List<IconBinding> bindings(String entityType);

    /** Latest style-guide version. */
    Optional<StyleGuideVersion> latestGuide();

    /** Stores the next style-guide version. */
    StyleGuideVersion addGuide(String text, String reason, Actor actor);

    /** All style-guide versions, newest first. */
    List<StyleGuideVersion> guideHistory();
}
