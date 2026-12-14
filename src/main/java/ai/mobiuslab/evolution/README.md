# evolution

Self-evolution loop for agent genomes (PLAN §5 S11, DESIGN §7).

Per generation of a run (`DefaultEvolutionEngine`, one virtual thread per run):

1. Score the active genome on TRAIN and VALIDATION through `RefereeService.evaluate` (agents run via `AgentRunner.runGenome` with deterministic invocation ids; non-OK results count as failures).
2. Reflect (`evolution.reflect`, `chatStructured`) → lessons, hypotheses, expectedImprovement; lessons go to GROUP memory (kind `LESSON`, groupId = run projectId, else goalId) written as the sub-agent, and reflection searches that group. Memory failures are logged and non-fatal.
3. Mutate (`evolution.mutate`) → edits, truncated to the decaying budget `max(1, round(editBudget * budgetDecay^gen))`; a repeated edit set is a stagnation strike. Dedup and the prompt's `tried` variable span every run of the goal (`EvolutionStore.candidatesForGoal`, last 8 candidates with their measured score and rollback reason), because each run reflects on the same parent and would otherwise re-propose the same failed edits.
4. Critic (Decision noul "task-specific / leaked answers?", criteria keys `true`/`false`, > `critic-threshold`) → `REJECTED_CRITIC`. Any Decision error counts as not rejected (WARN + monitor LOG event).
5. `SafetyGate.require(GENOME_CHANGE)` (any exception → candidate DENIED, run continues), `GenomeMutator.apply`, `GenomeService.save`.
6. Evaluate candidate on VALIDATION, call `RefereeService.checkSelfAssessment` with the claimed score. A candidate that failed every task is broken rather than boastful: the check is skipped (reason `candidate failed every task (n/n)`) so one mechanical defect cannot freeze the lineage.
7. Gate: KEEP iff gain > `noise-threshold`, no category drops more than `categoryRegressionTolerance`, cost ≤ `maxCostMultiplier` × parent. KEEP → activate candidate, parent RETIRED; else candidate ROLLED_BACK.
8. Persist `evolution_decision` (evidence chain), `objective_fitness`, `GenomeService.recordScore`; one task-board item per generation.

Stops at `maxGenerations` (FINISHED), on request (STOPPED), after `stagnation-strikes` generations without KEEP or on a `FREEZE_LINEAGE` advisory (ESCALATED + `DecisionService.request`). `start` is idempotent per (goal, agent, objective) while RUNNING. Lineage id = `goalId:objectiveId:agentId`; each goal gets a `primary` objective automatically (objective id null, blank or `"primary"` resolves to it).

Restart recovery: on `ApplicationReadyEvent` both engines (once each) resume RUNNING runs from their stored generation on a virtual thread; a run whose criteria are not locked or whose active genome / team binding / active topology is missing is marked STOPPED ("not resumable after restart: ...").

Sealed HELD_OUT: every invocation built for `Split.HELD_OUT` (e.g. `finalComparison`) carries input `"__sealed": true` (`AgentInvocation.SEALED_KEY`) so the runtime emits no task payloads to the monitor. Because sealed runs persist only a placeholder output, HELD_OUT invocation ids include a fresh per-evaluation nonce (`hev_…`) and are never replayed.

Held-out accountability (V23 `held_out_ledger`, one row per lineage, RevisionLog-audited): every `finalComparison` counts as a check. `FinalComparison.heldOutChecks` is the lineage's running count; `reusedAfterEvolution` is true when an earlier check exists and the lineage recorded new KEEPs since it. Only `max-held-out-checks` (default 1) checks per lineage actually evaluate HELD_OUT; a call beyond that returns the last stored comparison (same numbers, updated count) and opens a DecisionService request (`approve`/`deny`); each approval allows one more evaluation. A check also locks the lineage: `start` on it throws CONFLICT and opens an approval request; once approved, the next `start` releases the lock (a later check re-locks). Checked genome ids are recorded; every check, refusal and lock change emits a MonitorBus event (STATE_CHANGE / USER_ESCALATION).

