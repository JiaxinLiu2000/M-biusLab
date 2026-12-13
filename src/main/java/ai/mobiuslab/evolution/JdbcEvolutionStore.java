package ai.mobiuslab.evolution;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.audit.RevisionLog;
import ai.mobiuslab.safety.referee.Split;
import com.fasterxml.jackson.core.type.TypeReference;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** MySQL-backed {@link EvolutionStore}. */
@Repository
public class JdbcEvolutionStore implements EvolutionStore {

    private static final TypeReference<List<Edit>> EDITS = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, Double>> SCORES = new TypeReference<>() {
    };
    private static final TypeReference<List<String>> IDS = new TypeReference<>() {
    };
    private static final String RUN_COLS = "id, goal_id, project_id, agent_id, objective_id, lineage_id, status, "
            + "generation, baseline_genome_id, config, message, created_at, updated_at";
    /** Column lengths from V14__evolution.sql / V15__team_evolution.sql. */
    static final int ACTOR_MAX = 80;
    static final int NAME_MAX = 120;
    static final int MESSAGE_MAX = 1000;
    static final int REASON_MAX = 2000;

    private final JdbcClient jdbc;
    private final RevisionLog revisions;

    /** Spring constructor. */
    public JdbcEvolutionStore(JdbcClient jdbc, RevisionLog revisions) {
        this.jdbc = jdbc;
        this.revisions = revisions;
    }

    @Override
    public void insertObjective(Objective o, Actor actor) {
        jdbc.sql("""
                        INSERT INTO objective (id, goal_id, name, description, direction, weight, created_by, updated_by)
                        VALUES (:id, :g, :n, :d, :dir, :w, :a, :a)""")
                .param("id", o.id()).param("g", o.goalId()).param("n", truncate(o.name(), NAME_MAX))
                .param("d", o.description()).param("dir", o.direction().name()).param("w", o.weight())
                .param("a", by(actor))
                .update();
        revisions.record("objective", o.id(), "CREATE", actor, null, null, o);
    }

    @Override
    public List<Objective> objectives(String goalId) {
        return jdbc.sql("SELECT id, goal_id, name, description, direction, weight FROM objective "
                        + "WHERE goal_id = :g AND deleted = 0 ORDER BY created_at, id")
                .param("g", goalId)
                .query((rs, i) -> new Objective(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        Objective.Direction.valueOf(rs.getString(5)), rs.getDouble(6)))
                .list();
    }

    @Override
    public void insertRun(EvolutionStatus r, Actor actor) {
        jdbc.sql("""
                        INSERT INTO evolution_run (id, goal_id, project_id, agent_id, objective_id, lineage_id, status,
                            generation, config, baseline_genome_id, message, created_by, updated_by)
                        VALUES (:id, :g, :p, :ag, :o, :l, :s, :gen, :c, :b, :m, :a, :a)""")
                .param("id", r.runId()).param("g", r.goalId()).param("p", r.projectId()).param("ag", r.agentId())
                .param("o", r.objectiveId()).param("l", r.lineageId()).param("s", r.status().name())
                .param("gen", r.generation()).param("c", Json.write(r.config())).param("b", r.baselineGenomeId())
                .param("m", truncate(r.message(), MESSAGE_MAX)).param("a", by(actor))
                .update();
        revisions.record("evolution_run", r.runId(), "CREATE", actor, null, null, r);
    }

    @Override
    public void updateRun(EvolutionStatus r, Actor actor) {
        jdbc.sql("""
                        UPDATE evolution_run SET status = :s, generation = :gen, baseline_genome_id = :b, message = :m,
                            updated_by = :a, row_version = row_version + 1 WHERE id = :id""")
                .param("s", r.status().name()).param("gen", r.generation()).param("b", r.baselineGenomeId())
                .param("m", truncate(r.message(), MESSAGE_MAX)).param("a", by(actor)).param("id", r.runId())
                .update();
        revisions.record("evolution_run", r.runId(), "UPDATE", actor, r.message(), null, r);
    }

    @Override
    public Optional<EvolutionStatus> run(String runId) {
        return jdbc.sql("SELECT " + RUN_COLS + " FROM evolution_run WHERE id = :id AND deleted = 0")
                .param("id", runId).query(this::mapRun).optional();
    }

    @Override
    public Optional<EvolutionStatus> findRunning(String goalId, String agentId, String objectiveId) {
        return jdbc.sql("SELECT " + RUN_COLS + " FROM evolution_run WHERE goal_id = :g AND agent_id = :a "
                        + "AND objective_id = :o AND status = 'RUNNING' AND deleted = 0 ORDER BY created_at DESC LIMIT 1")
                .param("g", goalId).param("a", agentId).param("o", objectiveId).query(this::mapRun).optional();
    }

    @Override
    public List<EvolutionStatus> runs(String goalId) {
        return jdbc.sql("SELECT " + RUN_COLS + " FROM evolution_run WHERE goal_id = :g AND deleted = 0 ORDER BY created_at, id")
                .param("g", goalId).query(this::mapRun).list();
    }

