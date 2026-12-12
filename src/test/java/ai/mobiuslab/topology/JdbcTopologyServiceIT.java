package ai.mobiuslab.topology;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.audit.RevisionLog;
import ai.mobiuslab.safety.ActionProposal;
import ai.mobiuslab.safety.SafetyGate;
import ai.mobiuslab.safety.SafetyVerdict;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

@Tag("integration")
class JdbcTopologyServiceIT {

    @Test
    void saveActivateRollbackVersioning() {
        DriverManagerDataSource ds = new DriverManagerDataSource(
                "jdbc:mysql://localhost:53306/mobiuslab?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC", "mobiuslab", "mobiuslab");
        Flyway.configure().dataSource(ds).locations("classpath:db/migration").load().migrate();
        JdbcClient jdbc = JdbcClient.create(ds);
        SafetyGate allow = new SafetyGate() {
            public SafetyVerdict review(ActionProposal p) {
                return null;
            }

            public List<SafetyVerdict> reviewAll(List<ActionProposal> ps) {
                return List.of();
            }

            public SafetyVerdict require(ActionProposal p) {
                return null;
            }
        };
        var provider = new StaticListableBeanFactory(Map.of("gate", allow)).getBeanProvider(SafetyGate.class);
        JdbcTopologyService svc = new JdbcTopologyService(jdbc, new TransactionTemplate(new DataSourceTransactionManager(ds)),
                new RevisionLog(jdbc), TopologyTestSupport.monitor(), provider);
        String team = "it-" + System.nanoTime();
        assertNull(svc.active(team));

        TeamTopology v1 = svc.save(svc.defaultStar(team, "m", List.of("s1")), Actor.USER, "init");
        assertEquals(1, v1.version());
        svc.activate(v1.id(), Actor.USER);
        assertEquals(v1.id(), svc.active(team).id());

        TeamTopology v2 = svc.save(svc.defaultStar(team, "m", List.of("s1", "s2")), Actor.USER, "add s2");
        assertEquals(2, v2.version());
        assertEquals(v1.id(), v2.parentId());
        svc.activate(v2.id(), Actor.USER);
        assertEquals(2, svc.active(team).edges().size());

        TeamTopology back = svc.rollback(team, Actor.USER, "regression");
        assertEquals(v1.id(), back.id());
        assertEquals(v1.id(), svc.active(team).id());
        assertEquals(List.of(2, 1), svc.history(team).stream().map(TeamTopology::version).toList());
    }
}
