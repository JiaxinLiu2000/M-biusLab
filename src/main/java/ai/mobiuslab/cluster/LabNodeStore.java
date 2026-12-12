package ai.mobiuslab.cluster;

import ai.mobiuslab.common.Actor;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Persistence of lab nodes. */
public interface LabNodeStore {

    /** Inserts or updates the node with this hostname (keeps its id), marks it ONLINE with a fresh heartbeat. */
    LabNode upsert(String hostname, NodeKind kind, String address, Map<String, Object> capabilities,
                   List<Object> hostedDevices, Instant now, Actor actor);

    /** Node by id. */
    Optional<LabNode> find(String id);

    /** All nodes ordered by hostname. */
    List<LabNode> list();

    /** Records a heartbeat (status ONLINE); false when the node does not exist. */
    boolean heartbeat(String id, Instant now, Actor actor);

    /** Marks ONLINE nodes whose last heartbeat is before {@code cutoff} OFFLINE and returns them. */
    List<LabNode> markOffline(Instant cutoff, Actor actor);
}
