# ai.mobiuslab.device.web

REST API `/api/devices` (`DeviceController`), thin over `DeviceService`; errors map via the global handler.

| Method | Path | Body / params |
|---|---|---|
| GET | `/api/devices` | — list `DeviceInfo` |
| POST | `/api/devices` | `DeviceSpec` (registered as USER) |
| GET | `/api/devices/{id}` | — `{info, spec}` |
| POST | `/api/devices/{id}/access` | `{agentId, scope: READ|CONTROL, reason, boardId?}` → `DeviceGrant` |
| GET | `/api/devices/grants/{grantId}` | — |
| POST | `/api/devices/grants/{grantId}/resolve` | — apply the answered user decision (idempotent) |
| POST | `/api/devices/grants/{grantId}/revoke` | — |
| POST | `/api/devices/{id}/commands` | `{agentId, command, args, commandId}` → `DeviceCommand` |
| GET | `/api/devices/{id}/commands?cursor=&limit=` | newest first; next cursor = last `seq` |

Stateless; thread-safety is the service's.
