# ai.mobiuslab.cluster

The multi-computer lab. The backend is the single platform server; any number of browsers on any computer connect
to it and see the same live state over the monitor SSE stream. Lab machines (GPU servers, instrument PCs,
workstations) register as nodes so the platform shows where work and devices live.

## Responsibilities
- **Nodes** (`ClusterService`, `JdbcLabNodeStore`, table `lab_node`): kind `WORKSTATION|SERVER|GPU_SERVER|INSTRUMENT_PC`,
  address, `capabilities` JSON (`cpu`, `ramGb`, `gpus`, `os`), `hosted_devices` JSON, status `ONLINE|OFFLINE`,
  `last_heartbeat_at`, audit columns, soft delete, RevisionLog. Registration is idempotent by (lower-cased) hostname
  (`INSERT … ON DUPLICATE KEY UPDATE`; the id never changes).
- **Liveness**: `@Scheduled` sweep every 10 s marks nodes OFFLINE after 30 s without heartbeat (compare-and-set
  update) and emits `STATE_CHANGE` monitor events (`sourceKind SYSTEM`, `sourceId cluster`, payload
  `{nodeId, hostname, kind, status}`). Coming (back) ONLINE emits the same event type.
- **Local server**: on `ApplicationReadyEvent` the platform registers itself (kind SERVER, hostname, cores, RAM, OS)
  and heartbeats itself in every sweep; `GET /api/cluster/nodes` flags it `local: true`.
- **Connected clients** (`ConnectedClients`): `api.MonitorController` registers every SSE subscriber (researcher
  id, user agent, remote address, connected since) and removes it on completion/timeout/error.
- **CORS** (`LanCorsConfig`): `/api/**` allows the origin patterns in `mobius.cors.origins` (comma-separated,
  default `http://localhost:55173`).

## LAN usage
1. Start the backend with `--server.address=0.0.0.0` (or `SERVER_ADDRESS=0.0.0.0`) so other machines can reach it.
2. Open `http://<server-ip>:58080` (or the frontend dev server) from any computer; pick your researcher identity in the
   UI (sent as `X-Mobius-Researcher`).
3. For a dev frontend on another origin set e.g. `--mobius.cors.origins=http://localhost:55173,http://192.168.*:55173`.
4. On each lab machine run `scripts/lab-node-agent.sh` (see `scripts/README.md`) to register it and send heartbeats.

## Thread safety
`ClusterService` holds only a volatile local node id; status transitions are atomic SQL updates. `ConnectedClients`
is a `ConcurrentHashMap`.
