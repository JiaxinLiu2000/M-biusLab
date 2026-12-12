package ai.mobiuslab.people;

import ai.mobiuslab.common.Actor;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Persistence of researchers and of the current PERSON memory note per (researcher, agent). */
public interface ResearcherStore {

    /** Researcher by id (not deleted). */
    Optional<Researcher> find(String id);

    /** All researchers ordered by display name. */
    List<Researcher> list();

    /** Inserts or updates a researcher (idempotent by id) and returns the stored row. */
    Researcher save(Researcher researcher, Actor actor);

    /** Updates last_seen_at without touching audit columns. */
    void touch(String id, Instant at);

    /** Id of the current PERSON note the agent keeps about the researcher. */
    Optional<String> personNote(String researcherId, String agentId);

    /** Points (researcher, agent) at a new PERSON note. */
    void setPersonNote(String researcherId, String agentId, String noteId, Actor actor);
}
