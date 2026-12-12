package ai.mobiuslab.cluster;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.Ids;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** In-memory {@link LabNodeStore} for unit tests. */
final class InMemoryLabNodeStore implements LabNodeStore {

    private final Map<String, LabNode> byId = new LinkedHashMap<>();

    @Override
    public synchronized LabNode upsert(String hostname, NodeKind kind, String address, Map<String, Object> capabilities,
                                       List<Object> hostedDevices, Instant now, Actor actor) {
        LabNode existing = byId.values().stream().filter(n -> n.hostname().equals(hostname)).findFirst().orElse(null);
        LabNode n = new LabNode(existing == null ? Ids.newId("node") : existing.id(), hostname, kind, address,
                capabilities == null ? Map.of() : capabilities, hostedDevices == null ? List.of() : hostedDevices,
                NodeStatus.ONLINE, now, existing == null ? now : existing.createdAt(), false);
        byId.put(n.id(), n);
        return n;
    }

    @Override
    public synchronized Optional<LabNode> find(String id) {
        return Optional.ofNullable(byId.get(id));
    }

    @Override
    public synchronized List<LabNode> list() {
        return byId.values().stream().sorted(Comparator.comparing(LabNode::hostname)).toList();
    }

    @Override
    public synchronized boolean heartbeat(String id, Instant now, Actor actor) {
        LabNode n = byId.get(id);
        if (n == null) {
            return false;
        }
        byId.put(id, new LabNode(n.id(), n.hostname(), n.kind(), n.address(), n.capabilities(), n.hostedDevices(),
                NodeStatus.ONLINE, now, n.createdAt(), false));
        return true;
    }

    @Override
    public synchronized List<LabNode> markOffline(Instant cutoff, Actor actor) {
        List<LabNode> out = new ArrayList<>();
        for (LabNode n : List.copyOf(byId.values())) {
            if (n.status() == NodeStatus.ONLINE && (n.lastHeartbeatAt() == null || n.lastHeartbeatAt().isBefore(cutoff))) {
                byId.put(n.id(), new LabNode(n.id(), n.hostname(), n.kind(), n.address(), n.capabilities(),
                        n.hostedDevices(), NodeStatus.OFFLINE, n.lastHeartbeatAt(), n.createdAt(), false));
                out.add(n);
            }
        }
        return out;
    }
}
