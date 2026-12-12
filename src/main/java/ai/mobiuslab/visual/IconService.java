package ai.mobiuslab.visual;

import ai.mobiuslab.common.Actor;

import java.util.List;

/** Resolves, binds and serves animated SVG icons for canvas entities (devices, tools, agents). */
public interface IconService {

    /** Icon bound to the entity, else the best preset for {@code kindHint}, else the generic icon; never null. */
    IconAsset iconFor(String entityType, String entityId, String kindHint);

    /** Binds an existing icon to an entity (idempotent upsert) and returns the bound icon. */
    IconAsset bind(String entityType, String entityId, String iconId, Actor actor);

    /** All bindings of an entity type (all types when null or blank). */
    List<IconBinding> bindings(String entityType);

    /** A specific version, or the latest active one when {@code version} is null; NOT_FOUND otherwise. */
    IconAsset get(String iconId, Integer version);

    /** Latest version of every preset icon. */
    List<IconAsset> presets();
}
