package ai.mobiuslab.agent;

import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.genome.GenomeTemplates;
import ai.mobiuslab.runtime.RuntimeFakes;
import ai.mobiuslab.safety.ActionProposal;
import ai.mobiuslab.safety.SafetyGate;
import ai.mobiuslab.safety.SafetyVerdict;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentFactoryCapabilityTest {

    private final List<ActionProposal> reviewed = new CopyOnWriteArrayList<>();

    private AgentFactoryImpl factory() {
        AgentRepository repo = new AgentRepository(null) {
            @Override
            public Optional<AgentRecord> find(String id) {
                return switch (id) {
                    case "agt_master" -> Optional.of(new AgentRecord(id, "master", "MASTER", null, null, "ACTIVE", "m", Instant.now()));
                    case "agt_sub" -> Optional.of(new AgentRecord(id, "worker", "SUB", "agt_master", null, "ACTIVE", "s", Instant.now()));
                    default -> Optional.empty();
                };
            }
        };
        SafetyGate gate = new SafetyGate() {
            @Override
            public SafetyVerdict review(ActionProposal p) {
                reviewed.add(p);
                return new SafetyVerdict(p.id(), SafetyVerdict.Decision.ALLOW, 0, List.of(), List.of(), List.of("test"));
            }

            @Override
            public List<SafetyVerdict> reviewAll(List<ActionProposal> proposals) {
                return proposals.stream().map(this::review).toList();
            }

            @Override
            public SafetyVerdict require(ActionProposal p) {
                return review(p);
            }
        };
        StaticListableBeanFactory beans = new StaticListableBeanFactory(Map.of("gate", gate));
        return new AgentFactoryImpl(repo, new RuntimeFakes.FakeGenomes(), null, beans.getBeanProvider(SafetyGate.class),
                RuntimeFakes.monitor());
    }

    @Test
    void capabilityOnlyForMasterAndOnlyOnce() {
        AgentFactoryImpl f = factory();
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(MobiusException.class, () -> f.capabilityForMaster("agt_sub")).code());
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(MobiusException.class, () -> f.capabilityForMaster("agt_unknown")).code());
        assertNotNull(f.capabilityForMaster("agt_master"));
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(MobiusException.class, () -> f.capabilityForMaster("agt_master")).code());
    }

    @Test
    void createWithoutValidCapabilityIsForbidden() {
        AgentFactoryImpl f = factory();
        var genome = GenomeTemplates.singleLlmAgent(null, "worker", "w", "p.key", "m");
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(MobiusException.class, () -> f.create(null, genome, "x")).code());
        FactoryCapability forged = new FactoryCapability("agt_master");
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(MobiusException.class, () -> f.create(forged, genome, "x")).code());
        assertEquals(ErrorCode.FORBIDDEN, assertThrows(MobiusException.class, () -> f.delete(forged, "agt_sub", "x")).code());
        assertTrue(reviewed.isEmpty(), "no safety review for refused calls");
    }
}
