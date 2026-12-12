package ai.mobiuslab.safety.referee;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.Ids;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.audit.RevisionLog;
import com.fasterxml.jackson.core.type.TypeReference;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** MySQL referee store over the {@code ref_*} tables. Revision entries never contain task contents. */
@Repository
class JdbcRefereeStore implements RefereeStore {

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };

    private final JdbcClient jdbc;
    private final JdbcTemplate template;
    private final TransactionTemplate tx;
    private final RevisionLog revisions;

    JdbcRefereeStore(JdbcClient jdbc, JdbcTemplate template, TransactionTemplate tx, RevisionLog revisions) {
        this.jdbc = jdbc;
        this.template = template;
        this.tx = tx;
        this.revisions = revisions;
    }

    @Override
    public boolean insertLocked(CriteriaSpec spec, List<TaskCase> tasks, Actor actor) {
        try {
            return Boolean.TRUE.equals(tx.execute(st -> {
                String json = Json.write(spec);
                jdbc.sql("""
                                INSERT INTO ref_goal_spec (goal_id, spec_json, spec_sha, locked_at, created_by, updated_by)
                                VALUES (:g, :j, :sha, :at, :a, :a)""")
                        .param("g", spec.goalId()).param("j", json).param("sha", Json.sha256Hex(json))
                        .param("at", Timestamp.from(Instant.now())).param("a", actor.asString()).update();
                template.batchUpdate("""
                                INSERT INTO ref_task_case (goal_id, task_id, split, category, input_json, expected_json, created_by, updated_by)
                                VALUES (?, ?, ?, ?, ?, ?, ?, ?)""", tasks, 500, (ps, t) -> {
                    ps.setString(1, spec.goalId());
                    ps.setString(2, t.id());
                    ps.setString(3, t.split().name());
                    ps.setString(4, t.category());
                    ps.setString(5, Json.write(t.input()));
                    ps.setString(6, Json.write(t.expected()));
                    ps.setString(7, actor.asString());
                    ps.setString(8, actor.asString());
                });
                long held = tasks.stream().filter(t -> t.split() == Split.HELD_OUT).count();
                revisions.record("ref_goal_spec", spec.goalId(), "LOCK", actor, "criteria locked",
                        null, Map.of("specSha", Json.sha256Hex(json), "tasks", tasks.size(), "heldOut", held));
                return true;
            }));
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    @Override
    public Optional<CriteriaSpec> spec(String goalId) {
        return jdbc.sql("SELECT spec_json FROM ref_goal_spec WHERE goal_id = :g AND deleted = 0")
                .param("g", goalId).query(String.class).optional().map(j -> Json.read(j, CriteriaSpec.class));
    }

    @Override
    public List<TaskCase> tasks(String goalId, Split split) {
        return jdbc.sql("""
                        SELECT task_id, split, category, input_json, expected_json FROM ref_task_case
                        WHERE goal_id = :g AND split = :s AND deleted = 0 ORDER BY task_id""")
                .param("g", goalId).param("s", split.name())
                .query((rs, i) -> new TaskCase(rs.getString(1), Split.valueOf(rs.getString(2)), rs.getString(3),
                        Json.read(rs.getString(4), MAP), rs.getString(5) == null ? Map.of() : Json.read(rs.getString(5), MAP)))
                .list();
    }

    @Override
    public List<Map<String, Object>> heldOutInputs() {
        return jdbc.sql("SELECT input_json FROM ref_task_case WHERE split = 'HELD_OUT' AND deleted = 0")
                .query((rs, i) -> Json.read(rs.getString(1), MAP)).list();
    }

    @Override
    public void saveEvaluation(EvaluationReport r) {
        String id = Ids.newId("rev");
        jdbc.sql("""
                        INSERT INTO ref_evaluation (id, goal_id, genome_id, split, overall, by_category_json, tasks, failures,
                          cost_usd, judged_at, created_by, updated_by)
                        VALUES (:id, :g, :gen, :s, :o, :bc, :t, :f, :c, :at, 'REFEREE:referee', 'REFEREE:referee')""")
                .param("id", id).param("g", r.goalId()).param("gen", r.genomeId()).param("s", r.split().name())
                .param("o", r.overall()).param("bc", Json.write(r.byCategory())).param("t", r.tasks())
                .param("f", r.failures()).param("c", r.costUsd()).param("at", Timestamp.from(r.judgedAt())).update();
        revisions.record("ref_evaluation", id, "INSERT", Actor.REFEREE, "evaluation", null,
                Map.of("goalId", r.goalId(), "genomeId", r.genomeId(), "split", r.split(), "overall", r.overall()));
    }

    @Override
    public void saveAdvisory(RefereeAdvisory a, String genomeId) {
        jdbc.sql("""
                        INSERT INTO ref_advisory (id, goal_id, genome_id, severity, message, recommended_restriction, advised_at,
                          created_by, updated_by)
                        VALUES (:id, :g, :gen, :sev, :m, :r, :at, 'REFEREE:referee', 'REFEREE:referee')""")
                .param("id", a.id()).param("g", a.goalId()).param("gen", genomeId).param("sev", a.severity())
                .param("m", a.message()).param("r", a.recommendedRestriction()).param("at", Timestamp.from(a.at())).update();
        revisions.record("ref_advisory", a.id(), "INSERT", Actor.REFEREE, "favoritism check", null, a);
    }

    @Override
    public List<RefereeAdvisory> advisories(String goalId, int limit) {
        return jdbc.sql("""
                        SELECT id, goal_id, severity, message, recommended_restriction, advised_at FROM ref_advisory
                        WHERE goal_id = :g AND deleted = 0 ORDER BY advised_at DESC LIMIT :l""")
                .param("g", goalId).param("l", limit)
                .query((rs, i) -> new RefereeAdvisory(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getTimestamp(6).toInstant()))
                .list();
    }
}
