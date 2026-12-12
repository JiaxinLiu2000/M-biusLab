package ai.mobiuslab.evolution;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.Ids;
import ai.mobiuslab.common.MobiusException;
import org.springframework.stereotype.Service;

import java.util.List;

/** Creates and lists goal objectives; every goal gets a default "primary" objective on first use. */
@Service
public class ObjectiveService {

    /** Name of the auto-created objective. */
    public static final String PRIMARY = "primary";

    private final EvolutionStore store;

    /** Spring constructor. */
    public ObjectiveService(EvolutionStore store) {
        this.store = store;
    }

    /** Creates an objective; idempotent by (goalId, name). */
    public synchronized Objective create(String goalId, String name, String description, Objective.Direction direction,
                                         double weight, Actor actor) {
        if (goalId == null || goalId.isBlank() || name == null || name.isBlank()) {
            throw MobiusException.invalid("goalId and name are required");
        }
        for (Objective o : store.objectives(goalId)) {
            if (o.name().equals(name)) {
                return o;
            }
        }
        Objective o = new Objective(Ids.newId("obj"), goalId, name, description,
                direction == null ? Objective.Direction.MAX : direction, weight <= 0 ? 1.0 : weight);
        try {
            store.insertObjective(o, actor);
        } catch (RuntimeException e) {
            // another instance won the (goalId, name) unique key race: return the stored row
            for (Objective existing : store.objectives(goalId)) {
                if (existing.name().equals(name)) {
                    return existing;
                }
            }
            throw e;
        }
        return o;
    }

    /** Lists objectives, creating the primary one when the goal has none. */
    public List<Objective> list(String goalId) {
        List<Objective> all = store.objectives(goalId);
        if (all.isEmpty()) {
            primary(goalId, Actor.SYSTEM);
            all = store.objectives(goalId);
        }
        return all;
    }

    /** Returns the primary objective, creating it from the goal if missing. */
    public Objective primary(String goalId, Actor actor) {
        return create(goalId, PRIMARY, "Referee overall score of goal " + goalId, Objective.Direction.MAX, 1.0, actor);
    }

    /** Resolves an objective id of a goal (null, blank or "primary" → auto-created primary objective). */
    public Objective resolve(String goalId, String objectiveId) {
        if (objectiveId == null || objectiveId.isBlank() || PRIMARY.equals(objectiveId)) {
            return primary(goalId, Actor.SYSTEM);
        }
        return store.objectives(goalId).stream().filter(o -> o.id().equals(objectiveId) || o.name().equals(objectiveId))
                .findFirst().orElseThrow(() -> MobiusException.notFound("objective", objectiveId));
    }
}
