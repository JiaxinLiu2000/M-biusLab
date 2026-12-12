package ai.mobiuslab.knowledge;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.Ids;
import ai.mobiuslab.common.audit.RevisionLog;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** V18 SQL of the knowledge store against the local MySQL (docker compose). */
@Tag("integration")
class JdbcKnowledgeStoreIT {

    static JdbcClient jdbc;

    @BeforeAll
    static void schema() throws Exception {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:mysql://localhost:53306/mobiuslab?allowPublicKeyRetrieval=true&useSSL=false", "mobiuslab", "mobiuslab");
        jdbc = JdbcClient.create(ds);
        for (String file : List.of("V1__common.sql", "V18__knowledge.sql")) {
            try (InputStream in = JdbcKnowledgeStoreIT.class.getResourceAsStream("/db/migration/" + file)) {
                String sql = new String(in.readAllBytes(), StandardCharsets.UTF_8).replaceAll("(?m)^--.*$", "");
                for (String stmt : sql.split(";")) {
                    if (!stmt.isBlank()) {
                        jdbc.sql(stmt.replace("CREATE TABLE ", "CREATE TABLE IF NOT EXISTS ")
                                .replace("IF NOT EXISTS IF NOT EXISTS", "IF NOT EXISTS")).update();
                    }
                }
            }
        }
    }

    @Test
    void seedRowsSkillVersionsAndUsage() {
        JdbcKnowledgeStore store = new JdbcKnowledgeStore(jdbc, new RevisionLog(jdbc));
        String sid = "skill.it-" + Ids.newId("t");
        store.upsertSeed(new KnowledgeStore.SeedRow(sid, "knowledge/x.md", "a".repeat(64), "mem_1"), Actor.SYSTEM);
        store.upsertSeed(new KnowledgeStore.SeedRow(sid, "knowledge/x.md", "b".repeat(64), "mem_2"), Actor.SYSTEM);
        assertThat(store.seed(sid).orElseThrow().noteId()).isEqualTo("mem_2");

        Skill v1 = new Skill(sid, 1, "n", "s", "w", "body", "seed", null, "note-" + sid, 0, 0, Instant.now());
        assertThat(store.insert(v1, Actor.SYSTEM)).isTrue();
        assertThat(store.insert(v1, Actor.SYSTEM)).isFalse();
        Skill v2 = new Skill(sid, 2, "n", "s", "w", "body2", "agent", "agt_1", "note2-" + sid, 0, 0, Instant.now());
        assertThat(store.insert(v2, Actor.agent("agt_1"))).isTrue();
        store.supersede(sid, 1, Actor.agent("agt_1"));
        assertThat(store.latest(sid).orElseThrow().version()).isEqualTo(2);
        assertThat(store.byNote("note-" + sid).orElseThrow().version()).isEqualTo(1);
        assertThat(store.allLatest()).anyMatch(s -> s.skillId().equals(sid) && s.version() == 2);
        store.recordUsage(sid, 2, "agt_1", true);
        store.recordUsage(sid, 2, "agt_2", false);
        assertThat(store.usage(sid)).isEqualTo(new KnowledgeStore.Usage(2, 1));
    }
}
