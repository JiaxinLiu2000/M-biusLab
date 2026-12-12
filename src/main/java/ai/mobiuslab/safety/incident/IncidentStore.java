package ai.mobiuslab.safety.incident;

import ai.mobiuslab.common.Actor;

import java.util.List;
import java.util.Optional;

/** Persistence of safety incidents and project halt states. */
public interface IncidentStore {

    /** Inserts an incident; returns the stored one (the existing one when the id or verdict id is already known). */
    SafetyIncident insert(SafetyIncident incident, Actor actor);

    /** Updates status and resolution of an incident. */
    SafetyIncident update(SafetyIncident incident, Actor actor);

    /** Incident by id. */
    Optional<SafetyIncident> find(String id);

    /** Incident raised from a verdict / advisory id. */
    Optional<SafetyIncident> findByVerdict(String verdictId);

    /** Incidents newest first, filtered by project and status (nulls = any). */
    List<SafetyIncident> list(String projectId, SafetyIncident.Status status, int limit);

    /** Halt state of a project (never null). */
    HaltState halt(String projectId);

    /** All currently halted projects. */
    List<HaltState> halted();

    /** Upserts a halt state. */
    void saveHalt(HaltState state, Actor actor);
}
