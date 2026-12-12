package ai.mobiuslab.evolution;

import ai.mobiuslab.common.Actor;

import java.util.List;
import java.util.Optional;

/** Persistence specific to team evolution (runs and decisions live in {@link EvolutionStore}). */
public interface TeamEvolutionStore {

    /** Team binding of a run. */
    record TeamRun(String runId, String teamId, String entryAgentId) {
    }

    /** Binds a run to its team and entry agent. */
    void insertTeamRun(TeamRun run, Actor actor);

    /** Team binding of a run, if it is a team run. */
    Optional<TeamRun> teamRun(String runId);

    /** Inserts a candidate. */
    void insertCandidate(TeamCandidate c, Actor actor);

    /** Updates status, candidate topology and master genome. */
    void updateCandidate(TeamCandidate c, Actor actor);

    /** Candidates of a run ordered by generation. */
    List<TeamCandidate> candidates(String runId);
}
