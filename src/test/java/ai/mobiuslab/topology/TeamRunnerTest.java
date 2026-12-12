package ai.mobiuslab.topology;

import ai.mobiuslab.monitor.MonitorBus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** TeamRunner executes one trace through a specific topology version and merges terminal outputs. */
class TeamRunnerTest {

    private final TopologyTestSupport.FakeRunner runner = new TopologyTestSupport.FakeRunner();
    private final MonitorBus monitor = TopologyTestSupport.monitor();
    private final DefaultTopologyEngine engine = new DefaultTopologyEngine(null, runner,
            new DefaultAgentMessageBus(new TopologyTestSupport.MemStore(), monitor), new TopologyTestSupport.MemBoard(),
            new DefaultTransformRegistry(), monitor, TopologyProperties.defaults());

    @AfterEach
    void tearDown() {
        engine.shutdown();
    }

    @Test
    void returnsMergedTerminalOutputsOfAllBarrierTopologyAndIsIdempotent() {
        // a -> {b, c} on an ALL edge; b and c are the terminal members
        TeamTopology t = new TeamTopology("top_9", "teamX", 3, null,
                List.of(new TeamMember("a", "lead", null, null), new TeamMember("b", "w", null, "a"),
                        new TeamMember("c", "w", null, "a")),
                List.of(),
                List.of(new TeamEdge("e1", List.of("a"), List.of("b", "c"), null, List.of(), ActivationPolicy.all(),
                        true, null, false, null)),
                Map.of());
        TopologyService topologies = Mockito.mock(TopologyService.class);
        Mockito.when(topologies.get("top_9")).thenReturn(t);
        TeamRunner teamRunner = new TeamRunner(topologies, engine, runner, monitor);

        Map<String, Object> out = teamRunner.runOnce("top_9", "a", Map.of("q", 1), Duration.ofSeconds(5));
        assertEquals(Map.of("b", Map.of("ranBy", "b"), "c", Map.of("ranBy", "c")), out);

        Map<String, Object> again = teamRunner.runOnce("top_9", "a", Map.of("q", 1), Duration.ofSeconds(5));
        assertEquals(out, again);
        assertEquals(1, runner.callsFor("a").size());
        assertEquals(1, runner.callsFor("b").size());
        assertEquals(1, runner.callsFor("c").size());
    }

    @Test
    void barrierJoinWaitsForAllUpstreams() {
        TeamTopology t = new TeamTopology("top_10", "teamY", 1, null,
                List.of(new TeamMember("a", "lead", null, null), new TeamMember("b", "w", null, null),
                        new TeamMember("c", "w", null, null)),
                List.of(),
                List.of(new TeamEdge("e1", List.of("a"), List.of("b"), null, List.of(), ActivationPolicy.each(),
                                true, null, false, null),
                        new TeamEdge("e2", List.of("a", "b"), List.of("c"), null, List.of(), ActivationPolicy.all(),
                                true, null, false, null)),
                Map.of());
        TopologyService topologies = Mockito.mock(TopologyService.class);
        Mockito.when(topologies.get("top_10")).thenReturn(t);
        Map<String, Object> out = new TeamRunner(topologies, engine, runner, monitor)
                .runOnce("top_10", "a", Map.of(), Duration.ofSeconds(5));
        assertEquals(Map.of("c", Map.of("ranBy", "c")), out);
        assertEquals(1, runner.callsFor("c").size());
    }

    @Test
    void rootInputReachesSecondAndThirdPipelineMembers() {
        // a -> b -> c pipeline; b and c must see the original task next to their upstream output
        TeamTopology t = new TeamTopology("top_11", "teamZ", 1, null,
                List.of(new TeamMember("a", "lead", null, null), new TeamMember("b", "w", null, null),
                        new TeamMember("c", "w", null, null)),
                List.of(),
                List.of(new TeamEdge("e1", List.of("a"), List.of("b"), null, List.of(), ActivationPolicy.each(),
                                true, null, false, null),
                        new TeamEdge("e2", List.of("b"), List.of("c"), null, List.of(), ActivationPolicy.each(),
                                true, null, false, null)),
                Map.of());
        TopologyService topologies = Mockito.mock(TopologyService.class);
        Mockito.when(topologies.get("top_11")).thenReturn(t);
        Map<String, Object> task = Map.of("question", "Which gel lane is the ladder?");
        Map<String, Object> out = new TeamRunner(topologies, engine, runner, monitor)
                .runOnce("top_11", "a", task, Duration.ofSeconds(5));

        Map<String, Object> bIn = runner.callsFor("b").getFirst().invocation().input();
        assertEquals(task, bIn.get(DefaultTopologyEngine.ROOT_INPUT_KEY));
        assertEquals(Map.of("ranBy", "a"), bIn.get("a"));
        Map<String, Object> cIn = runner.callsFor("c").getFirst().invocation().input();
        assertEquals(task, cIn.get(DefaultTopologyEngine.ROOT_INPUT_KEY));
        assertEquals(Map.of("ranBy", "b"), cIn.get("b"));
        // the terminal member's own output (its contract fields) is returned untouched, without _input
        assertEquals(Map.of("c", Map.of("ranBy", "c")), out);
    }
}
