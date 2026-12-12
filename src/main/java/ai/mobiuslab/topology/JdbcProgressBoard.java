package ai.mobiuslab.topology;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.audit.RevisionLog;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.LinkedHashMap;
import java.util.Map;

/** topology_progress upsert store; every write is audited. */
@Repository
public class JdbcProgressBoard implements ProgressBoard {

    private final JdbcClient jdbc;
    private final RevisionLog revisions;

    /** Creates the board. */
    public JdbcProgressBoard(JdbcClient jdbc, RevisionLog revisions) {
        this.jdbc = jdbc;
        this.revisions = revisions;
    }

    @Override
    public void put(String teamId, String key, Object value, Actor actor) {
        jdbc.sql("""
                        INSERT INTO topology_progress (team_id, entry_key, entry_value, created_by, updated_by)
                        VALUES (:team, :key, :value, :actor, :actor)
                        ON DUPLICATE KEY UPDATE entry_value = VALUES(entry_value), updated_by = VALUES(updated_by),
                            row_version = row_version + 1, deleted = 0""")
                .param("team", teamId)
                .param("key", key)
                .param("value", Json.write(value))
                .param("actor", actor.asString())
                .update();
        revisions.record("topology_progress", teamId + "/" + key, "UPSERT", actor, "progress", null, value);
    }

    @Override
    public Map<String, Object> all(String teamId) {
        Map<String, Object> out = new LinkedHashMap<>();
        jdbc.sql("SELECT entry_key, entry_value FROM topology_progress WHERE team_id = :team AND deleted = 0 ORDER BY entry_key")
                .param("team", teamId)
                .query(rs -> {
                    out.put(rs.getString(1), Json.read(rs.getString(2), Object.class));
                });
        return out;
    }
}
