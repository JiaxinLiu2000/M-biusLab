package ai.mobiuslab.cluster;

import ai.mobiuslab.common.Ids;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/** Live registry of browsers connected to the monitor SSE stream (any computer in the lab). */
@Component
public class ConnectedClients {

    /** One connected browser / client. */
    public record Client(String id, String researcherId, String userAgent, String remoteAddress, Instant connectedAt) {
    }

    private final Map<String, Client> clients = new ConcurrentHashMap<>();

    /** Registers a subscriber and returns its id (pass it to {@link #disconnected}). */
    public String connected(String researcherId, String userAgent, String remoteAddress) {
        Client c = new Client(Ids.newId("cli"), researcherId, userAgent, remoteAddress, Instant.now());
        clients.put(c.id(), c);
        return c.id();
    }

    /** Removes a subscriber (idempotent). */
    public void disconnected(String clientId) {
        if (clientId != null) {
            clients.remove(clientId);
        }
    }

    /** Active subscribers, oldest first. */
    public List<Client> list() {
        return clients.values().stream().sorted(Comparator.comparing(Client::connectedAt)).toList();
    }
}
