package ai.mobiuslab.topology;

import ai.mobiuslab.monitor.MonitorBus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static ai.mobiuslab.topology.TopologyTestSupport.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TopologyEngineTest {

    private final TopologyTestSupport.FakeRunner runner = new TopologyTestSupport.FakeRunner();
    private final TopologyTestSupport.MemBoard board = new TopologyTestSupport.MemBoard();
    private final DefaultTransformRegistry transforms = new DefaultTransformRegistry();
    private MonitorBus monitor;
    private DefaultAgentMessageBus bus;
    private DefaultTopologyEngine engine;

    @BeforeEach
    void setUp() {
        monitor = TopologyTestSupport.monitor();
        bus = new DefaultAgentMessageBus(new TopologyTestSupport.MemStore(), monitor);
        engine = new DefaultTopologyEngine(null, runner, bus, board, transforms, monitor, TopologyProperties.defaults());
    }

    @AfterEach
    void tearDown() {
        engine.shutdown();
    }

    private static TeamEdge edge(String id, List<String> from, List<String> to, ActivationPolicy p, boolean async,
                                 Duration timeout, boolean partial, String fallback, List<String> transforms) {
        return new TeamEdge(id, from, to, null, transforms, p, async, timeout, partial, fallback);
    }

    private void load(TeamEdge... edges) {
        engine.load(new TeamTopology("top_1", "team", 1, null, List.of(), List.of(), List.of(edges), Map.of()));
    }

    @Test
    void allBarrierFiresExactlyOncePerTraceUnderConcurrency() throws Exception {
        load(edge("e", List.of("a", "b", "c"), List.of("d"), ActivationPolicy.all(), false, null, false, null, List.of()));
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            for (int i = 0; i < 200; i++) {
                String trace = "t" + i;
                CountDownLatch go = new CountDownLatch(1);
                List<Future<?>> fs = new ArrayList<>();
                for (String a : List.of("a", "b", "c")) {
                    fs.add(pool.submit(() -> {
                        go.await();
                        engine.onAgentCompleted("team", a, trace, Map.of("v", a));
                        return null;
                    }));
                }
                go.countDown();
                for (Future<?> f : fs) {
                    f.get();
                }
            }
        } finally {
            pool.shutdownNow();
        }
        var calls = runner.callsFor("d");
        assertEquals(200, calls.size());
        assertEquals(200, calls.stream().map(c -> c.invocation().traceId()).distinct().count());
        calls.forEach(c -> assertEquals(3, c.invocation().input().size()));
    }

    @Test
    void kOfNFiresOnceAtK() {
        load(edge("e", List.of("a", "b", "c", "d"), List.of("z"), ActivationPolicy.kOfN(2), false, null, false, null, List.of()));
        engine.onAgentCompleted("team", "a", "t", Map.of("x", 1));
        assertEquals(0, runner.callsFor("z").size());
        engine.onAgentCompleted("team", "a", "t", Map.of("x", 1));
        assertEquals(0, runner.callsFor("z").size(), "same upstream twice is not two distinct");
        engine.onAgentCompleted("team", "b", "t", Map.of("x", 2));
        engine.onAgentCompleted("team", "c", "t", Map.of("x", 3));
        engine.onAgentCompleted("team", "d", "t", Map.of("x", 4));
        assertEquals(1, runner.callsFor("z").size());
        assertEquals(java.util.Set.of("a", "b"), runner.callsFor("z").getFirst().invocation().input().keySet());
    }

    @Test
    void batchFiresOnSize() {
        load(edge("e", List.of("a"), List.of("z"), ActivationPolicy.batch(3, null), false, null, false, null, List.of()));
        for (int i = 0; i < 7; i++) {
            engine.onAgentCompleted("team", "a", "t" + i, Map.of("i", i));
        }
        var calls = runner.callsFor("z");
        assertEquals(2, calls.size());
        assertEquals(3, ((List<?>) calls.getFirst().invocation().input().get("items")).size());
    }

    @Test
    void batchFiresOnWindow() throws Exception {
        load(edge("e", List.of("a"), List.of("z"), ActivationPolicy.batch(100, Duration.ofMillis(150)), false, null, false, null, List.of()));
        engine.onAgentCompleted("team", "a", "t1", Map.of("i", 1));
        engine.onAgentCompleted("team", "a", "t2", Map.of("i", 2));
        assertEquals(0, runner.callsFor("z").size());
        await(() -> runner.callsFor("z").size() == 1, 3000);
        assertEquals(2, ((List<?>) runner.callsFor("z").getFirst().invocation().input().get("items")).size());
    }

    @Test
    void duplicateMessageIdNotDeliveredTwice() throws Exception {
        AtomicInteger received = new AtomicInteger();
        try (AutoCloseable sub = bus.subscribe("topic", m -> received.incrementAndGet())) {
            AgentMessage m = new AgentMessage("msg_1", "t", "a", "b", "topic", null, Map.of("k", 1), null);
            assertTrue(bus.send(m));
            assertFalse(bus.send(m));
        }
        assertEquals(1, received.get());
        assertEquals(1, bus.inbox("b", Instant.EPOCH, 10).size());
    }

    @Test
    void redeliveredCompletionDoesNotRerunDownstream() {
        load(edge("e", List.of("a"), List.of("z"), ActivationPolicy.each(), false, null, false, null, List.of()));
        engine.onAgentCompleted("team", "a", "t", Map.of("x", 1));
        engine.onAgentCompleted("team", "a", "t", Map.of("x", 1));
        assertEquals(1, runner.callsFor("z").size());
    }

    @Test
    void timeoutWithAllowPartialFiresPartialPayload() throws Exception {
        load(edge("e", List.of("a", "b"), List.of("z"), ActivationPolicy.all(), false, Duration.ofMillis(100), true, "fb", List.of()));
        engine.onAgentCompleted("team", "a", "t", Map.of("x", 1));
        await(() -> runner.callsFor("z").size() == 1, 3000);
        assertEquals(Map.of("a", Map.of("x", 1)), runner.callsFor("z").getFirst().invocation().input());
        engine.onAgentCompleted("team", "b", "t", Map.of("x", 2));
        assertEquals(1, runner.callsFor("z").size());
        assertEquals(0, runner.callsFor("fb").size());
    }

    @Test
    void timeoutWithoutPartialRoutesToFallback() throws Exception {
        load(edge("e", List.of("a", "b"), List.of("z"), ActivationPolicy.all(), false, Duration.ofMillis(100), false, "fb", List.of()));
        engine.onAgentCompleted("team", "a", "t", Map.of("x", 1));
        await(() -> runner.callsFor("fb").size() == 1, 3000);
        assertEquals(0, runner.callsFor("z").size());
        assertEquals(Map.of("a", Map.of("x", 1)), runner.callsFor("fb").getFirst().invocation().input());
    }

    @Test
    void transformsAppliedInOrder() {
        transforms.register("tag1", p -> append(p, "1"));
        transforms.register("tag2", p -> append(p, "2"));
        load(edge("e", List.of("a"), List.of("z"), ActivationPolicy.each(), false, null, false, null, List.of("merge", "tag1", "tag2")));
        engine.onAgentCompleted("team", "a", "t", Map.of("x", 1));
        Map<String, Object> in = runner.callsFor("z").getFirst().invocation().input();
        assertEquals("12", in.get("trail"));
        assertEquals(1, in.get("x"));
    }

    @Test
    void schemaViolationBlocksFiring() {
        String schema = "{\"type\":\"object\",\"required\":[\"must\"]}";
        load(new TeamEdge("e", List.of("a"), List.of("z"), schema, List.of("merge"), ActivationPolicy.each(), false, null, false, null));
        engine.onAgentCompleted("team", "a", "t1", Map.of("x", 1));
        assertEquals(0, runner.callsFor("z").size());
        engine.onAgentCompleted("team", "a", "t2", Map.of("must", 1));
        assertEquals(1, runner.callsFor("z").size());
    }

    @Test
    void asyncStarWritesProgressAndChains() throws Exception {
        engine.load(JdbcTopologyService.star("team", "m", List.of("s1", "s2")).withIdentity("top_s", 1, null));
        engine.onAgentCompleted("team", "m", "t", Map.of("goal", "g"));
        await(() -> engine.progress("team").size() == 2, 3000);
        assertTrue(engine.progress("team").containsKey("dispatch-s1/s1"));
    }

    private static Map<String, Object> append(Map<String, Object> p, String s) {
        Map<String, Object> out = new LinkedHashMap<>(p);
        out.put("trail", String.valueOf(out.getOrDefault("trail", "")) + s);
        return out;
    }
}
