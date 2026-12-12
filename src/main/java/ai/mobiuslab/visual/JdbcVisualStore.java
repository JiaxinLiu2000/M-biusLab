package ai.mobiuslab.visual;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.audit.RevisionLog;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** MySQL-backed {@link VisualStore}; version allocation is serialized in-process and guarded by unique keys. */
@Repository
public class JdbcVisualStore implements VisualStore {

    private static final String ICON_COLS = "icon_id, version, name, kind_hint, svg, origin";

    private final JdbcClient jdbc;
    private final RevisionLog revisions;
    private final Object versionLock = new Object();

    /** Creates the store. */
    public JdbcVisualStore(JdbcClient jdbc, RevisionLog revisions) {
        this.jdbc = jdbc;
        this.revisions = revisions;
    }

    @Override
    public Optional<IconAsset> latest(String iconId) {
        return jdbc.sql("SELECT " + ICON_COLS + " FROM icon WHERE icon_id = :id AND status = 'ACTIVE' AND deleted = 0"
                        + " ORDER BY version DESC LIMIT 1")
                .param("id", iconId).query(JdbcVisualStore::icon).optional();
    }

    @Override
    public Optional<IconAsset> version(String iconId, int version) {
        return jdbc.sql("SELECT " + ICON_COLS + " FROM icon WHERE icon_id = :id AND version = :v AND deleted = 0")
                .param("id", iconId).param("v", version).query(JdbcVisualStore::icon).optional();
    }

    @Override
    public List<IconAsset> latestByOrigin(String origin) {
        return jdbc.sql("SELECT " + ICON_COLS + " FROM icon WHERE origin = :o AND status = 'ACTIVE' AND deleted = 0"
                        + " ORDER BY icon_id")
                .param("o", origin).query(JdbcVisualStore::icon).list();
    }

    @Override
    @Transactional
    public IconAsset addVersion(String iconId, String name, String kindHint, String svg, String origin, Actor actor) {
        synchronized (versionLock) {
            Optional<IconAsset> before = latest(iconId);
            int next = jdbc.sql("SELECT COALESCE(MAX(version), 0) + 1 FROM icon WHERE icon_id = :id")
                    .param("id", iconId).query(Integer.class).single();
            jdbc.sql("UPDATE icon SET status = 'SUPERSEDED', updated_by = :by, row_version = row_version + 1"
                            + " WHERE icon_id = :id AND status = 'ACTIVE'")
                    .param("id", iconId).param("by", actor.asString()).update();
            jdbc.sql("""
                            INSERT INTO icon (icon_id, version, name, kind_hint, svg, origin, status, created_by, updated_by)
                            VALUES (:id, :v, :name, :kind, :svg, :origin, 'ACTIVE', :by, :by)""")
                    .param("id", iconId).param("v", next).param("name", name).param("kind", kindHint)
                    .param("svg", svg).param("origin", origin).param("by", actor.asString()).update();
            IconAsset after = new IconAsset(iconId, next, name, kindHint, svg, origin);
            revisions.record("icon", iconId, before.isEmpty() ? "INSERT" : "UPDATE", actor, "version " + next,
                    before.orElse(null), after);
            return after;
        }
    }

    @Override
    public Optional<String> binding(String entityType, String entityId) {
        return jdbc.sql("SELECT icon_id FROM icon_binding WHERE entity_type = :t AND entity_id = :e AND deleted = 0")
                .param("t", entityType).param("e", entityId).query(String.class).optional();
    }

    @Override
    public List<IconBinding> bindings(String entityType) {
        return jdbc.sql("SELECT entity_type, entity_id, icon_id FROM icon_binding WHERE deleted = 0"
                        + (entityType == null ? "" : " AND entity_type = :t") + " ORDER BY entity_type, entity_id")
                .params(entityType == null ? Map.of() : Map.of("t", entityType))
                .query((rs, n) -> new IconBinding(rs.getString("entity_type"), rs.getString("entity_id"),
                        rs.getString("icon_id"))).list();
    }

    @Override
    @Transactional
    public boolean bind(String entityType, String entityId, String iconId, Actor actor) {
        Optional<String> current = jdbc.sql("SELECT icon_id FROM icon_binding WHERE entity_type = :t AND entity_id = :e"
                        + " AND deleted = 0 FOR UPDATE")
                .param("t", entityType).param("e", entityId).query(String.class).optional();
        if (current.isPresent() && current.get().equals(iconId)) {
            return false;
        }
        jdbc.sql("""
                        INSERT INTO icon_binding (entity_type, entity_id, icon_id, created_by, updated_by)
                        VALUES (:t, :e, :icon, :by, :by)
                        ON DUPLICATE KEY UPDATE icon_id = VALUES(icon_id), updated_by = VALUES(updated_by),
                            row_version = row_version + 1, deleted = 0, deleted_at = NULL, deleted_by = NULL""")
                .param("t", entityType).param("e", entityId).param("icon", iconId).param("by", actor.asString())
                .update();
        revisions.record("icon_binding", entityType + "/" + entityId, current.isEmpty() ? "INSERT" : "UPDATE", actor,
                "bind icon", current.map(c -> Map.of("iconId", c)).orElse(null), Map.of("iconId", iconId));
        return true;
    }

    @Override
    public Optional<StyleGuideVersion> latestGuide() {
        return jdbc.sql("SELECT version, text, reason, created_by, created_at FROM icon_style_guide WHERE deleted = 0"
                + " ORDER BY version DESC LIMIT 1").query(JdbcVisualStore::guide).optional();
    }

    @Override
    @Transactional
    public StyleGuideVersion addGuide(String text, String reason, Actor actor) {
        synchronized (versionLock) {
            int next = jdbc.sql("SELECT COALESCE(MAX(version), 0) + 1 FROM icon_style_guide").query(Integer.class)
                    .single();
            jdbc.sql("INSERT INTO icon_style_guide (version, text, reason, created_by, updated_by)"
                            + " VALUES (:v, :text, :reason, :by, :by)")
                    .param("v", next).param("text", text).param("reason", reason).param("by", actor.asString())
                    .update();
            revisions.record("icon_style_guide", String.valueOf(next), "INSERT", actor, reason, null,
                    Map.of("version", next, "length", text.length()));
            return latestGuide().orElseThrow();
        }
    }

    @Override
    public List<StyleGuideVersion> guideHistory() {
        return jdbc.sql("SELECT version, text, reason, created_by, created_at FROM icon_style_guide WHERE deleted = 0"
                + " ORDER BY version DESC").query(JdbcVisualStore::guide).list();
    }

    private static IconAsset icon(ResultSet rs, int i) throws SQLException {
        return new IconAsset(rs.getString(1), rs.getInt(2), rs.getString(3), rs.getString(4), rs.getString(5),
                rs.getString(6));
    }

    private static StyleGuideVersion guide(ResultSet rs, int i) throws SQLException {
        return new StyleGuideVersion(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getTimestamp(5).toInstant());
    }
}
