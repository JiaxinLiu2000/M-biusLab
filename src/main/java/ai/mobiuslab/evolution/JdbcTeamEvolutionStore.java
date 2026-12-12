package ai.mobiuslab.evolution;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.audit.RevisionLog;
import com.fasterxml.jackson.core.type.TypeReference;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

/** MySQL-backed {@link TeamEvolutionStore}. */
@Repository
public class JdbcTeamEvolutionStore implements TeamEvolutionStore {

    private static final TypeReference<List<TeamEdit>> EDITS = new TypeReference<>() {
    };

    private final JdbcClient jdbc;
    private final RevisionLog revisions;

    /** Spring constructor. */
    public JdbcTeamEvolutionStore(JdbcClient jdbc, RevisionLog revisions) {
        this.jdbc = jdbc;
        this.revisions = revisions;
    }

    @Override
    public void insertTeamRun(TeamRun run, Actor actor) {
        jdbc.sql("""
                        INSERT INTO team_evolution_run (run_id, team_id, entry_agent_id, created_by, updated_by)
                        VALUES (:id, :t, :e, :a, :a)""")
                .param("id", run.runId()).param("t", run.teamId()).param("e", run.entryAgentId())
                .param("a", JdbcEvolutionStore.by(actor)).update();
        revisions.record("team_evolution_run", run.runId(), "CREATE", actor, null, null, run);
    }

    @Override
    public Optional<TeamRun> teamRun(String runId) {
        return jdbc.sql("SELECT run_id, team_id, entry_agent_id FROM team_evolution_run WHERE run_id = :id AND deleted = 0")
                .param("id", runId)
                .query((rs, i) -> new TeamRun(rs.getString(1), rs.getString(2), rs.getString(3))).optional();
    }

    @Override
    public void insertCandidate(TeamCandidate c, Actor actor) {
        jdbc.sql("""
                        INSERT INTO team_evolution_candidate (id, run_id, generation, parent_topology_id,
                            candidate_topology_id, master_genome_id, edits, edit_budget, edits_hash, status,
                            created_by, updated_by)
                        VALUES (:id, :r, :g, :p, :c, :m, :e, :b, :h, :s, :a, :a)""")
                .param("id", c.id()).param("r", c.runId()).param("g", c.generation()).param("p", c.parentTopologyId())
                .param("c", c.candidateTopologyId()).param("m", c.masterGenomeId()).param("e", Json.write(c.edits()))
                .param("b", c.editBudget()).param("h", c.editsHash()).param("s", c.status().name())
                .param("a", JdbcEvolutionStore.by(actor)).update();
        revisions.record("team_evolution_candidate", c.id(), "CREATE", actor, null, null, c);
    }

    @Override
    public void updateCandidate(TeamCandidate c, Actor actor) {
        jdbc.sql("""
                        UPDATE team_evolution_candidate SET status = :s, candidate_topology_id = :c,
                            master_genome_id = :m, updated_by = :a, row_version = row_version + 1 WHERE id = :id""")
                .param("s", c.status().name()).param("c", c.candidateTopologyId()).param("m", c.masterGenomeId())
                .param("a", JdbcEvolutionStore.by(actor)).param("id", c.id()).update();
        revisions.record("team_evolution_candidate", c.id(), "UPDATE", actor, c.status().name(), null, c);
    }

    @Override
    public List<TeamCandidate> candidates(String runId) {
        return jdbc.sql("""
                        SELECT id, run_id, generation, parent_topology_id, candidate_topology_id, master_genome_id,
                            edits, edit_budget, edits_hash, status, created_at
                        FROM team_evolution_candidate WHERE run_id = :r AND deleted = 0 ORDER BY generation, created_at""")
                .param("r", runId)
                .query((rs, i) -> {
                    Timestamp ts = rs.getTimestamp(11);
                    return new TeamCandidate(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getString(4),
                            rs.getString(5), rs.getString(6), Json.read(rs.getString(7), EDITS), rs.getInt(8),
                            rs.getString(9), CandidateStatus.valueOf(rs.getString(10)), ts == null ? null : ts.toInstant());
                })
                .list();
    }
}
