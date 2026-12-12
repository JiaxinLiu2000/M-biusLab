package ai.mobiuslab.cluster.web;

import ai.mobiuslab.cluster.ClusterService;
import ai.mobiuslab.cluster.ConnectedClients;
import ai.mobiuslab.cluster.LabNode;
import ai.mobiuslab.common.Actor;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** REST API of the multi-computer lab: nodes, registration, heartbeats and connected browsers. */
@RestController
@RequestMapping("/api/cluster")
public class ClusterController {

    private static final Actor NODE_AGENT = new Actor(Actor.Kind.SYSTEM, "lab-node-agent");

    private final ClusterService cluster;
    private final ConnectedClients clients;

    /** Creates the controller. */
    public ClusterController(ClusterService cluster, ConnectedClients clients) {
        this.cluster = cluster;
        this.clients = clients;
    }

    /** All lab nodes with their status. */
    @GetMapping("/nodes")
    public List<LabNode> nodes() {
        return cluster.nodes();
    }

    /** Registers a node (idempotent by hostname). */
    @PostMapping("/nodes/register")
    public LabNode register(@RequestBody ClusterService.Registration req) {
        return cluster.register(req, NODE_AGENT);
    }

    /** Heartbeat of a registered node. */
    @PostMapping("/nodes/{id}/heartbeat")
    public LabNode heartbeat(@PathVariable String id) {
        return cluster.heartbeat(id, NODE_AGENT);
    }

    /** Browsers currently subscribed to the live monitor stream. */
    @GetMapping("/clients")
    public List<ConnectedClients.Client> clients() {
        return clients.list();
    }
}