    @Override
    public List<EvolutionStatus> running() {
        return jdbc.sql("SELECT " + RUN_COLS + " FROM evolution_run WHERE status = 'RUNNING' AND deleted = 0 "
                        + "ORDER BY created_at, id")
                .query(this::mapRun).list();
    }

    private EvolutionStatus mapRun(ResultSet rs, int i) throws SQLException {
        return new EvolutionStatus(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                rs.getString(6), RunStatus.valueOf(rs.getString(7)), rs.getInt(8), rs.getString(9),
                Json.read(rs.getString(10), EvolutionRequest.class), rs.getString(11), instant(rs.getTimestamp(12)),
                instant(rs.getTimestamp(13)));
    }

    @Override
    public void insertCandidate(EvolutionCandidate c, Actor actor) {
        jdbc.sql("""
                        INSERT INTO evolution_candidate (id, run_id, generation, parent_genome_id, candidate_genome_id,
                            edits, edit_budget, edits_hash, status, created_by, updated_by)
                        VALUES (:id, :r, :g, :p, :c, :e, :b, :h, :s, :a, :a)""")
                .param("id", c.id()).param("r", c.runId()).param("g", c.generation()).param("p", c.parentGenomeId())
                .param("c", c.candidateGenomeId()).param("e", Json.write(c.edits())).param("b", c.editBudget())
                .param("h", c.editsHash()).param("s", c.status().name()).param("a", by(actor))
                .update();
        revisions.record("evolution_candidate", c.id(), "CREATE", actor, null, null, c);
    }

    @Override
    public void updateCandidate(EvolutionCandidate c, Actor actor) {
        jdbc.sql("""
                        UPDATE evolution_candidate SET status = :s, candidate_genome_id = :c, updated_by = :a,
                            row_version = row_version + 1 WHERE id = :id""")
                .param("s", c.status().name()).param("c", c.candidateGenomeId()).param("a", by(actor))
                .param("id", c.id())
                .update();
        revisions.record("evolution_candidate", c.id(), "UPDATE", actor, c.status().name(), null, c);
    }

    @Override
    public List<EvolutionCandidate> candidates(String runId) {
        return jdbc.sql("""
                        SELECT id, run_id, generation, parent_genome_id, candidate_genome_id, edits, edit_budget,
                            edits_hash, status, created_at
                        FROM evolution_candidate WHERE run_id = :r AND deleted = 0 ORDER BY generation, created_at""")
                .param("r", runId)
                .query((rs, i) -> new EvolutionCandidate(rs.getString(1), rs.getString(2), rs.getInt(3),
                        rs.getString(4), rs.getString(5), Json.read(rs.getString(6), EDITS), rs.getInt(7),
                        rs.getString(8), CandidateStatus.valueOf(rs.getString(9)), instant(rs.getTimestamp(10))))
                .list();
    }

    @Override
    public List<EvolutionCandidate> candidatesForGoal(String goalId) {
        return jdbc.sql("""
                        SELECT c.id, c.run_id, c.generation, c.parent_genome_id, c.candidate_genome_id, c.edits,
                            c.edit_budget, c.edits_hash, c.status, c.created_at
                        FROM evolution_candidate c JOIN evolution_run r ON r.id = c.run_id
                        WHERE r.goal_id = :g AND c.deleted = 0 ORDER BY c.created_at""")
                .param("g", goalId)
                .query((rs, i) -> new EvolutionCandidate(rs.getString(1), rs.getString(2), rs.getInt(3),
                        rs.getString(4), rs.getString(5), Json.read(rs.getString(6), EDITS), rs.getInt(7),
                        rs.getString(8), CandidateStatus.valueOf(rs.getString(9)), instant(rs.getTimestamp(10))))
                .list();
    }

    @Override
    public void insertDecision(EvolutionDecision d) {
        jdbc.sql("""
                        INSERT INTO evolution_decision (id, candidate_id, goal_id, run_id, parent_score, candidate_score,
                            parent_by_category, candidate_by_category, cost_ratio, decision, reason, criteria_version,
                            advisory_id, created_at)
                        VALUES (:id, :c, :g, :r, :ps, :cs, :pc, :cc, :cr, :d, :re, :cv, :ad, :at)""")
                .param("id", d.id()).param("c", d.candidateId()).param("g", d.goalId()).param("r", d.runId())
                .param("ps", d.parentScore()).param("cs", d.candidateScore())
                .param("pc", Json.write(d.parentByCategory())).param("cc", Json.write(d.candidateByCategory()))
                .param("cr", d.costRatio()).param("d", d.decision().name()).param("re", truncate(d.reason(), REASON_MAX))
                .param("cv", truncate(d.criteriaVersion(), ACTOR_MAX)).param("ad", d.advisoryId())
                .param("at", Timestamp.from(d.createdAt()))
                .update();
    }

