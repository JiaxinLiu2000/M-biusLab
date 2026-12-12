package ai.mobiuslab.visual;

import static org.assertj.core.api.Assertions.assertThat;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.Ids;
import ai.mobiuslab.common.audit.RevisionLog;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** Requires the local MySQL (localhost:53306/mobiuslab); applies the idempotent V17 DDL itself. */
@Tag("integration")
class JdbcVisualStoreIntegrationTest {

    @Test
    void versionsBindingsAndGuide() throws Exception {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:mysql://localhost:53306/mobiuslab?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC",
                "mobiuslab", "mobiuslab");
        JdbcClient jdbc = JdbcClient.create(ds);
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("db/migration/V17__visual.sql")) {
            String ddl = new String(in.readAllBytes(), StandardCharsets.UTF_8).replaceAll("(?m)^--.*$", "");
            for (String stmt : ddl.split(";")) {
                if (!stmt.isBlank()) {
                    jdbc.sql(stmt).update();
                }
            }
        }
        JdbcVisualStore store = new JdbcVisualStore(jdbc, new RevisionLog(jdbc));
        String id = Ids.newId("it-icon");
        IconAsset v1 = store.addVersion(id, "A", "software:x", "<svg/>", IconAsset.AGENT, Actor.SYSTEM);
        IconAsset v2 = store.addVersion(id, "B", "software:x", "<svg></svg>", IconAsset.AGENT, Actor.SYSTEM);
        assertThat(v1.version()).isEqualTo(1);
        assertThat(v2.version()).isEqualTo(2);
        assertThat(store.latest(id)).contains(v2);
        assertThat(store.version(id, 1)).contains(v1);

        String entity = Ids.newId("ent");
        assertThat(store.bind("device", entity, id, Actor.USER)).isTrue();
        assertThat(store.bind("device", entity, id, Actor.USER)).isFalse();
        assertThat(store.binding("device", entity)).contains(id);

        int before = store.guideHistory().size();
        StyleGuideVersion g = store.addGuide("# guide", "it", Actor.SYSTEM);
        assertThat(store.guideHistory()).hasSize(before + 1);
        assertThat(store.latestGuide()).contains(g);
        jdbc.sql("DELETE FROM icon_style_guide WHERE version = :v").param("v", g.version()).update();
    }
}
