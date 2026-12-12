package ai.mobiuslab.cluster;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * One computer of the multi-machine lab (researcher workstation, server, GPU box or instrument PC).
 *
 * @param id              node id ("node_...")
 * @param hostname        unique host name (registration is idempotent by it)
 * @param kind            node kind
 * @param address         reachable address (IP or URL), nullable
 * @param capabilities    hardware facts: cpu, ramGb, gpus, os, ...
 * @param hostedDevices   instruments / software hosted on the machine (free-form)
 * @param status          ONLINE / OFFLINE
 * @param lastHeartbeatAt last heartbeat, nullable
 * @param createdAt       registration time
 * @param local           true for the platform server itself
 */
public record LabNode(String id, String hostname, NodeKind kind, String address, Map<String, Object> capabilities,
                      List<Object> hostedDevices, NodeStatus status, Instant lastHeartbeatAt, Instant createdAt,
                      boolean local) {

    /** Copy with the local flag set. */
    public LabNode withLocal(boolean isLocal) {
        return new LabNode(id, hostname, kind, address, capabilities, hostedDevices, status, lastHeartbeatAt, createdAt,
                isLocal);
    }
}
