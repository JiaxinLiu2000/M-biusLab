package ai.mobiuslab.knowledge;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.Ids;
import ai.mobiuslab.common.audit.RevisionLog;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

/** MySQL-backed {@link KnowledgeStore} (V18); mutations are recorded in the RevisionLog. */
@Repository
public class JdbcKnowledgeStore implements KnowledgeStore {

    private static final String COLS =
            "skill_id, version, name, summary, when_to_use, body, origin, author_agent_id, note_id, created_at";

    private final JdbcClient jdbc;
    private final RevisionLog revisions;

    /** Creates the store. */
    public JdbcKnowledgeStore(JdbcClient jdbc, RevisionLog revisions) {
        this.jdbc = jdbc;
        this.revisions = revisions;
    }

    /** {@inheritDoc} */
    @Override
    public Optional<SeedRow> seed(String seedId) {
        return jdbc.sql("SELECT seed_id, path, content_hash, note_id FROM knowledge_seed WHERE seed_id = :id AND deleted = 0")
                .param("id", seedId).query(JdbcKnowledgeStore::seedRow).optional();
    }

    /** {@inheritDoc} */
    @Override
    public List<SeedRow> seeds() {
        return jdbc.sql("SELECT seed_id, path, content_hash, note_id FROM knowledge_seed WHERE deleted = 0 ORDER BY seed_id")
                .query(JdbcKnowledgeStore::seedRow).list();
    }

    /** {@inheritDoc} */
    @Override
    public void upsertSeed(SeedRow row, Actor actor) {
        SeedRow before = seed(row.seedId()).orElse(null);
        jdbc.sql("""
                INSERT INTO knowledge_seed (seed_id, path, content_hash, note_id, created_by, updated_by)
                VALUES (:id, :path, :hash, :note, :actor, :actor)
                ON DUPLICATE KEY UPDATE path = VALUES(path), content_hash = VALUES(content_hash),
                    note_id = VALUES(note_id), updated_by = VALUES(updated_by), row_version = row_version + 1
                """).param("id", row.seedId()).param("path", row.path()).param("hash", row.contentHash())
                .param("note", row.noteId()).param("actor", actor.asString()).update();
        revisions.record("knowledge_seed", row.seedId(), before == null ? "CREATE" : "UPDATE", actor, "seed content",
                before, row);
    }

    /** {@inheritDoc} */
    @Override
    public Optional<Skill> latest(String skillId) {
        return jdbc.sql("SELECT " + COLS + " FROM skill WHERE skill_id = :id AND status = 'ACTIVE' AND deleted = 0"
                        + " ORDER BY version DESC LIMIT 1")
                .param("id", skillId).query(JdbcKnowledgeStore::skill).optional();
    }

    /** {@inheritDoc} */
    @Override
    public Optional<Skill> byNote(String noteId) {
        return jdbc.sql("SELECT " + COLS + " FROM skill WHERE note_id = :n AND deleted = 0 ORDER BY version DESC LIMIT 1")
                .param("n", noteId).query(JdbcKnowledgeStore::skill).optional();
    }

    /** {@inheritDoc} */
    @Override
    public List<Skill> allLatest() {
        return jdbc.sql("SELECT " + COLS + " FROM skill WHERE status = 'ACTIVE' AND deleted = 0 ORDER BY skill_id")
                .query(JdbcKnowledgeStore::skill).list();
    }

    /** {@inheritDoc} */
    @Override
    public boolean insert(Skill s, Actor actor) {
        try {
            jdbc.sql("""
                    INSERT INTO skill (id, skill_id, version, name, summary, when_to_use, body, origin, author_agent_id,
                        note_id, status, created_by, updated_by)
                    VALUES (:id, :sid, :v, :name, :summary, :when, :body, :origin, :author, :note, 'ACTIVE', :actor, :actor)
                    """).param("id", Ids.newId("skl")).param("sid", s.skillId()).param("v", s.version())
                    .param("name", s.name()).param("summary", s.summary()).param("when", s.whenToUse())
                    .param("body", s.body()).param("origin", s.origin()).param("author", s.authorAgentId())
                    .param("note", s.noteId()).param("actor", actor.asString()).update();
        } catch (DuplicateKeyException e) {
            return false;
        }
        revisions.record("skill", s.skillId() + "@" + s.version(), "CREATE", actor, s.origin(), null, s.noteId());
        return true;
    }

    /** {@inheritDoc} */
    @Override
    public void supersede(String skillId, int version, Actor actor) {
        int n = jdbc.sql("""
                UPDATE skill SET status = 'SUPERSEDED', updated_by = :actor, row_version = row_version + 1
                WHERE skill_id = :sid AND version = :v AND status = 'ACTIVE' AND deleted = 0
                """).param("actor", actor.asString()).param("sid", skillId).param("v", version).update();
        if (n > 0) {
            revisions.record("skill", skillId + "@" + version, "SUPERSEDE", actor, "new version", "ACTIVE", "SUPERSEDED");
        }
    }

    /** {@inheritDoc} */
    @Override
    public void recordUsage(String skillId, int version, String agentId, boolean success) {
        jdbc.sql("INSERT INTO skill_usage (skill_id, version, agent_id, success) VALUES (:s, :v, :a, :ok)")
                .param("s", skillId).param("v", version).param("a", agentId).param("ok", success).update();
    }

    /** {@inheritDoc} */
    @Override
    public Usage usage(String skillId) {
        return jdbc.sql("SELECT COUNT(*) AS n, COALESCE(SUM(success), 0) AS ok FROM skill_usage WHERE skill_id = :s")
                .param("s", skillId).query((rs, i) -> new Usage(rs.getLong("n"), rs.getLong("ok"))).single();
    }

    private static SeedRow seedRow(ResultSet rs, int i) throws SQLException {
        return new SeedRow(rs.getString("seed_id"), rs.getString("path"), rs.getString("content_hash"),
                rs.getString("note_id"));
    }

    private static Skill skill(ResultSet rs, int i) throws SQLException {
        Timestamp ts = rs.getTimestamp("created_at");
        return new Skill(rs.getString("skill_id"), rs.getInt("version"), rs.getString("name"), rs.getString("summary"),
                rs.getString("when_to_use"), rs.getString("body"), rs.getString("origin"),
                rs.getString("author_agent_id"), rs.getString("note_id"), 0, 0, ts == null ? null : ts.toInstant());
    }
}
