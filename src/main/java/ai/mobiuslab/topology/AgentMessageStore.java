package ai.mobiuslab.topology;

import java.time.Instant;
import java.util.List;

/** Persistence for agent messages (unique messageId). */
public interface AgentMessageStore {

    /** Inserts unless the messageId exists; true when inserted. */
    boolean insertIfAbsent(AgentMessage m);

    /** Messages for an agent since a time, oldest first. */
    List<AgentMessage> inbox(String agentId, Instant since, int limit);
}
