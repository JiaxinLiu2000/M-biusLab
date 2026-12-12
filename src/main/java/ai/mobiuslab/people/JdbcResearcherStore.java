package ai.mobiuslab.people;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.audit.RevisionLog;
import com.fasterxml.jackson.core.type.TypeReference;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** MySQL-backed {@link ResearcherStore}; researcher mutations are recorded in the RevisionLog. */
@Repository
public class JdbcResearcherStore implements ResearcherStore {

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };
    private static final String COLS = "id, display_name, role, description, preferences, last_seen_at, created_at";

    private final JdbcClient jdbc;
    private final RevisionLog revisions;

    /** Creates the store. */
    public JdbcResearcherStore(JdbcClient jdbc, RevisionLog revisions) {
        this.jdbc = jdbc;
        this.revisions = revisions;
    }

    @Override
    public Optional<Researcher> find(String id) {
        return jdbc.sql("SELECT " + COLS + " FROM researcher WHERE id = :id AND deleted = 0")
                .param("id", id).query(JdbcResearcherStore::row).optional();
    }

    @Override
    public List<Researcher> list() {
        return jdbc.sql("SELECT " + COLS + " FROM researcher WHERE deleted = 0 ORDER BY display_name, id")
                .query(JdbcResearcherStore::row).list();
    }

    @Override
    public Researcher save(Researcher r, Actor actor) {
        Optional<Researcher> before = find(r.id());
        jdbc.sql("""
                        INSERT INTO researcher (id, display_name, role, description, preferences, created_by, updated_by)
                        VALUES (:id, :name, :role, :descr, :prefs, :actor, :actor)
                        ON DUPLICATE KEY UPDATE display_name = VALUES(display_name), role = VALUES(role),
                          description = VALUES(description), preferences = VALUES(preferences),
                          updated_by = VALUES(updated_by), row_version = row_version + 1,
                          deleted = 0, deleted_at = NULL, deleted_by = NULL""")
                .param("id", r.id()).param("name", r.displayName()).param("role", r.role())
                .param("descr", r.description()).param("prefs", Json.write(r.preferences() == null ? Map.of() : r.preferences()))
                .param("actor", actor.asString())
                .update();
        Researcher after = find(r.id()).orElseThrow();
        revisions.record("researcher", r.id(), before.isPresent() ? "UPDATE" : "INSERT", actor, null,
                before.orElse(null), after);
        return after;
    }

    @Override
    public void touch(String id, Instant at) {
        jdbc.sql("UPDATE researcher SET last_seen_at = :at, updated_at = updated_at WHERE id = :id")
                .param("at", Timestamp.from(at)).param("id", id).update();
    }

    @Override
    public Optional<String> personNote(String researcherId, String agentId) {
        return jdbc.sql("SELECT note_id FROM researcher_memory WHERE researcher_id = :rid AND agent_id = :aid")
                .param("rid", researcherId).param("aid", agentId).query(String.class).optional();
    }

    @Override
    public void setPersonNote(String researcherId, String agentId, String noteId, Actor actor) {
        String before = personNote(researcherId, agentId).orElse(null);
        jdbc.sql("""
                        INSERT INTO researcher_memory (researcher_id, agent_id, note_id, created_by, updated_by)
                        VALUES (:rid, :aid, :note, :actor, :actor)
                        ON DUPLICATE KEY UPDATE note_id = VALUES(note_id), updated_by = VALUES(updated_by),
                          row_version = row_version + 1""")
                .param("rid", researcherId).param("aid", agentId).param("note", noteId).param("actor", actor.asString())
                .update();
        revisions.record("researcher_memory", researcherId + "/" + agentId, before == null ? "INSERT" : "UPDATE", actor,
                "person note", before == null ? null : Map.of("noteId", before), Map.of("noteId", noteId));
    }

    private static Researcher row(ResultSet rs, int i) throws SQLException {
        String prefs = rs.getString(5);
        Timestamp seen = rs.getTimestamp(6);
        return new Researcher(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                prefs == null ? Map.of() : Json.read(prefs, MAP), seen == null ? null : seen.toInstant(),
                rs.getTimestamp(7).toInstant());
    }
}