Free-text columns (run message 1000, decision reason 2000, objective name 120, actor/criteria version 80) are truncated by `JdbcEvolutionStore.truncate` before writing.

Edit ops (`Edit.Op`): UPDATE_PROMPT, SET_NODE_CONFIG, ADD_NODE, REMOVE_NODE (INPUT/OUTPUT protected, edges bridged), CHANGE_MODEL (`allowed-models` whitelist, empty = any), SET_PARAM, SET_MEMORY_BACKEND, REUSE_MODULE (ModuleCatalog, `markReused`; a reused LAB module's `toolId` is granted in `permissions.labs` like CREATE_CODE_MODULE does, otherwise every call of the reused node is FORBIDDEN).

REST `/api/evolution`: `POST /start`, `POST /runs/{id}/stop`, `GET /runs/{id}`, `GET /{goal}/tree`, `GET /{goal}/decisions`, `POST /{goal}/final?agentId=`, `GET|POST /{goal}/objectives`.

Config `mobius.evolution.*`: `noise-threshold` (0.02), `critic-threshold` (0.6), `stagnation-strikes` (3), `allowed-models` ([]), `lesson-limit` (8), `max-held-out-checks` (1).

## Team evolution (DESIGN §7.1)
`TeamEvolutionEngine` evolves how a team collaborates. Same loop/gate as the individual engine (shared package-private `EvolutionGate`: edit budget, noise/category/cost gate, board id). Each generation the LLM (`evolution.team.mutate`, `prompts/evolution-team.yml`) proposes `TeamEdit`s; the pure `TopologyMutator` applies them (validates edge/member/group references, k-of-n/batch shapes, refuses to disconnect the entry agent); the result is saved as a new topology version via `TopologyService.save` (safety TOPOLOGY_CHANGE) and evaluated with `RefereeService.evaluate(goalId, "team:"+topologyId, VALIDATION, ...)` through `TeamRunner.runOnce`. KEEP → `TopologyService.activate` (+ live engine reload); ROLLBACK → `TopologyService.discard` (candidate ROLLED_BACK).
- Candidate output convention: one reachable terminal member → its output map is the candidate output; several → maps merged (first wins), per-agent maps under `_terminals`, `_costUsd` summed.
- `TeamEdit.Op`: SET_ACTIVATION, SET_ASYNC, ADD_EDGE, REMOVE_EDGE, SET_TRANSFORMS, SET_GROUP, SET_MANAGER, SET_MASTER_PARAM. SET_MASTER_PARAM is mirrored into topology params as `master.<key>` and becomes a master self-edit via `MasterAgent.applySelfEditParams` (council + `AgentFactory.selfEdit`); after the gate `MasterAgent.concludeSelfEdit` activates it on KEEP and rolls it back on ROLLBACK (null candidate score).
- Persistence: runs/decisions reuse `evolution_run` (agentId `team:<teamId>`, baseline = topology id) and `evolution_decision`; `V15__team_evolution.sql` adds `team_evolution_run` (team/entry binding) and `team_evolution_candidate` (`TeamEvolutionStore`).
- REST `/api/evolution/team`: `POST /start` {goalId, projectId?, teamId, entryAgentId, boardId?, maxGenerations, editBudget, budgetDecay}, `POST /runs/{id}/stop`, `GET /{goalId}/decisions`.

## CREATE_CODE_MODULE
Edit `{op: CREATE_CODE_MODULE, name, description, source, afterGeneId, operation}`: safety-reviewed as `CODE_MODULE_CREATE`, written to `modules/<name>.py` in the agent workspace, registered as lab tool `<agentId>.<name>` via `lab.AgentToolRegistrar`, catalogued as a LAB module (`config {toolId, operation}`), granted in `permissions.labs` and inserted as a LAB node after `afterGeneId`. The op is explained to the mutate step by prompt `evolution.mutate.codemodule` (appended to the module list).
