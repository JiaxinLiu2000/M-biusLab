package ai.mobiuslab.device;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.device.driver.DeviceDriver;
import ai.mobiuslab.device.driver.DriverRegistry;
import ai.mobiuslab.device.driver.MockLabWorld;
import ai.mobiuslab.device.driver.SimulatedDriver;
import ai.mobiuslab.genome.Genome;
import ai.mobiuslab.genome.GenomeService;
import ai.mobiuslab.lab.DefaultLabRegistry;
import ai.mobiuslab.lab.LabRequest;
import ai.mobiuslab.lab.LabResult;
import ai.mobiuslab.lab.LabStore;
import ai.mobiuslab.safety.SafetyGate;
import ai.mobiuslab.safety.SafetyVerdict;
import ai.mobiuslab.topology.TriggerScheduler;
import ai.mobiuslab.visual.IconService;
import ai.mobiuslab.wiring.GenomeDrivenPolicies;
import ai.mobiuslab.workspace.WorkspaceTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Full device chain: assign → request access → safety ALLOW → user approve → LAB call via labPermission. */
class DevicePermissionChainTest {

    /** Lab store without persistence. */
    static final class NoopLabStore implements LabStore {
        public Optional<LabResult> findFinished(String requestId) {
            return Optional.empty();
        }

        public void saveCall(CallRow call) {
        }

        public void saveTool(ToolRow tool, Actor actor) {
        }

        public List<ToolRow> agentTools() {
            return List.of();
        }
    }

    @Test
    void grantedDeviceToolIsCallableOnlyAfterUserApproval() {
        DeviceServiceTest.MemStore store = new DeviceServiceTest.MemStore();
        DeviceServiceTest.FakeGate gate = new DeviceServiceTest.FakeGate();
        gate.decision = SafetyVerdict.Decision.ALLOW;
        DeviceServiceTest.FakeDecisions decisions = new DeviceServiceTest.FakeDecisions();
        StaticListableBeanFactory bf = new StaticListableBeanFactory();
        bf.addBean("gate", gate);
        ObjectProvider<SafetyGate> gp = bf.getBeanProvider(SafetyGate.class);

        // Genome of the sub-agent assigned by the master: it does NOT list device:sim-sample-robot.
        GenomeService genomes = mock(GenomeService.class);
        Genome genome = mock(Genome.class);
        when(genome.id()).thenReturn("gen-sub");
        when(genome.permissions()).thenReturn(null);
        when(genomes.active("sub-1")).thenReturn(genome);

        StaticListableBeanFactory devBf = new StaticListableBeanFactory();
        GenomeDrivenPolicies policies = new GenomeDrivenPolicies(genomes, mock(TriggerScheduler.class),
                devBf.getBeanProvider(DeviceService.class), new ai.mobiuslab.runtime.RunningGenomes());
        BiPredicate<String, String> permission = policies.labPermission();
        DefaultLabRegistry labs = new DefaultLabRegistry(new NoopLabStore(), WorkspaceTestSupport.monitor(), gp,
                permission, Duration.ofSeconds(10));

        MockLabWorld world = new MockLabWorld(Map.of("p001", "ACGT"));
        Map<String, Supplier<DeviceDriver>> f = new ConcurrentHashMap<>();
        f.put(SimulatedDriver.ID, () -> new SimulatedDriver(world));
        DeviceService devices = new DeviceService(store, new DriverRegistry(f), gp, decisions, labs,
                WorkspaceTestSupport.monitor(), bf.getBeanProvider(IconService.class), Duration.ofHours(8),
                Duration.ofSeconds(10), Duration.ofSeconds(5));
        devBf.addBean("devices", devices);
        DeviceBootstrap.demoDevices().forEach(s -> devices.register(s, Actor.SYSTEM));

        // Master asks for access on behalf of the sub-agent.
        DeviceGrant pending = devices.requestAccess("sim-sample-robot", "sub-1", DeviceGrant.Scope.CONTROL,
                "move samples to sequencer", Actor.agent("master-1"), null);
        assertEquals(DeviceGrant.Status.PENDING, pending.status());
        assertFalse(permission.test("sub-1", "device:sim-sample-robot"));

        // Before approval there is no tool yet; after approval the LAB call goes through labPermission.
        decisions.answer(pending.decisionId(), "approve", Actor.USER);
        assertEquals(DeviceGrant.Status.GRANTED, devices.resolve(pending.id()).status());
        assertTrue(permission.test("sub-1", "device:sim-sample-robot"));

        LabResult ok = labs.invoke("device:sim-sample-robot",
                new LabRequest("req-1", "sub-1", "pick", Map.of("well", "A1"), Duration.ofSeconds(5)));
        assertTrue(ok.ok(), () -> "lab call failed: " + ok.error());
        assertEquals("p001", ok.data().get("picked"));

        // Another agent without a grant stays FORBIDDEN; non-device tools still follow the genome.
        MobiusException e = assertThrows(MobiusException.class, () -> labs.invoke("device:sim-sample-robot",
                new LabRequest("req-2", "sub-2", "status", Map.of(), Duration.ofSeconds(5))));
        assertEquals(ErrorCode.FORBIDDEN, e.code());
        assertFalse(permission.test("sub-1", "python"));

        // Revocation closes the path again.
        devices.revoke(pending.id(), Actor.USER);
        assertFalse(permission.test("sub-1", "device:sim-sample-robot"));
    }
}
