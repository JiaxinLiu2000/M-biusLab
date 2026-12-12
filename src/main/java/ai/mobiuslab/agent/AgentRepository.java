package ai.mobiuslab.agent;

import ai.mobiuslab.common.Actor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

/** JDBC access to the {@code agent} table (soft delete only). */
@Repository
public class AgentRepository {

    private static final String COLS = "id, role, kind, parent_agent_id, active_genome_id, lifecycle, display_name, created_at";
    private static final int MAX_LIST = 5000;

    private final JdbcClient jdbc;

    public AgentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Non-deleted agent by id. */
    public Optional<AgentRecord> find(String id) {
        return jdbc.sql("SELECT " + COLS + " FROM agent WHERE id = :id AND deleted = 0").param("id", id)
                .query(AgentRepository::map).optional();
    }

    /** Inserts an agent row; returns false when the id already exists. */
    public boolean insert(AgentRecord a, Actor actor) {
        try {
            jdbc.sql("""
                            INSERT INTO agent (id, role, kind, parent_agent_id, active_genome_id, lifecycle, display_name,
                                               created_by, updated_by)
                            VALUES (:id, :role, :kind, :parent, :gen, :life, :name, :by, :by)""")
                    .param("id", a.id()).param("role", a.role()).param("kind", a.kind())
                    .param("parent", a.parentAgentId()).param("gen", a.activeGenomeId()).param("life", a.lifecycle())
                    .param("name", a.displayName()).param("by", actor.asString()).update();
            return true;
        } catch (org.springframework.dao.DuplicateKeyException e) {
            return false;
        }
    }

    /** Soft-deletes an agent and marks it RETIRED. */
    public int softDelete(String id, Actor actor) {
        return jdbc.sql("""
                        UPDATE agent SET deleted = 1, deleted_at = CURRENT_TIMESTAMP(3), deleted_by = :by, lifecycle = 'RETIRED',
                                         updated_by = :by, row_version = row_version + 1
                        WHERE id = :id AND deleted = 0""")
                .param("by", actor.asString()).param("id", id).update();
    }

    /** All non-deleted agents, oldest first (bounded). */
    public List<AgentRecord> list() {
        return jdbc.sql("SELECT " + COLS + " FROM agent WHERE deleted = 0 ORDER BY created_at, id LIMIT " + MAX_LIST)
                .query(AgentRepository::map).list();
    }

    private static AgentRecord map(ResultSet rs, int i) throws SQLException {
        return new AgentRecord(rs.getString("id"), rs.getString("role"), rs.getString("kind"),
                rs.getString("parent_agent_id"), rs.getString("active_genome_id"), rs.getString("lifecycle"),
                rs.getString("display_name"), rs.getTimestamp("created_at").toInstant());
    }
}
