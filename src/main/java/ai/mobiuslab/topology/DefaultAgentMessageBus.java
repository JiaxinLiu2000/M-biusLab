package ai.mobiuslab.topology;

import ai.mobiuslab.common.Json;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.MonitorEvent;
import ai.mobiuslab.monitor.SourceKind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Message bus: persists each message once (duplicate ids are dropped) and delivers it synchronously to
 * the topic's subscribers on the sender's thread. Handlers must be fast or hand off work themselves.
 */
@Service
public class DefaultAgentMessageBus implements AgentMessageBus {

    private static final Logger log = LoggerFactory.getLogger(DefaultAgentMessageBus.class);

    private final AgentMessageStore store;
    private final MonitorBus monitor;
    private final Map<String, List<Consumer<AgentMessage>>> subscribers = new ConcurrentHashMap<>();

    /** Creates the bus. */
    public DefaultAgentMessageBus(AgentMessageStore store, MonitorBus monitor) {
        this.store = store;
        this.monitor = monitor;
    }

    @Override
    public boolean send(AgentMessage m) {
        if (!store.insertIfAbsent(m)) {
            log.debug("Duplicate message {} dropped", m.messageId());
            return false;
        }
        String source = m.fromAgentId() == null ? "bus" : m.fromAgentId();
        monitor.emit(MonitorEvent.of(SourceKind.TOPOLOGY, source, m.fromAgentId(), EventType.MESSAGE_SENT,
                        "message " + m.messageId() + " on " + m.topic())
                .withTrace(m.traceId(), null, null).withTarget(m.toAgentId() != null ? m.toAgentId() : m.topic())
                .withPayload(Json.write(m.payload())));
        List<Consumer<AgentMessage>> handlers = m.topic() == null ? null : subscribers.get(m.topic());
        if (handlers != null) {
            for (Consumer<AgentMessage> h : handlers) {
                try {
                    h.accept(m);
                    monitor.emit(MonitorEvent.of(SourceKind.TOPOLOGY, m.topic(), m.toAgentId(), EventType.MESSAGE_RECEIVED,
                            "message " + m.messageId() + " delivered").withTrace(m.traceId(), null, null).withTarget(m.toAgentId()));
                } catch (RuntimeException e) {
                    log.warn("Subscriber on {} failed for message {}", m.topic(), m.messageId(), e);
                    monitor.emit(MonitorEvent.of(SourceKind.TOPOLOGY, m.topic(), m.toAgentId(), EventType.TASK_FAIL,
                            "delivery failed: " + e.getMessage()).withTrace(m.traceId(), null, null).withMetrics("FAIL", 0, 0));
                }
            }
        }
        return true;
    }

    @Override
    public AutoCloseable subscribe(String topic, Consumer<AgentMessage> handler) {
        subscribers.computeIfAbsent(topic, t -> new CopyOnWriteArrayList<>()).add(handler);
        return () -> {
            List<Consumer<AgentMessage>> list = subscribers.get(topic);
            if (list != null) {
                list.remove(handler);
            }
        };
    }

    @Override
    public List<AgentMessage> inbox(String agentId, Instant since, int limit) {
        List<AgentMessage> out = store.inbox(agentId, since, limit);
        monitor.emit(MonitorEvent.of(SourceKind.TOPOLOGY, "inbox", agentId, EventType.MESSAGE_RECEIVED,
                "inbox read: " + out.size() + " messages").withTarget(agentId));
        return out;
    }
}
