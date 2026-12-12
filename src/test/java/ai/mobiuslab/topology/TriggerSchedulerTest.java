package ai.mobiuslab.topology;

import ai.mobiuslab.genome.TriggerSpec;
import ai.mobiuslab.monitor.MonitorBus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static ai.mobiuslab.topology.TopologyTestSupport.await;
import static org.junit.jupiter.api.Assertions.assertEquals;

class TriggerSchedulerTest {

    private final TopologyTestSupport.FakeRunner runner = new TopologyTestSupport.FakeRunner();
    private final MonitorBus monitor = TopologyTestSupport.monitor();
    private final DefaultAgentMessageBus bus = new DefaultAgentMessageBus(new TopologyTestSupport.MemStore(), monitor);
    private final TriggerScheduler scheduler = new TriggerScheduler(runner, bus, monitor, TopologyProperties.defaults());

    @AfterEach
    void tearDown() {
        scheduler.shutdown();
    }

    private void send(String id, String topic) {
        bus.send(new AgentMessage(id, "t", "x", null, topic, null, Map.of("id", id), null));
    }

    @Test
    void eventTriggerRunsOncePerMessage() throws Exception {
        scheduler.mount("a", new TriggerSpec(TriggerSpec.Kind.EVENT, null, "news", 0, null));
        send("m1", "news");
        send("m1", "news");
        send("m2", "news");
        await(() -> runner.callsFor("a").size() == 2, 3000);
        Thread.sleep(100);
        assertEquals(2, runner.callsFor("a").size());
    }

    @Test
    void batchTriggerOnSizeAndWindow() throws Exception {
        scheduler.mount("a", new TriggerSpec(TriggerSpec.Kind.BATCH, null, "q", 2, Duration.ofMillis(150)));
        send("m1", "q");
        send("m2", "q");
        await(() -> runner.callsFor("a").size() == 1, 3000);
        send("m3", "q");
        await(() -> runner.callsFor("a").size() == 2, 3000);
        assertEquals(1, ((List<?>) runner.callsFor("a").get(1).invocation().input().get("items")).size());
    }

    @Test
    void scheduledAndRemountReplaces() throws Exception {
        scheduler.mount("a", new TriggerSpec(TriggerSpec.Kind.SCHEDULED, Duration.ofMillis(50), null, 0, null));
        await(() -> runner.callsFor("a").size() >= 2, 3000);
        scheduler.mount("a", new TriggerSpec(TriggerSpec.Kind.EVENT, null, "e", 0, null));
        Thread.sleep(100);
        int n = runner.callsFor("a").size();
        Thread.sleep(200);
        assertEquals(n, runner.callsFor("a").size());
        assertEquals(TriggerSpec.Kind.EVENT, scheduler.mounted("a").kind());
    }
}
