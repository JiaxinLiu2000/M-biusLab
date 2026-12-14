# runtime

Executes an agent's genome graph once, idempotently per invocation id.

| Class | Purpose |
|---|---|
| `AgentRunner` / `DefaultAgentRunner` | Idempotent on `invocationId` (`agent_run` unique key; finished → stored result; concurrent duplicates wait, in-process via futures, cross-process via DB polling). One `SourceKind.AGENT` span per run; all exceptions mapped to FAILED / TIMEOUT (run deadline) / DENIED (FORBIDDEN, SAFETY_DENIED, NEEDS_USER_DECISION). |
| `GraphExecutor` | DAG validation (cycle → VALIDATION), topological order, conditional edges `key == value` / `key != value`, skipping of inactive branches, one `SourceKind.NODE` span per node (`agentId/geneId`), `monitor.flow` per active edge, per-node timeout (`config.timeoutMs`, default 120000) on virtual threads (run under the node span via `Span.callWithParent`, so nested spans share the invocation trace), `config.onError` = `fail` / `skip` / `fallback` (`config.fallback`). Output = merged OUTPUT node values, else last node. |
| Sealed runs | Input key `AgentInvocation.SEALED_KEY` (`"__sealed"`) = true: the key is stripped before nodes see the input, `monitor.flow` payloads are null and span summaries read `sealed`, and `agent_run.input`/`output` store `{"sealed":true}` (an idempotent replay therefore returns that marker, not the real output). |
| `Node`, `NodeOutput`, `NodeContext` | Node SPI. |
| `CodeFunction`, `CodeFunctionRegistry`, `BuiltinCodeFunctions` | Named Java functions for CODE nodes: `text.template`, `json.pick`, `collect.merge`, `score.threshold`. |
| `RunningGenomes` | Reference-counted authorisation for the genome a run is executing: `DefaultAgentRunner.runGenome` registers the candidate's own `permissions` for the duration of the run, and `wiring.GenomeDrivenPolicies` consults it so an evolution candidate may use the labs it declares even though it is not the active genome. |
| `AgentRunRepository` | `agent_run` log (`V8__runtime.sql`). |
| `RuntimeProperties` | `mobius.runtime.run-timeout` (10m), `duplicate-wait` (10m), `duplicate-poll-interval` (500ms). |
| `node.*` | INPUT/OUTPUT pass-through, LLM (PromptLibrary + LlmGateway, default vars `role`/`description` from the genome and `input` = JSON of the node input unless input or `config.vars` override, `config.jsonSchema` → structured; plain replies give `{outputKey\|text: content}` plus the top-level fields of a JSON-object reply, fenced or not, without overwriting), DECISION (`config.questions` → flattened answers `{id, id_confidence}` over the input), CODE, TOOL/LAB (permission check → LabRegistry), MEMORY_READ/WRITE, SUBAGENT_CALL (depth ≤ 4 via input key `__depth`). |

Dependencies: `GenomeService`, `LlmGateway`, `PromptLibrary`, `MemoryService`, `LabRegistry`, `MonitorBus`, `ObjectProvider<AgentRunner>` (sub-agent calls).
Threading: beans are stateless; each node runs on its own virtual thread; in-flight runs tracked in a `ConcurrentHashMap`.

Halt: `DefaultAgentRunner.run` refuses agents of a halted project (`SAFETY_DENIED`) via the optional `safety.incident.HaltGuard`.

Root input in teams: when the node input contains `_input` (the topology's original task), `LlmNode` renders `{{input}}` as `{"task": <_input>, "upstream": {<agentId>: output, ...}}` (just the task when no other keys), and exposes the task's top-level fields as prompt variables (upstream keys win).
