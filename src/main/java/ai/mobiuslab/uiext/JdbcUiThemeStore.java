package ai.mobiuslab.uiext;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.common.audit.RevisionLog;
import com.fasterxml.jackson.core.type.TypeReference;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** MySQL-backed {@link UiThemeStore}; version allocation is serialized in-process and guarded by a unique key. */
@Repository
public class JdbcUiThemeStore implements UiThemeStore {

    private static final String COLS = "id, kind, version, project_id, content_json, status, reason, reasons_json,"
            + " screenshot_path, requested_by, created_at";

    private final JdbcClient jdbc;
    private final RevisionLog revisions;
    private final Object versionLock = new Object();

    /** Creates the store. */
    public JdbcUiThemeStore(JdbcClient jdbc, RevisionLog revisions) {
        this.jdbc = jdbc;
        this.revisions = revisions;
    }

    @Override
    @Transactional
    public UiDocument insert(UiDocument d, Actor actor) {
        synchronized (versionLock) {
            int next = jdbc.sql("SELECT COALESCE(MAX(version), 0) + 1 FROM ui_theme WHERE kind = :k")
                    .param("k", d.kind()).query(Integer.class).single();
            jdbc.sql("""
                            INSERT INTO ui_theme (id, kind, version, project_id, content_json, status, reason, reasons_json,
                              screenshot_path, requested_by, created_by, updated_by)
                            VALUES (:id, :k, :v, :p, :c, :s, :reason, :r, :shot, :rb, :by, :by)""")
                    .param("id", d.id()).param("k", d.kind()).param("v", next).param("p", d.projectId())
                    .param("c", Json.write(d.content())).param("s", d.status()).param("reason", d.reason())
                    .param("r", Json.write(d.reasons())).param("shot", d.screenshotPath())
                    .param("rb", d.requestedBy()).param("by", actor.asString()).update();
            UiDocument stored = find(d.id()).orElseThrow();
            revisions.record("ui_theme", d.id(), "INSERT", actor, d.kind() + " v" + next, null, stored);
            return stored;
        }
    }

    @Override
    public Optional<UiDocument> find(String id) {
        return jdbc.sql("SELECT " + COLS + " FROM ui_theme WHERE id = :id AND deleted = 0")
                .param("id", id).query(JdbcUiThemeStore::map).optional();
    }

    @Override
    @Transactional
    public UiDocument update(String id, String status, String shot, List<String> reasons, Actor actor) {
        UiDocument before = find(id).orElseThrow(() -> MobiusException.notFound("ui document", id));
        jdbc.sql("UPDATE ui_theme SET status = :s, screenshot_path = :shot, reasons_json = :r, updated_by = :by,"
                        + " row_version = row_version + 1 WHERE id = :id")
                .param("s", status).param("shot", shot).param("r", Json.write(reasons == null ? List.of() : reasons))
                .param("by", actor.asString()).param("id", id).update();
        UiDocument after = find(id).orElseThrow();
        revisions.record("ui_theme", id, "UPDATE", actor, before.status() + " -> " + status, before, after);
        return after;
    }

    @Override
    @Transactional
    public void setDecision(String id, String decisionId, Actor actor) {
        jdbc.sql("UPDATE ui_theme SET decision_id = :d, updated_by = :by, row_version = row_version + 1 WHERE id = :id")
                .param("d", decisionId).param("by", actor.asString()).param("id", id).update();
        revisions.record("ui_theme", id, "UPDATE", actor, "decision " + decisionId, null, Map.of("decisionId", decisionId));
    }

    @Override
    public Optional<String> decisionId(String id) {
        return jdbc.sql("SELECT decision_id FROM ui_theme WHERE id = :id AND deleted = 0 AND decision_id IS NOT NULL")
                .param("id", id).query(String.class).optional();
    }

    @Override
    public Optional<UiDocument> current(String kind) {
        return jdbc.sql("SELECT " + COLS + " FROM ui_theme WHERE kind = :k AND status = 'APPLIED' AND deleted = 0"
                        + " ORDER BY version DESC LIMIT 1")
                .param("k", kind).query(JdbcUiThemeStore::map).optional();
    }

    @Override
    public List<UiDocument> history(String kind) {
        return jdbc.sql("SELECT " + COLS + " FROM ui_theme WHERE kind = :k AND deleted = 0 ORDER BY version DESC LIMIT 200")
                .param("k", kind).query(JdbcUiThemeStore::map).list();
    }

    private static UiDocument map(ResultSet rs, int n) throws SQLException {
        Map<String, Object> content = Json.read(rs.getString("content_json"), new TypeReference<Map<String, Object>>() { });
        String r = rs.getString("reasons_json");
        List<String> reasons = r == null ? List.of() : Json.read(r, new TypeReference<List<String>>() { });
        Timestamp ts = rs.getTimestamp("created_at");
        return new UiDocument(rs.getString("id"), rs.getString("kind"), rs.getInt("version"), rs.getString("project_id"),
                content, rs.getString("status"), rs.getString("reason"), reasons, rs.getString("screenshot_path"),
                rs.getString("requested_by"), ts == null ? null : ts.toInstant());
    }
}
