package ai.mobiuslab.cluster;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MasterTestSpans;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Lab node registration, heartbeats and the offline sweep. */
class ClusterServiceTest {

    /** Clock that tests can move forward. */
    static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-10-17T20:00:00Z");

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private final InMemoryLabNodeStore store = new InMemoryLabNodeStore();
    private final MasterTestSpans bus = new MasterTestSpans();
    private final MutableClock clock = new MutableClock();
    private final ClusterService cluster = new ClusterService(store, bus, clock);

    private ClusterService.Registration reg(String host, String kind) {
        return new ClusterService.Registration(host, kind, "10.0.0.7",
                Map.of("cpu", 32, "ramGb", 128, "gpus", List.of("RTX 4090"), "os", "Linux"), List.of("Illumina MiSeq"));
    }

    @Test
    void registrationIsIdempotentByHostname() {
        LabNode a = cluster.register(reg("gpu-box", "GPU_SERVER"), Actor.SYSTEM);
        LabNode b = cluster.register(reg("GPU-BOX", "gpu_server"), Actor.SYSTEM);
        assertThat(b.id()).isEqualTo(a.id());
        assertThat(cluster.nodes()).hasSize(1);
        assertThat(b.kind()).isEqualTo(NodeKind.GPU_SERVER);
        assertThat(b.hostedDevices()).containsExactly("Illumina MiSeq");
        assertThatThrownBy(() -> cluster.register(reg("x", "TOASTER"), Actor.SYSTEM)).isInstanceOf(MobiusException.class);
    }

    @Test
    void sweepMarksSilentNodesOfflineAndHeartbeatRevivesThem() {
        LabNode quiet = cluster.register(reg("bench-pc", "INSTRUMENT_PC"), Actor.SYSTEM);
        LabNode alive = cluster.register(reg("alice-laptop", "WORKSTATION"), Actor.SYSTEM);
        clock.now = clock.now.plus(Duration.ofSeconds(20));
        cluster.heartbeat(alive.id(), Actor.SYSTEM);
        clock.now = clock.now.plus(Duration.ofSeconds(15));
        cluster.sweep();

        assertThat(store.find(quiet.id()).orElseThrow().status()).isEqualTo(NodeStatus.OFFLINE);
        assertThat(store.find(alive.id()).orElseThrow().status()).isEqualTo(NodeStatus.ONLINE);
        assertThat(bus.events).anyMatch(e -> e.type() == EventType.STATE_CHANGE && e.summary().contains("bench-pc OFFLINE"));

        cluster.heartbeat(quiet.id(), Actor.SYSTEM);
        assertThat(store.find(quiet.id()).orElseThrow().status()).isEqualTo(NodeStatus.ONLINE);
        assertThatThrownBy(() -> cluster.heartbeat("node_missing", Actor.SYSTEM)).isInstanceOf(MobiusException.class);
    }
}
