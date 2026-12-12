# ai.mobiuslab.safety.web

`SafetyController` — REST under `/api/safety`, user-facing:
`GET/PUT /policy`, `GET/PUT /settings`, `GET/POST /chat`, `POST /chat/{id}/apply-proposal`,
`GET /verdicts?cursor=&limit=` (keyset by id, newest first; `nextCursor` null when exhausted).
All writes are performed as `Actor.USER`. Stateless.

`IncidentController` — `GET /incidents?projectId=&status=&limit=`, `POST /incidents` {projectId, agentId, severity, message,
recommendedAction}, `POST /incidents/{id}/ack` {note}, `GET /halt/{projectId}`, `POST /halt/{projectId}` {reason} (raises a
CRITICAL incident → halt), `POST /halt/{projectId}/resume` {note}, `POST /halt/{projectId}/decide` {answer: Resume | Keep halted | Roll back last change, note}
(idempotent). All as `Actor.USER`.
