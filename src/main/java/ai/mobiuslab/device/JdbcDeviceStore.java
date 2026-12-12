package ai.mobiuslab.device;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.audit.RevisionLog;
import com.fasterxml.jackson.core.type.TypeReference;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** MySQL-backed {@link DeviceStore}; every mutation of devices and grants is recorded in the RevisionLog. */
@Repository
public class JdbcDeviceStore implements DeviceStore {

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };
    private static final String GRANT_COLS = "id, device_id, agent_id, scope, status, reason, decision_id, expires_at, created_at";

    private final JdbcClient jdbc;
    private final RevisionLog revisions;

    /** Creates the store. */
    public JdbcDeviceStore(JdbcClient jdbc, RevisionLog revisions) {
        this.jdbc = jdbc;
        this.revisions = revisions;
    }

    @Override
    public DeviceRow saveDevice(DeviceSpec spec, String status, String iconId, Actor actor) {
        Optional<DeviceRow> before = findDevice(spec.id());
        jdbc.sql("""
                        INSERT INTO device (id, kind, name, driver, spec, status, icon_id, created_by, updated_by)
                        VALUES (:id, :kind, :name, :driver, :spec, :status, :icon, :actor, :actor)
                        ON DUPLICATE KEY UPDATE kind = VALUES(kind), name = VALUES(name), driver = VALUES(driver),
                          spec = VALUES(spec), status = VALUES(status), icon_id = COALESCE(VALUES(icon_id), icon_id),
                          updated_by = VALUES(updated_by), row_version = row_version + 1,
                          deleted = 0, deleted_at = NULL, deleted_by = NULL""")
                .param("id", spec.id()).param("kind", spec.kind()).param("name", spec.name())
                .param("driver", spec.driver()).param("spec", Json.write(spec)).param("status", status)
                .param("icon", iconId).param("actor", actor.asString())
                .update();
        DeviceRow after = findDevice(spec.id()).orElseThrow();
        revisions.record("device", spec.id(), before.isPresent() ? "UPDATE" : "INSERT", actor, null,
                before.orElse(null), after);
        return after;
    }

    @Override
    public void updateDevice(String deviceId, String status, String iconId, Actor actor) {
        int n = jdbc.sql("""
                        UPDATE device SET status = :status, icon_id = COALESCE(:icon, icon_id), updated_by = :actor,
                          row_version = row_version + 1 WHERE id = :id AND deleted = 0""")
                .param("status", status).param("icon", iconId).param("actor", actor.asString()).param("id", deviceId)
                .update();
        if (n > 0) {
            revisions.record("device", deviceId, "STATUS", actor, status, null, Map.of("status", status));
        }
    }

    @Override
    public Optional<DeviceRow> findDevice(String deviceId) {
        return jdbc.sql("SELECT spec, status, icon_id FROM device WHERE id = :id AND deleted = 0")
                .param("id", deviceId).query(this::device).optional();
    }

    @Override
    public List<DeviceRow> listDevices() {
        return jdbc.sql("SELECT spec, status, icon_id FROM device WHERE deleted = 0 ORDER BY id").query(this::device).list();
    }

    @Override
    public boolean insertGrant(DeviceGrant g, Actor actor) {
        int n = jdbc.sql("""
                        INSERT IGNORE INTO device_grant (id, device_id, agent_id, scope, status, reason, decision_id,
                          expires_at, created_by, updated_by)
                        VALUES (:id, :dev, :agent, :scope, :status, :reason, :decision, :exp, :actor, :actor)""")
                .param("id", g.id()).param("dev", g.deviceId()).param("agent", g.agentId())
                .param("scope", g.scope().name()).param("status", g.status().name()).param("reason", trim(g.reason()))
                .param("decision", g.decisionId()).param("exp", ts(g.expiresAt())).param("actor", actor.asString())
                .update();
        if (n > 0) {
            revisions.record("device_grant", g.id(), "INSERT", actor, g.reason(), null, g);
        }
        return n > 0;
    }

    @Override
    public Optional<DeviceGrant> findGrant(String grantId) {
        return jdbc.sql("SELECT " + GRANT_COLS + " FROM device_grant WHERE id = :id AND deleted = 0")
                .param("id", grantId).query(this::grant).optional();
    }

    @Override
    public Optional<DeviceGrant> findOpenGrant(String deviceId, String agentId) {
        return jdbc.sql("SELECT " + GRANT_COLS + " FROM device_grant WHERE open_key = :k")
                .param("k", deviceId + "|" + agentId).query(this::grant).optional();
    }

    @Override
    public List<DeviceGrant> grantsByStatus(DeviceGrant.Status status) {
        return jdbc.sql("SELECT " + GRANT_COLS + " FROM device_grant WHERE status = :s AND deleted = 0 ORDER BY created_at")
                .param("s", status.name()).query(this::grant).list();
    }

    @Override
    public void setDecision(String grantId, String decisionId) {
        jdbc.sql("UPDATE device_grant SET decision_id = :d, row_version = row_version + 1 WHERE id = :id")
                .param("d", decisionId).param("id", grantId).update();
        revisions.record("device_grant", grantId, "DECISION", Actor.SYSTEM, decisionId, null, Map.of("decisionId", decisionId));
    }

    @Override
    public boolean transition(String grantId, DeviceGrant.Status from, DeviceGrant.Status to, String reason,
                              Instant expiresAt, Actor actor) {
        int n = jdbc.sql("""
                        UPDATE device_grant SET status = :to, reason = COALESCE(:reason, reason), expires_at = :exp,
                          updated_by = :actor, row_version = row_version + 1
                        WHERE id = :id AND status = :from AND deleted = 0""")
                .param("to", to.name()).param("reason", trim(reason)).param("exp", ts(expiresAt))
                .param("actor", actor.asString()).param("id", grantId).param("from", from.name())
                .update();
        if (n > 0) {
            revisions.record("device_grant", grantId, to.name(), actor, reason, Map.of("status", from.name()),
                    Map.of("status", to.name()));
        }
        return n > 0;
    }

    @Override
    public boolean insertCommand(DeviceCommand c) {
        return jdbc.sql("""
                        INSERT IGNORE INTO device_command (command_id, device_id, agent_id, command, args, status, created_at)
                        VALUES (:cid, :dev, :agent, :cmd, :args, 'RUNNING', :at)""")
                .param("cid", c.commandId()).param("dev", c.deviceId()).param("agent", c.agentId())
                .param("cmd", c.command()).param("args", Json.write(c.args())).param("at", ts(c.createdAt()))
                .update() > 0;
    }

    @Override
    public void finishCommand(String commandId, String status, Map<String, Object> result, String error, long durationMs) {
        jdbc.sql("""
                        UPDATE device_command SET status = :s, result = :r, error = :e, duration_ms = :d, finished_at = :at
                        WHERE command_id = :cid""")
                .param("s", status).param("r", result == null ? null : Json.write(result)).param("e", trim(error))
                .param("d", durationMs).param("at", ts(Instant.now())).param("cid", commandId)
                .update();
    }

    @Override
    public Optional<DeviceCommand> findCommand(String commandId) {
        return jdbc.sql("SELECT * FROM device_command WHERE command_id = :cid").param("cid", commandId)
                .query(this::command).optional();
    }

    @Override
    public List<DeviceCommand> commands(String deviceId, long cursor, int limit) {
        return jdbc.sql("""
                        SELECT * FROM device_command WHERE device_id = :dev AND (:cur = 0 OR id < :cur)
                        ORDER BY id DESC LIMIT :lim""")
                .param("dev", deviceId).param("cur", cursor).param("lim", limit).query(this::command).list();
    }

    private DeviceRow device(ResultSet rs, int i) throws SQLException {
        return new DeviceRow(Json.read(rs.getString(1), DeviceSpec.class), rs.getString(2), rs.getString(3));
    }

    private DeviceGrant grant(ResultSet rs, int i) throws SQLException {
        return new DeviceGrant(rs.getString(1), rs.getString(2), rs.getString(3),
                DeviceGrant.Scope.valueOf(rs.getString(4)), DeviceGrant.Status.valueOf(rs.getString(5)),
                rs.getString(6), rs.getString(7), inst(rs.getTimestamp(8)), inst(rs.getTimestamp(9)));
    }

    private DeviceCommand command(ResultSet rs, int i) throws SQLException {
        String args = rs.getString("args");
        String result = rs.getString("result");
        return new DeviceCommand(rs.getLong("id"), rs.getString("command_id"), rs.getString("device_id"),
                rs.getString("agent_id"), rs.getString("command"), args == null ? Map.of() : Json.read(args, MAP),
                rs.getString("status"), result == null ? null : Json.read(result, MAP), rs.getString("error"),
                rs.getLong("duration_ms"), inst(rs.getTimestamp("created_at")), inst(rs.getTimestamp("finished_at")));
    }

    private static Timestamp ts(Instant i) {
        return i == null ? null : Timestamp.from(i);
    }

    private static Instant inst(Timestamp t) {
        return t == null ? null : t.toInstant();
    }

    private static String trim(String s) {
        return s == null || s.length() <= 1000 ? s : s.substring(0, 1000);
    }
}
