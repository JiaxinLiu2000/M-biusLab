package ai.mobiuslab.topology;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.MobiusProperties;
import ai.mobiuslab.monitor.AsyncMonitorBus;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.MonitorRepository;
import ai.mobiuslab.runtime.AgentInvocation;
import ai.mobiuslab.runtime.AgentRunResult;
import ai.mobiuslab.runtime.AgentRunner;
import org.mockito.Mockito;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

/** In-memory fakes shared by topology unit tests. */
final class TopologyTestSupport {

    private TopologyTestSupport() {
    }

    /** Monitor bus backed by a mocked repository. */
    static MonitorBus monitor() {
        MobiusProperties props = new MobiusProperties("test", ".", null, null, new MobiusProperties.Monitor(100_000, 500, Duration.ofMillis(200), 1000), null);
        return new AsyncMonitorBus(Mockito.mock(MonitorRepository.class), props);
    }

    /** Thread-safe in-memory message store. */
    static final class MemStore implements AgentMessageStore {
        final Map<String, AgentMessage> rows = new ConcurrentHashMap<>();

        @Override
        public boolean insertIfAbsent(AgentMessage m) {
            return rows.putIfAbsent(m.messageId(), m) == null;
        }

        @Override
        public List<AgentMessage> inbox(String agentId, Instant since, int limit) {
            return rows.values().stream().filter(m -> agentId.equals(m.toAgentId()))
                    .filter(m -> !m.createdAt().isBefore(since)).limit(limit).toList();
        }
    }

    /** Thread-safe in-memory progress board. */
    static final class MemBoard implements ProgressBoard {
        final Map<String, Map<String, Object>> teams = new ConcurrentHashMap<>();

        @Override
        public void put(String teamId, String key, Object value, Actor actor) {
            teams.computeIfAbsent(teamId, t -> new ConcurrentHashMap<>()).put(key, value);
        }

        @Override
        public Map<String, Object> all(String teamId) {
            return Map.copyOf(teams.getOrDefault(teamId, Map.of()));
        }
    }

    /** Records invocations; idempotent per invocation id like the real runner. */
    static final class FakeRunner implements AgentRunner {
        record Call(String agentId, AgentInvocation invocation) {
        }

        final List<Call> calls = new CopyOnWriteArrayList<>();
        final Map<String, AgentRunResult> done = new ConcurrentHashMap<>();

        @Override
        public AgentRunResult run(String agentId, AgentInvocation inv) {
            return done.computeIfAbsent(inv.invocationId(), id -> {
                calls.add(new Call(agentId, inv));
                return new AgentRunResult(id, agentId, "g", AgentRunResult.Status.OK, Map.of("ranBy", agentId), 0, 1, null);
            });
        }

        @Override
        public AgentRunResult runGenome(String genomeId, AgentInvocation inv) {
            return run(genomeId, inv);
        }

        List<Call> callsFor(String agentId) {
            return calls.stream().filter(c -> c.agentId().equals(agentId)).toList();
        }
    }

    /** Polls until the condition holds or fails after the timeout. */
    static void await(BooleanSupplier cond, long millis) throws InterruptedException {
        long end = System.currentTimeMillis() + millis;
        while (!cond.getAsBoolean()) {
            if (System.currentTimeMillis() > end) {
                throw new AssertionError("condition not met within " + millis + "ms");
            }
            Thread.sleep(10);
        }
    }
}
