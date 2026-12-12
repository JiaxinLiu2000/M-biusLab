package ai.mobiuslab.topology;

import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;

/** Persistent, idempotent agent-to-agent messaging with topic subscriptions. */
public interface AgentMessageBus {

    /** Persists and delivers; returns false (delivering nothing) if the messageId was already sent. */
    boolean send(AgentMessage m);

    /** Subscribes to a topic; close the handle to unsubscribe. */
    AutoCloseable subscribe(String topic, Consumer<AgentMessage> handler);

    /** Messages addressed to an agent created at or after since, oldest first. */
    List<AgentMessage> inbox(String agentId, Instant since, int limit);
}
