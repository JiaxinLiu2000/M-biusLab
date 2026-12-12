package ai.mobiuslab.genome;

import ai.mobiuslab.common.Actor;

/** Observer of module-catalog changes (e.g. to draw an icon for every new module); must not block or throw. */
public interface ModuleListener {

    /** A new module version was registered (CREATE_CODE_MODULE, master-created modules). */
    void onRegistered(ModuleDef def, Actor actor);

    /** An existing module version was reused in a genome (REUSE_MODULE). */
    default void onReused(String moduleId, int version) {
    }
}
