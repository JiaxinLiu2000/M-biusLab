package ai.mobiuslab.cluster;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.Ids;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.audit.RevisionLog;
import com.fasterxml.jackson.core.type.TypeReference;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** MySQL-backed {@link LabNodeStore}; registrations and status changes are recorded in the RevisionLog. */
@Repository
public class JdbcLabNodeStore implements LabNodeStore {

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };
    private static final TypeReference<List<Object>> LIST = new TypeReference<>() {
    };
    private static final String COLS = "id, hostname, kind, address, capabilities, hosted_devices, status, last_heartbeat_at, created_at";

    private final JdbcClient jdbc;
    private final RevisionLog revisions;

    /** Creates the store. */
    public JdbcLabNodeStore(JdbcClient jdbc, RevisionLog revisions) {
        this.jdbc = jdbc;
        this.revisions = revisions;
    }

    @Override
    public LabNode upsert(String hostname, NodeKind kind, String address, Map<String, Object> capabilities,
                          List<Object> hostedDevices, Instant now, Actor actor) {
        Optional<LabNode> before = byHostname(hostname);
        jdbc.sql("""
                        INSERT INTO lab_node (id, hostname, kind, address, capabilities, hosted_devices, status,
                          last_heartbeat_at, created_by, updated_by)
                        VALUES (:id, :host, :kind, :addr, :caps, :devs, 'ONLINE', :now, :actor, :actor)
                        ON DUPLICATE KEY UPDATE kind = VALUES(kind), address = COALESCE(VALUES(address), address),
                          capabilities = VALUES(capabilities), hosted_devices = VALUES(hosted_devices), status = 'ONLINE',
                          last_heartbeat_at = VALUES(last_heartbeat_at), updated_by = VALUES(updated_by),
                          row_version = row_version + 1, deleted = 0, deleted_at = NULL, deleted_by = NULL""")
                .param("id", Ids.newId("node")).param("host", hostname).param("kind", kind.name()).param("addr", address)
                .param("caps", Json.write(capabilities == null ? Map.of() : capabilities))
                .param("devs", Json.write(hostedDevices == null ? List.of() : hostedDevices))
                .param("now", Timestamp.from(now)).param("actor", actor.asString())
                .update();
        LabNode after = byHostname(hostname).orElseThrow();
        if (before.isEmpty() || !same(before.get(), after)) {
            revisions.record("lab_node", after.id(), before.isPresent() ? "UPDATE" : "INSERT", actor, "register",
                    before.orElse(null), after);
        }
        return after;
    }

    @Override
    public Optional<LabNode> find(String id) {
        return jdbc.sql("SELECT " + COLS + " FROM lab_node WHERE id = :id AND deleted = 0").param("id", id)
                .query(JdbcLabNodeStore::row).optional();
    }

    @Override
    public List<LabNode> list() {
        return jdbc.sql("SELECT " + COLS + " FROM lab_node WHERE deleted = 0 ORDER BY hostname").query(JdbcLabNodeStore::row).list();
    }

    @Override
    public boolean heartbeat(String id, Instant now, Actor actor) {
        Optional<LabNode> before = find(id);
        if (before.isEmpty()) {
            return false;
        }
        jdbc.sql("""
                        UPDATE lab_node SET last_heartbeat_at = :now, status = 'ONLINE', updated_by = :actor,
                          row_version = row_version + 1 WHERE id = :id AND deleted = 0""")
                .param("now", Timestamp.from(now)).param("actor", actor.asString()).param("id", id).update();
        if (before.get().status() != NodeStatus.ONLINE) {
            revisions.record("lab_node", id, "STATUS", actor, "heartbeat", Map.of("status", before.get().status().name()),
                    Map.of("status", NodeStatus.ONLINE.name()));
        }
        return true;
    }

    @Override
    public List<LabNode> markOffline(Instant cutoff, Actor actor) {
        List<LabNode> stale = jdbc.sql("SELECT " + COLS + " FROM lab_node WHERE deleted = 0 AND status = 'ONLINE' "
                        + "AND (last_heartbeat_at IS NULL OR last_heartbeat_at < :cutoff)")
                .param("cutoff", Timestamp.from(cutoff)).query(JdbcLabNodeStore::row).list();
        List<LabNode> changed = new ArrayList<>();
        for (LabNode n : stale) {
            int updated = jdbc.sql("""
                            UPDATE lab_node SET status = 'OFFLINE', updated_by = :actor, row_version = row_version + 1
                            WHERE id = :id AND status = 'ONLINE' AND (last_heartbeat_at IS NULL OR last_heartbeat_at < :cutoff)""")
                    .param("actor", actor.asString()).param("id", n.id()).param("cutoff", Timestamp.from(cutoff)).update();
            if (updated == 1) {
                revisions.record("lab_node", n.id(), "STATUS", actor, "heartbeat timeout", Map.of("status", "ONLINE"),
                        Map.of("status", "OFFLINE"));
                changed.add(n);
            }
        }
        return changed;
    }

    private Optional<LabNode> byHostname(String hostname) {
        return jdbc.sql("SELECT " + COLS + " FROM lab_node WHERE hostname = :h").param("h", hostname)
                .query(JdbcLabNodeStore::row).optional();
    }

    private static boolean same(LabNode a, LabNode b) {
        return a.kind() == b.kind() && a.status() == b.status() && java.util.Objects.equals(a.address(), b.address())
                && Json.write(a.capabilities()).equals(Json.write(b.capabilities()))
                && Json.write(a.hostedDevices()).equals(Json.write(b.hostedDevices()));
    }

    private static LabNode row(ResultSet rs, int i) throws SQLException {
        String caps = rs.getString(5);
        String devs = rs.getString(6);
        Timestamp hb = rs.getTimestamp(8);
        return new LabNode(rs.getString(1), rs.getString(2), NodeKind.valueOf(rs.getString(3)), rs.getString(4),
                caps == null ? Map.of() : Json.read(caps, MAP), devs == null ? List.of() : Json.read(devs, LIST),
                NodeStatus.valueOf(rs.getString(7)), hb == null ? null : hb.toInstant(), rs.getTimestamp(9).toInstant(),
                false);
    }
}
