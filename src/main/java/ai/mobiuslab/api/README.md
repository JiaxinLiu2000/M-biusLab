# ai.mobiuslab.api

Cross-cutting REST layer (PLAN §5 S9).

## Main classes
- `GlobalExceptionHandler` — `MobiusException` → `ErrorCode.httpStatus()`, body `{code, message, traceId}`; validation/binding errors → 400; missing `X-Conversation-Token` → 403; anything else → 500 (logged at ERROR).
- `MonitorController` — `GET /api/monitor/stream` (SSE; filters `agentId`, `types` comma list, `sourceKind`; heartbeat comment every 15 s), `/recent?limit=`, `/trace/{traceId}`, `/agents/{agentId}?since=&limit=` (keyset on ts), `/stats`.
- `UsageController` — `GET /api/usage`.
- `MemoryGraphController` — `GET /api/memory/graph?scope=&groupId=&ownerAgentId=`.
- `WorkspaceController` — `GET /api/workspace/files?area=&agentId=&dir=`, `GET /api/workspace/file?area=&agentId=&path=` (UTF-8 text preview up to 256 KB; binary → metadata only).
- `TaskController` — `/api/tasks/{boardId}`: `GET`, `GET /events?after=`, `POST /items`, `POST /items/{id}/start|complete|fail|strike-replace`, `POST|DELETE /conversation`, `POST /restructure` and `POST /archive-completed` (header `X-Conversation-Token`).
- `DecisionController` — `GET /api/decisions/open`, `POST /api/decisions/{id}/answer`.
- `HealthController` — `GET /api/health`: version, DB ping, Qdrant `/readyz` (2 s), Docker (cached 60 s), `providers.claudeCli` (whether the local Claude CLI is configured; there are no API keys).
- `ApiProperties` (`mobius.api.*`: sse-heartbeat, sse-timeout, sse-queue-capacity, health-probe-timeout, docker-cache-ttl, file-preview-bytes).

## Dependencies
Interfaces only: `MonitorBus`, `MonitorRepository`, `UsageReport`, `MemoryService`, `WorkspaceManager`, `TaskBoard`, `DecisionService`.

## Threading
Controllers are stateless. Each SSE subscriber has a bounded queue drained by its own virtual thread, so slow clients never block `MonitorBus.emit` (overflow drops events for that client only); the subscription is closed on completion, timeout or error.

## Aggregation
- `AgentController`: `GET /api/agents/{id}` (record, status, icon, active genome, per-node stats from `MonitorStats` keyed `agentId/geneId`, lineage) and `GET /api/agents/{id}/genomes`.
- `CanvasController`: `GET /api/canvas/{projectId}` (agents, hierarchy + topology edges, lab tools / devices / memory stores / workspaces with icon ids, permission edges, last 50 agent messages). Devices and icons are optional (`ObjectProvider`).
