package ai.mobiuslab.topology;

import ai.mobiuslab.common.Json;
import com.fasterxml.jackson.core.type.TypeReference;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** MySQL agent_message store; INSERT IGNORE on the unique message_id gives idempotent delivery. */
@Repository
public class JdbcAgentMessageStore implements AgentMessageStore {

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() { };

    private final JdbcClient jdbc;

    /** Creates the store. */
    public JdbcAgentMessageStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean insertIfAbsent(AgentMessage m) {
        return jdbc.sql("""
                        INSERT IGNORE INTO agent_message (message_id, trace_id, from_agent_id, to_agent_id, topic, edge_id, payload, status, created_at)
                        VALUES (:id, :trace, :from, :to, :topic, :edge, :payload, 'SENT', :at)""")
                .param("id", m.messageId())
                .param("trace", m.traceId())
                .param("from", m.fromAgentId())
                .param("to", m.toAgentId())
                .param("topic", m.topic())
                .param("edge", m.edgeId())
                .param("payload", Json.write(m.payload()))
                .param("at", Timestamp.from(m.createdAt()))
                .update() == 1;
    }

    @Override
    public List<AgentMessage> inbox(String agentId, Instant since, int limit) {
        return jdbc.sql("""
                        SELECT message_id, trace_id, from_agent_id, to_agent_id, topic, edge_id, payload, created_at
                        FROM agent_message WHERE to_agent_id = :to AND created_at >= :since
                        ORDER BY created_at, id LIMIT :limit""")
                .param("to", agentId)
                .param("since", Timestamp.from(since == null ? Instant.EPOCH : since))
                .param("limit", Math.max(1, Math.min(limit, 1000)))
                .query((rs, i) -> new AgentMessage(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), Json.read(rs.getString(7), MAP), rs.getTimestamp(8).toInstant()))
                .list();
    }
}
