package ai.mobiuslab.training;

import ai.mobiuslab.evolution.DefaultEvolutionEngine;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Read-only access to persisted evolution traces: decisions joined with candidates, TRAIN task ids and the
 * {@code agent_run} rows of referee task runs. Only TRAIN task ids are ever read from the referee task table
 * (never inputs or expectations), so VALIDATION / HELD_OUT runs cannot be addressed.
 */
@Repository
public class TraceRepository {

    /** One evolution decision with its candidate's lineage. */
    public record DecisionTrace(String decisionId, String runId, String candidateId, int generation,
                                String parentGenomeId, String candidateGenomeId, String decision,
                                double parentScore, double candidateScore) {
    }

    /** One stored agent run (input/output JSON) of a genome on a task. */
    public record RunTrace(String taskId, String genomeId, String input, String output) {
    }

    private final JdbcClient jdbc;

    /** Creates the repository over the shared datasource. */
    public TraceRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Decisions of a goal, oldest first, with candidate lineage; candidates without a genome are skipped. */
    public List<DecisionTrace> decisions(String goalId) {
        return jdbc.sql("""
                        SELECT d.id, d.run_id, d.candidate_id, c.generation, c.parent_genome_id, c.candidate_genome_id,
                               d.decision, d.parent_score, d.candidate_score
                        FROM evolution_decision d JOIN evolution_candidate c ON c.id = d.candidate_id AND c.deleted = 0
                        WHERE d.goal_id = :g AND c.candidate_genome_id IS NOT NULL
                        ORDER BY d.created_at, d.id""")
                .param("g", goalId)
                .query((rs, i) -> new DecisionTrace(rs.getString(1), rs.getString(2), rs.getString(3), rs.getInt(4),
                        rs.getString(5), rs.getString(6), rs.getString(7), rs.getDouble(8), rs.getDouble(9)))
                .list();
    }

    /** Ids of the goal's live TRAIN tasks (no inputs, no expectations). */
    public List<String> trainTaskIds(String goalId) {
        return jdbc.sql("SELECT task_id FROM ref_task_case WHERE goal_id = :g AND split = 'TRAIN' AND deleted = 0 ORDER BY task_id")
                .param("g", goalId)
                .query(String.class)
                .list();
    }

    /**
     * Successful, unsealed runs of {@code genomeId} on the given TRAIN tasks within evolution run {@code runId},
     * generations 0..{@code maxGen}; at most one (the latest generation) per task, keyed by task id.
     */
    public Map<String, RunTrace> trainRuns(String runId, int maxGen, String genomeId, List<String> taskIds) {
        Map<String, String> taskByInvocation = new LinkedHashMap<>();
        for (String t : taskIds) {
            for (int gen = 0; gen <= maxGen; gen++) {
                taskByInvocation.put(DefaultEvolutionEngine.refereeInvocationId(runId, gen, t, genomeId, ""), t);
            }
        }
        Map<String, RunTrace> out = new LinkedHashMap<>();
        if (taskByInvocation.isEmpty()) {
            return out;
        }
        List<String> ids = new ArrayList<>(taskByInvocation.keySet());
        for (int from = 0; from < ids.size(); from += 500) {
            List<String> chunk = ids.subList(from, Math.min(ids.size(), from + 500));
            jdbc.sql("""
                            SELECT invocation_id, input, output FROM agent_run
                            WHERE genome_id = :gid AND status = 'OK' AND invocation_id IN (:ids)
                            ORDER BY started_at""")
                    .param("gid", genomeId)
                    .param("ids", chunk)
                    .query((rs, i) -> new String[]{rs.getString(1), rs.getString(2), rs.getString(3)})
                    .list()
                    .forEach(r -> {
                        if (!TraceSanitizer.sealed(r[1]) && !TraceSanitizer.sealed(r[2]) && r[2] != null) {
                            String task = taskByInvocation.get(r[0]);
                            out.put(task, new RunTrace(task, genomeId, r[1], r[2]));
                        }
                    });
        }
        return out;
    }
}
