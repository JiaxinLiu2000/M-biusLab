package ai.mobiuslab.evolution;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.safety.referee.Split;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Persistence for objectives, runs, candidates, decisions and per-objective fitness. */
public interface EvolutionStore {

    /** Inserts an objective. */
    void insertObjective(Objective o, Actor actor);

    /** Non-deleted objectives of a goal in creation order. */
    List<Objective> objectives(String goalId);

    /** Inserts a run. */
    void insertRun(EvolutionStatus run, Actor actor);

    /** Updates status, generation, baseline and message. */
    void updateRun(EvolutionStatus run, Actor actor);

    /** Run by id. */
    Optional<EvolutionStatus> run(String runId);

    /** RUNNING run for the key, if any. */
    Optional<EvolutionStatus> findRunning(String goalId, String agentId, String objectiveId);

    /** All runs of a goal, oldest first. */
    List<EvolutionStatus> runs(String goalId);

    /** All RUNNING runs (individual and team), oldest first; used for restart recovery. */
    List<EvolutionStatus> running();

    /** Inserts a candidate. */
    void insertCandidate(EvolutionCandidate c, Actor actor);

    /** Updates candidate status and genome id. */
    void updateCandidate(EvolutionCandidate c, Actor actor);

    /** Candidates of a run ordered by generation. */
    List<EvolutionCandidate> candidates(String runId);

    /** Candidates of every run of a goal, oldest first; the lineage's memory of what has already been tried. */
    List<EvolutionCandidate> candidatesForGoal(String goalId);

    /** Inserts a decision. */
    void insertDecision(EvolutionDecision d);

    /** Decisions of a goal, newest first. */
    List<EvolutionDecision> decisions(String goalId);

    /** Upserts a fitness score. */
    void saveFitness(String genomeId, String objectiveId, Split split, double score);

    /** Fitness by objective id for one genome and split. */
    Map<String, Double> fitness(String genomeId, Split split);

    /** Held-out ledger of a lineage, if it was ever checked. */
    Optional<HeldOutLedger> heldOut(String lineageId);

    /** Upserts a held-out ledger. */
    void saveHeldOut(HeldOutLedger ledger, Actor actor);
}
