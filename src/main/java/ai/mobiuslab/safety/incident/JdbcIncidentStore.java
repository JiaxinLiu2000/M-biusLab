package ai.mobiuslab.safety.incident;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.audit.RevisionLog;
import com.fasterxml.jackson.core.type.TypeReference;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

/** MySQL-backed {@link IncidentStore}; every write is recorded in the RevisionLog. */
@Repository
public class JdbcIncidentStore implements IncidentStore {

    private static final String COLS = "id, project_id, agent_id, severity, status, verdict_id, rule_ids, message, "
            + "recommended_action, resolution, created_by, created_at, updated_at";
    private static final String HALT_COLS = "project_id, halted, incident_id, reason, halted_by, stopped_runs, decision_id, halted_at";

    private final JdbcClient jdbc;
    private final RevisionLog revisions;

    public JdbcIncidentStore(JdbcClient jdbc, RevisionLog revisions) {
        this.jdbc = jdbc;
        this.revisions = revisions;
    }

    /** {@inheritDoc} */
    @Override
    public SafetyIncident insert(SafetyIncident i, Actor actor) {
        try {
            jdbc.sql("""
                            INSERT INTO safety_incident (id, project_id, agent_id, severity, status, verdict_id, rule_ids,
                              message, recommended_action, resolution, created_by, updated_by)
                            VALUES (:id, :p, :a, :sev, :st, :v, :rules, :msg, :act, :res, :by, :by)""")
                    .param("id", i.id()).param("p", i.projectId()).param("a", i.agentId())
                    .param("sev", i.severity().name()).param("st", i.status().name()).param("v", i.verdictId())
                    .param("rules", Json.write(i.ruleIds())).param("msg", cut(i.message(), 2000))
                    .param("act", cut(i.recommendedAction(), 1000)).param("res", cut(i.resolution(), 1000))
                    .param("by", actor.asString())
                    .update();
        } catch (DuplicateKeyException e) {
            return (i.verdictId() == null ? Optional.<SafetyIncident>empty() : findByVerdict(i.verdictId()))
                    .or(() -> find(i.id())).orElse(i);
        }
        revisions.record("safety_incident", i.id(), "INSERT", actor, "incident " + i.severity(), null, i);
        return find(i.id()).orElse(i);
    }

    /** {@inheritDoc} */
    @Override
    public SafetyIncident update(SafetyIncident i, Actor actor) {
        SafetyIncident before = find(i.id()).orElse(null);
        jdbc.sql("""
                        UPDATE safety_incident SET status = :st, resolution = :res, updated_by = :by,
                          row_version = row_version + 1 WHERE id = :id AND deleted = 0""")
                .param("st", i.status().name()).param("res", cut(i.resolution(), 1000)).param("by", actor.asString())
                .param("id", i.id()).update();
        revisions.record("safety_incident", i.id(), "UPDATE", actor, "incident " + i.status(), before, i);
        return find(i.id()).orElse(i);
    }

    /** {@inheritDoc} */
    @Override
    public Optional<SafetyIncident> find(String id) {
        return jdbc.sql("SELECT " + COLS + " FROM safety_incident WHERE id = :id AND deleted = 0")
                .param("id", id).query(this::map).optional();
    }

    /** {@inheritDoc} */
    @Override
    public Optional<SafetyIncident> findByVerdict(String verdictId) {
        return jdbc.sql("SELECT " + COLS + " FROM safety_incident WHERE verdict_id = :v AND deleted = 0")
                .param("v", verdictId).query(this::map).optional();
    }

    /** {@inheritDoc} */
    @Override
    public List<SafetyIncident> list(String projectId, SafetyIncident.Status status, int limit) {
        return jdbc.sql("SELECT " + COLS + " FROM safety_incident WHERE deleted = 0"
                        + " AND (:p IS NULL OR project_id = :p) AND (:st IS NULL OR status = :st)"
                        + " ORDER BY created_at DESC, id DESC LIMIT :lim")
                .param("p", projectId).param("st", status == null ? null : status.name()).param("lim", limit)
                .query(this::map).list();
    }

    /** {@inheritDoc} */
    @Override
    public HaltState halt(String projectId) {
        return jdbc.sql("SELECT " + HALT_COLS + " FROM project_halt WHERE project_id = :p AND deleted = 0")
                .param("p", projectId).query(this::mapHalt).optional().orElse(HaltState.running(projectId));
    }

    /** {@inheritDoc} */
    @Override
    public List<HaltState> halted() {
        return jdbc.sql("SELECT " + HALT_COLS + " FROM project_halt WHERE halted = 1 AND deleted = 0")
                .query(this::mapHalt).list();
    }

    /** {@inheritDoc} */
    @Override
    public void saveHalt(HaltState s, Actor actor) {
        HaltState before = halt(s.projectId());
        jdbc.sql("""
                        INSERT INTO project_halt (project_id, halted, incident_id, reason, halted_by, stopped_runs,
                          decision_id, halted_at, created_by, updated_by)
                        VALUES (:p, :h, :inc, :reason, :hb, :runs, :dec, :at, :by, :by)
                        ON DUPLICATE KEY UPDATE halted = VALUES(halted), incident_id = VALUES(incident_id),
                          reason = VALUES(reason), halted_by = VALUES(halted_by), stopped_runs = VALUES(stopped_runs),
                          decision_id = VALUES(decision_id), halted_at = VALUES(halted_at), updated_by = VALUES(updated_by),
                          row_version = row_version + 1""")
                .param("p", s.projectId()).param("h", s.halted()).param("inc", s.incidentId())
                .param("reason", cut(s.reason(), 2000)).param("hb", s.haltedBy()).param("runs", Json.write(s.stoppedRuns()))
                .param("dec", s.decisionId()).param("at", s.haltedAt() == null ? null : Timestamp.from(s.haltedAt()))
                .param("by", actor.asString())
                .update();
        revisions.record("project_halt", s.projectId(), s.halted() ? "HALT" : "RESUME", actor,
                s.halted() ? "project halted" : "project resumed", before, s);
    }

    private SafetyIncident map(ResultSet rs, int n) throws SQLException {
        return new SafetyIncident(rs.getString("id"), rs.getString("project_id"), rs.getString("agent_id"),
                SafetyIncident.Severity.valueOf(rs.getString("severity")), SafetyIncident.Status.valueOf(rs.getString("status")),
                rs.getString("verdict_id"), Json.read(rs.getString("rule_ids"), new TypeReference<List<String>>() { }),
                rs.getString("message"), rs.getString("recommended_action"), rs.getString("resolution"),
                rs.getString("created_by"), rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant());
    }

    private HaltState mapHalt(ResultSet rs, int n) throws SQLException {
        Timestamp at = rs.getTimestamp("halted_at");
        return new HaltState(rs.getString("project_id"), rs.getBoolean("halted"), rs.getString("incident_id"),
                rs.getString("reason"), rs.getString("halted_by"),
                Json.read(rs.getString("stopped_runs"), new TypeReference<List<String>>() { }), rs.getString("decision_id"),
                at == null ? null : at.toInstant());
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
