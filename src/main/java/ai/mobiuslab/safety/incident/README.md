# ai.mobiuslab.safety.incident

Incident desk and project halt ("caution tape").

- `SafetyIncidentService` — subscribes to the MonitorBus on startup. Gate `SAFETY_VERDICT` events with decision DENY by
  an `AGENT` actor become incidents (idempotent by proposal id): rule hits → WARN, no rule hits → INFO; ≥3 DENYs from one
  agent within 10 min or any rule in `CRITICAL_RULES` (`secret.*`, `path.protected`, `path.escape.*`,
  `device.outside-catalog`, `data.held-out`) → CRITICAL. Referee `USER_ESCALATION` events mentioning `FREEZE_LINEAGE` → WARN.
  INFO/WARN post a `[SAFETY]` SYSTEM message into the project conversation (master inbox context) and emit
  `SAFETY_VERDICT` (+ `USER_ESCALATION` for WARN) from source `safety.incident`. CRITICAL calls `ProjectHaltService.halt`.
  `openContext` feeds open incidents to `SafetyChatService`.
- `ProjectHaltService` — `halt` (idempotent, per-project lock): flag in DB (`project_halt`) + `HaltGuard`, stop the team
  topology, unmount project agents' triggers, stop RUNNING evolution runs (remembered in `stoppedRuns`), open a
  DecisionService request (Resume / Keep halted / Roll back last change), emit `SAFETY_VERDICT` "HALT project …" with payload
  {incidentId, severity, reason, …}. `resume` (USER only, else FORBIDDEN): clear flag, start topology, re-mount triggers from
  active genomes, restart stopped runs, resolve the incident, emit "RESUME project …".
- `HaltGuard` — in-memory halted set loaded from the DB; maps agent → project by walking parents up to `master-<projectId>`.
  Used (via `@Lazy` setter injection) by `DefaultAgentRunner.run`, `DeviceService.execute` and `DefaultLlmGateway`
  (master agents may still call the LLM so the user can talk to them). Refusal = `SAFETY_DENIED`.
- `HaltActions` / `SpringHaltActions` — side effects on topology, triggers, evolution, conversation, decisions (all
  collaborators resolved lazily through `ObjectProvider`).
- `IncidentStore` / `JdbcIncidentStore` — tables `safety_incident`, `project_halt` (V21); writes go to the RevisionLog.
- `ProjectAgents` / `RepositoryProjectAgents` — agent parent lookups and genome → agent.

Threading: monitor events are handled on virtual threads; halt/resume are serialized per project; the guard is lock-free.
Halt decision: `ProjectHaltService.decide(projectId, answer, note)` (also applied by a virtual-thread watcher that awaits the
board decision; re-armed on startup for halted projects). Idempotent: once resumed, further answers are no-ops.
"Resume" → resume; "Roll back last change" → `HaltActions.rollbackLast` rolls back the latest genome activation of the
offending agent (or all project agents for manual halts) and the latest team topology activation found in the RevisionLog
within [incident − 10 min, incident], then resumes with the result (or "nothing rolled back") as the incident note;
"Keep halted" → acknowledges the incident only.
Critical rules: built-in `CRITICAL_RULES` plus every rule with `critical: true` in the live rule set (`default-rules.yml`
flags the secret rules). `HardRuleEngine` emits `data.held-out` (critical) when an AGENT proposal's target/content
names a referee table, reads `FROM ref_*`, or uses a `/referee/` path or referee/held-out API path (see rules README).
