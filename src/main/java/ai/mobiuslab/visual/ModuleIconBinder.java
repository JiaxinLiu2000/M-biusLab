package ai.mobiuslab.visual;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.genome.ModuleDef;
import ai.mobiuslab.genome.ModuleListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

/**
 * Gives every new (or newly reused) catalog module an illustration: asynchronously asks {@link IconGenerator} for an
 * icon and binds it as {@code ("module", moduleId)}. Skipped silently when the module already has a binding or no
 * LLM is reachable (the generator fails and the canvas keeps the kind preset).
 */
@Component
public class ModuleIconBinder implements ModuleListener {

    /** Binding entity type of catalog modules. */
    public static final String MODULE = "module";
    /** Binding entity type of genome nodes ({@code agentId/geneId}). */
    public static final String NODE = "node";

    private static final Logger log = LoggerFactory.getLogger(ModuleIconBinder.class);

    private final ObjectProvider<IconGenerator> generator;
    private final ObjectProvider<IconService> icons;
    private final Executor executor;
    private final Set<String> inFlight = ConcurrentHashMap.newKeySet();

    /** Spring constructor; generation runs on virtual threads. */
    @org.springframework.beans.factory.annotation.Autowired
    public ModuleIconBinder(ObjectProvider<IconGenerator> generator, ObjectProvider<IconService> icons) {
        this(generator, icons, r -> Thread.ofVirtual().name("module-icon").start(r));
    }

    /** Constructor with an explicit executor (tests run inline). */
    public ModuleIconBinder(ObjectProvider<IconGenerator> generator, ObjectProvider<IconService> icons, Executor executor) {
        this.generator = generator;
        this.icons = icons;
        this.executor = executor;
    }

    @Override
    public void onRegistered(ModuleDef def, Actor actor) {
        String by = actor != null && actor.kind() == Actor.Kind.AGENT ? actor.id() : "module-icons";
        request(def.moduleId(), def.name(), def.description(), by);
    }

    @Override
    public void onReused(String moduleId, int version) {
        request(moduleId, moduleId, null, "module-icons");
    }

    /** Generates and binds an icon for a module unless it is bound already or a request is running. */
    void request(String moduleId, String kindHint, String description, String requestedBy) {
        IconService service = icons.getIfAvailable();
        IconGenerator gen = generator.getIfAvailable();
        if (service == null || gen == null || moduleId == null || !inFlight.add(moduleId)) {
            return;
        }
        try {
            executor.execute(() -> {
                try {
                    boolean bound = service.bindings(MODULE).stream().anyMatch(b -> b.entityId().equals(moduleId));
                    if (!bound) {
                        IconAsset icon = gen.generate(requestedBy, kindHint, description);
                        service.bind(MODULE, moduleId, icon.iconId(), Actor.SYSTEM);
                    }
                } catch (RuntimeException e) {
                    log.debug("No icon for module {}: {}", moduleId, e.getMessage());
                } finally {
                    inFlight.remove(moduleId);
                }
            });
        } catch (RuntimeException e) {
            inFlight.remove(moduleId);
        }
    }
}
