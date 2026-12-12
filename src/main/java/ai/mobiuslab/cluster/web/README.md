# ai.mobiuslab.cluster.web

REST API `/api/cluster` (`ClusterController`), thin over `ClusterService` and `ConnectedClients`.

| Method | Path | Body / result |
|---|---|---|
| GET | `/api/cluster/nodes` | list `LabNode {id, hostname, kind, address, capabilities, hostedDevices, status, lastHeartbeatAt, createdAt, local}` |
| POST | `/api/cluster/nodes/register` | `{hostname, kind, address, capabilities, hostedDevices}` → `LabNode` (idempotent by hostname) |
| POST | `/api/cluster/nodes/{id}/heartbeat` | → `LabNode`; 404 for unknown ids (re-register) |
| GET | `/api/cluster/clients` | list `{id, researcherId, userAgent, remoteAddress, connectedAt}` of live SSE subscribers |
