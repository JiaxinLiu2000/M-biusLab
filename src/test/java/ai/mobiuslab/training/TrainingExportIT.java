package ai.mobiuslab.training;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.Ids;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.common.audit.RevisionLog;
import ai.mobiuslab.evolution.DefaultEvolutionEngine;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.MonitorEvent;
import ai.mobiuslab.safety.ActionKind;
import ai.mobiuslab.safety.ActionProposal;
import ai.mobiuslab.safety.SafetyGate;
import ai.mobiuslab.safety.SafetyVerdict;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/** Training export against the local Flyway-migrated MySQL: split/sealed filtering, redaction and row shape. */
@Tag("integration")
class TrainingExportIT {

    static JdbcClient jdbc;
    static final String GOAL = Ids.newId("goal");
    static final String RUN = Ids.newId("evr");
    static final String PARENT = Ids.newId("gen");
    static final String KEPT = Ids.newId("gen");
    static final String ROLLED = Ids.newId("gen");

    @BeforeAll
    static void seed() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:mysql://localhost:53306/mobiuslab?allowPublicKeyRetrieval=true&useSSL=false", "mobiuslab", "mobiuslab");
        jdbc = JdbcClient.create(ds);
        task("t-train", "TRAIN");
        task("t-val", "VALIDATION");
        task("t-held", "HELD_OUT");
        task("t-sealed", "TRAIN");
        decision("c1", 1, KEPT, "KEEP", 0.5, 0.8);
        decision("c2", 2, ROLLED, "ROLLBACK", 0.8, 0.6);
        for (String g : List.of(PARENT, KEPT, ROLLED)) {
            int gen = g.equals(ROLLED) ? 2 : 1;
            run(gen, "t-train", g, "{\"q\":\"train question\"}", "{\"a\":\"" + g + " key sk-abcdefghijklmnopqrstuvwx\"}");
            run(gen, "t-val", g, "{\"q\":\"validation secret input\"}", "{\"a\":\"val\"}");
            run(gen, "t-held", g, "{\"q\":\"held-out secret input\"}", "{\"a\":\"held\"}");
            run(gen, "t-sealed", g, "{\"sealed\":true}", "{\"sealed\":true}");
        }
    }

    static void task(String id, String split) {
        jdbc.sql("""
                        INSERT INTO ref_task_case (goal_id, task_id, split, input_json, created_by, updated_by)
                        VALUES (:g, :t, :s, '{}', 'test', 'test')""")
                .param("g", GOAL).param("t", id).param("s", split).update();
    }

    static void decision(String cand, int gen, String genome, String verdict, double parentScore, double candScore) {
        String candId = cand + "_" + RUN;
        jdbc.sql("""
                        INSERT INTO evolution_candidate (id, run_id, generation, parent_genome_id, candidate_genome_id, edits,
                          edit_budget, edits_hash, status, created_by, updated_by)
                        VALUES (:id, :r, :gen, :p, :c, '[]', 1, :h, 'DONE', 'test', 'test')""")
                .param("id", candId).param("r", RUN).param("gen", gen).param("p", PARENT).param("c", genome)
                .param("h", Json.sha256Hex(candId)).update();
        jdbc.sql("""
                        INSERT INTO evolution_decision (id, candidate_id, goal_id, run_id, parent_score, candidate_score, decision)
                        VALUES (:id, :c, :g, :r, :ps, :cs, :d)""")
                .param("id", Ids.newId("dec")).param("c", candId).param("g", GOAL).param("r", RUN)
                .param("ps", parentScore).param("cs", candScore).param("d", verdict).update();
    }

    static void run(int gen, String task, String genome, String input, String output) {
        jdbc.sql("""
                        INSERT INTO agent_run (invocation_id, agent_id, genome_id, status, input, output, started_at)
                        VALUES (:inv, 'agent-x', :g, 'OK', :in, :out, :at)""")
                .param("inv", DefaultEvolutionEngine.refereeInvocationId(RUN, gen, task, genome, ""))
                .param("g", genome).param("in", input).param("out", output)
                .param("at", Timestamp.from(Instant.now())).update();
    }

    static List<JsonNode> export(TrainingExportService.Format format, MonitorBus bus) {
        TrainingExportService svc = new TrainingExportService(new TraceRepository(jdbc),
                new StaticListableBeanFactory().getBeanProvider(SafetyGate.class), new RevisionLog(jdbc), bus);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        TrainingExportService.ExportSummary s = svc.export(GOAL, format, Actor.USER, out);
        List<JsonNode> rows = new ArrayList<>();
        for (String line : out.toString(StandardCharsets.UTF_8).split("\n")) {
            if (!line.isBlank()) {
                rows.add(Json.tree(line));
            }
        }
        assertThat(s.rows()).isEqualTo(rows.size());
        return rows;
    }

    @Test
    void sftExportsOnlyKeptGenomeTrainRunsRedacted() {
        MonitorBus bus = mock(MonitorBus.class);
        List<JsonNode> rows = export(TrainingExportService.Format.SFT, bus);
        assertThat(rows).hasSize(1);
        JsonNode r = rows.get(0);
        assertThat(r.path("messages").get(0).path("role").asText()).isEqualTo("user");
        assertThat(r.path("messages").get(1).path("role").asText()).isEqualTo("assistant");
        assertThat(r.path("messages").get(0).path("content").asText()).contains("train question");
        assertThat(r.path("messages").get(1).path("content").asText()).contains(KEPT).contains(TraceSanitizer.REDACTED)
                .doesNotContain("sk-abcdef");
        assertThat(r.path("meta").path("taskId").asText()).isEqualTo("t-train");
        String all = rows.toString();
        assertThat(all).doesNotContain("validation secret").doesNotContain("held-out secret").doesNotContain("sealed")
                .doesNotContain(ROLLED);
        verify(bus).emit(any(MonitorEvent.class));
        assertThat(new RevisionLog(jdbc).recent("training_export", GOAL, 5)).isNotEmpty();
    }

    @Test
    void preferencePairsKeptAgainstRolledBackWithSignedDelta() {
        List<JsonNode> rows = export(TrainingExportService.Format.PREFERENCE, mock(MonitorBus.class));
        assertThat(rows).hasSize(2);
        for (JsonNode r : rows) {
            assertThat(r.has("prompt") && r.has("chosen") && r.has("rejected")).isTrue();
            assertThat(r.path("scoreDelta").asDouble()).isGreaterThan(0);
            assertThat(r.path("meta").path("taskId").asText()).isEqualTo("t-train");
            assertThat(r.toString()).doesNotContain("sk-abcdef").doesNotContain("held-out secret");
        }
        JsonNode keep = rows.stream().filter(r -> "KEEP".equals(r.path("meta").path("decision").asText())).findFirst().orElseThrow();
        assertThat(keep.path("chosen").get(0).path("content").asText()).contains(KEPT);
        assertThat(keep.path("rejected").get(0).path("content").asText()).contains(PARENT);
        JsonNode rollback = rows.stream().filter(r -> "ROLLBACK".equals(r.path("meta").path("decision").asText())).findFirst().orElseThrow();
        assertThat(rollback.path("chosen").get(0).path("content").asText()).contains(PARENT);
        assertThat(rollback.path("rejected").get(0).path("content").asText()).contains(ROLLED);
    }

    @Test
    void authorizeFailsClosedAndUsesDataExportKind() {
        TraceRepository repo = new TraceRepository(jdbc);
        RevisionLog log = new RevisionLog(jdbc);
        TrainingExportService none = new TrainingExportService(repo,
                new StaticListableBeanFactory().getBeanProvider(SafetyGate.class), log, mock(MonitorBus.class));
        assertThatThrownBy(() -> none.authorize(GOAL, TrainingExportService.Format.SFT, Actor.USER))
                .isInstanceOf(MobiusException.class);
        List<ActionProposal> seen = new ArrayList<>();
        SafetyGate gate = new SafetyGate() {
            public SafetyVerdict review(ActionProposal p) {
                throw new UnsupportedOperationException();
            }

            public List<SafetyVerdict> reviewAll(List<ActionProposal> ps) {
                throw new UnsupportedOperationException();
            }

            public SafetyVerdict require(ActionProposal p) {
                seen.add(p);
                return null;
            }
        };
        StaticListableBeanFactory f = new StaticListableBeanFactory();
        f.addBean("gate", gate);
        new TrainingExportService(repo, f.getBeanProvider(SafetyGate.class), log, mock(MonitorBus.class))
                .authorize(GOAL, TrainingExportService.Format.PREFERENCE, Actor.USER);
        assertThat(seen).singleElement().satisfies(p -> assertThat(p.kind()).isEqualTo(ActionKind.DATA_EXPORT));
    }
}