    @Override
    public List<EvolutionDecision> decisions(String goalId) {
        return jdbc.sql("""
                        SELECT id, candidate_id, goal_id, run_id, parent_score, candidate_score, parent_by_category,
                            candidate_by_category, cost_ratio, decision, reason, criteria_version, advisory_id, created_at
                        FROM evolution_decision WHERE goal_id = :g ORDER BY created_at DESC, id DESC""")
                .param("g", goalId)
                .query((rs, i) -> new EvolutionDecision(rs.getString(1), rs.getString(2), rs.getString(3),
                        rs.getString(4), rs.getDouble(5), rs.getDouble(6), scores(rs.getString(7)),
                        scores(rs.getString(8)), (Double) rs.getObject(9, Double.class),
                        EvolutionDecision.Verdict.valueOf(rs.getString(10)), rs.getString(11), rs.getString(12),
                        rs.getString(13), instant(rs.getTimestamp(14))))
                .list();
    }

    @Override
    public void saveFitness(String genomeId, String objectiveId, Split split, double score) {
        jdbc.sql("""
                        INSERT INTO objective_fitness (genome_id, objective_id, split, score)
                        VALUES (:g, :o, :s, :v) ON DUPLICATE KEY UPDATE score = VALUES(score)""")
                .param("g", genomeId).param("o", objectiveId).param("s", split.name()).param("v", score)
                .update();
    }

    @Override
    public Map<String, Double> fitness(String genomeId, Split split) {
        Map<String, Double> out = new LinkedHashMap<>();
        jdbc.sql("SELECT objective_id, score FROM objective_fitness WHERE genome_id = :g AND split = :s")
                .param("g", genomeId).param("s", split.name())
                .query((rs, i) -> out.put(rs.getString(1), rs.getDouble(2)))
                .list();
        return out;
    }

    @Override
    public Optional<HeldOutLedger> heldOut(String lineageId) {
        return jdbc.sql("""
                        SELECT lineage_id, goal_id, agent_id, checks, evaluations, extra_allowance, checked_genome_ids,
                            keeps_at_last_check, last_comparison, locked, check_decision_id, unlock_decision_id
                        FROM held_out_ledger WHERE lineage_id = :l AND deleted = 0""")
                .param("l", lineageId)
                .query((rs, i) -> new HeldOutLedger(rs.getString(1), rs.getString(2), rs.getString(3), rs.getInt(4),
                        rs.getInt(5), rs.getInt(6), Json.read(rs.getString(7), IDS), rs.getInt(8),
                        rs.getString(9) == null ? null : Json.read(rs.getString(9), FinalComparison.class),
                        rs.getBoolean(10), rs.getString(11), rs.getString(12)))
                .optional();
    }

    @Override
    public void saveHeldOut(HeldOutLedger l, Actor actor) {
        boolean exists = heldOut(l.lineageId()).isPresent();
        jdbc.sql("""
                        INSERT INTO held_out_ledger (lineage_id, goal_id, agent_id, checks, evaluations, extra_allowance,
                            checked_genome_ids, keeps_at_last_check, last_comparison, locked, check_decision_id,
                            unlock_decision_id, created_by, updated_by)
                        VALUES (:l, :g, :ag, :c, :e, :x, :ids, :k, :fc, :lk, :cd, :ud, :a, :a)
                        ON DUPLICATE KEY UPDATE checks = VALUES(checks), evaluations = VALUES(evaluations),
                            extra_allowance = VALUES(extra_allowance), checked_genome_ids = VALUES(checked_genome_ids),
                            keeps_at_last_check = VALUES(keeps_at_last_check),
                            last_comparison = VALUES(last_comparison), locked = VALUES(locked),
                            check_decision_id = VALUES(check_decision_id),
                            unlock_decision_id = VALUES(unlock_decision_id), updated_by = VALUES(updated_by),
                            row_version = row_version + 1, deleted = 0""")
                .param("l", l.lineageId()).param("g", l.goalId()).param("ag", l.agentId()).param("c", l.checks())
                .param("e", l.evaluations()).param("x", l.extraAllowance())
                .param("ids", Json.write(l.checkedGenomeIds())).param("k", l.keepsAtLastCheck())
                .param("fc", l.lastComparison() == null ? null : Json.write(l.lastComparison()))
                .param("lk", l.locked()).param("cd", l.checkDecisionId()).param("ud", l.unlockDecisionId())
                .param("a", by(actor))
                .update();
        revisions.record("held_out_ledger", l.lineageId(), exists ? "UPDATE" : "CREATE", actor, null, null, l);
    }

    private static Map<String, Double> scores(String json) {
        return json == null ? Map.of() : Json.read(json, SCORES);
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }

    /** Actor column value cut to {@code VARCHAR(80)}. */
    static String by(Actor actor) {
        return truncate(actor.asString(), ACTOR_MAX);
    }

    /** Cuts {@code s} to at most {@code max} characters (ending in "..." when cut); null stays null. */
    static String truncate(String s, int max) {
        if (s == null || s.length() <= max) {
            return s;
        }
        return max <= 3 ? s.substring(0, max) : s.substring(0, max - 3) + "...";
    }
}
