# ai.mobiuslab.topology

Team collaboration topology, agent messaging and triggers (PLAN.md §5 S6, DESIGN.md §7.1/§10).

## Main classes
- Model: `TeamTopology`, `TeamMember`, `TeamGroup`, `TeamEdge`, `ActivationPolicy` (EACH/ALL/K_OF_N/BATCH), `AgentMessage`, `TopologyState`.
- `TopologyService` / `JdbcTopologyService`: versioned `team_topology` rows; `save` = new DRAFT version after `SafetyGate.require(TOPOLOGY_CHANGE)`; `activate` retires the previous ACTIVE; `rollback` marks ACTIVE as ROLLED_BACK and re-activates its parent. Active version cached in Caffeine.
- `AgentMessageBus` / `DefaultAgentMessageBus` (+ `AgentMessageStore` / `JdbcAgentMessageStore`): `INSERT IGNORE` on unique `message_id` → idempotent delivery; synchronous fan-out to topic subscribers; MESSAGE_SENT / MESSAGE_RECEIVED monitor events.
- `TopologyEngine` / `DefaultTopologyEngine`: routes `onAgentCompleted` along edges. ALL/K_OF_N use per-(team, edge, trace) state with an atomic fired flag (exactly-once); BATCH buffers per edge by size/window; timeouts fire partial, route to fallback, or emit TASK_FAIL. Payload = upstream outputs keyed by agentId → transforms → JSON-schema check. Downstream runs via `AgentRunner` with deterministic invocation/message ids; results land on the `ProgressBoard` (`topology_progress`, key `edgeId/toAgent`) and topic `progress.<teamId>`, then chain onward.
- `TransformRegistry` / `DefaultTransformRegistry`: built-ins `identity`, `merge`, `dedupe`; others register via `register(name, fn)`.
- `TriggerScheduler`: `mount(agentId, TriggerSpec)` / `unmount(agentId)` for SCHEDULED, EVENT, BATCH.
- `TopologyProperties` (`mobius.topology.*`): `sync-run-timeout` (10m), `state-ttl` (2h), `scheduler-threads` (2).

## Dependencies
common (Json, RevisionLog, Actor), monitor, safety (lazy `ObjectProvider<SafetyGate>`), runtime (`AgentRunner`, injected `@Lazy`), genome (`TriggerSpec`), networknt json-schema-validator, Caffeine.

## Threading
Agent runs on virtual threads; timers on a small platform scheduled pool. All shared state uses concurrent maps/atomics; batch locks are never held while running agents. Sync edges block the completing caller until the downstream run finishes (bounded by edge timeout).

## TeamRunner
`TeamRunner.runOnce(topologyId, entryAgentId, input, timeout)` runs one trace through a specific (not necessarily active) version: it loads the topology into `DefaultTopologyEngine.loadIsolated` under key `teamrun:<topologyId>:<traceId>` (same activation semantics as live routing), runs the entry agent, and waits up to `timeout` for every reachable terminal member (no outgoing edges); returns their outputs keyed by agentId (partial on timeout, error if none). Trace id = hash(topologyId, entry, input, process epoch) so invocation ids are deterministic and results are memoised; retries do not re-run agents. `TopologyService` also gained `get(id)` and `discard(id)` (DRAFT → ROLLED_BACK).

`TopologyShapes.pipeline(teamId, master, subs)` builds the initial deployed topology: master dispatches to the first sub-agent (EACH, async), each sub-agent hands off to the next (EACH, sync). Pure function; persist with `TopologyService.save`.

## Root input (`_input`)
Downstream members used to receive only upstream outputs keyed by agent id. `DefaultTopologyEngine.setRootInput(teamId, traceId, input)` records a trace's original task input (first registration wins; Caffeine, `stateTtl`); every edge firing of that trace then carries it as `DefaultTopologyEngine.ROOT_INPUT_KEY` (`"_input"`, first key) next to the upstream outputs, through EACH/ALL/K_OF_N/BATCH merges. It is added after transforms and payload-schema validation (schemas and transforms see only upstream outputs), and stripped from agent outputs before routing so it never nests. `TeamRunner` registers the task input for every run, so the 2nd, 3rd… pipeline members see the task. Terminal outputs (the referee's input) are the members' own outputs, unchanged — every deployed sub-agent carries `params.outputSchema`, so the last member still emits the contract fields.
