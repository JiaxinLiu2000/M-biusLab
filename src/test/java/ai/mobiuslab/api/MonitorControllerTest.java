package ai.mobiuslab.api;

import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.MonitorEvent;
import ai.mobiuslab.monitor.MonitorRepository;
import ai.mobiuslab.monitor.MonitorStats;
import ai.mobiuslab.monitor.SourceKind;
import ai.mobiuslab.monitor.Span;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;

/** SSE stream delivers emitted events to a subscriber and honours filters. */
class MonitorControllerTest {

    /** Minimal in-memory bus. */
    static final class StubBus implements MonitorBus {
        final List<Consumer<MonitorEvent>> listeners = new CopyOnWriteArrayList<>();

        @Override
        public void emit(MonitorEvent event) {
            listeners.forEach(l -> l.accept(event));
        }

        @Override
        public Span start(SourceKind kind, String sourceId, String agentId, String summary) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void flow(SourceKind kind, String fromId, String toId, String agentId, String edgeId, Object payload) {
        }

        @Override
        public AutoCloseable subscribe(Consumer<MonitorEvent> listener) {
            listeners.add(listener);
            return () -> listeners.remove(listener);
        }

        @Override
        public List<MonitorEvent> recent(int limit) {
            return List.of();
        }

        @Override
        public MonitorStats stats() {
            return new MonitorStats();
        }
    }

    @Test
    void streamDeliversEmittedEvent() throws Exception {
        StubBus bus = new StubBus();
        ApiProperties props = new ApiProperties(Duration.ofSeconds(15), Duration.ofSeconds(30), 100, null, null, 0);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new MonitorController(bus, mock(MonitorRepository.class), props))
                .build();
        MvcResult result = mvc.perform(get("/api/monitor/stream").param("agentId", "agt_1"))
                .andExpect(request().asyncStarted()).andReturn();
        assertThat(bus.listeners).hasSize(1);

        bus.emit(MonitorEvent.of(SourceKind.AGENT, "agt_2", "agt_2", EventType.LOG, "filtered-out"));
        bus.emit(MonitorEvent.of(SourceKind.AGENT, "agt_1", "agt_1", EventType.TOOL_CALL, "hello-sse"));

        String body = "";
        long deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline) {
            body = result.getResponse().getContentAsString();
            if (body.contains("hello-sse")) {
                break;
            }
            Thread.sleep(20);
        }
        assertThat(body).contains("event:TOOL_CALL").contains("hello-sse").doesNotContain("filtered-out");
    }
}
