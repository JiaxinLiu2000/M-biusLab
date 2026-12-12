package ai.mobiuslab.topology;

import ai.mobiuslab.common.Ids;

import java.time.Instant;
import java.util.Map;

/** A message between agents; messageId is the idempotency key for delivery. */
public record AgentMessage(String messageId, String traceId, String fromAgentId, String toAgentId, String topic,
                           String edgeId, Map<String, Object> payload, Instant createdAt) {

    public AgentMessage {
        if (messageId == null) {
            messageId = Ids.newId("msg");
        }
        payload = payload == null ? Map.of() : payload;
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }
}
