# ai.mobiuslab.safety.referee

Independent referee for evolution. Isolated: persistence (`RefereeStore`, `JdbcRefereeStore`, tables `ref_*`)
is package-private and the referee never writes to agent memory.

- Public types: `Split`, `TaskCase`, `Criterion` (EXACT, REGEX, NUMERIC_TOLERANCE, JSON_FIELD, CONTAINS_ALL, PANEL),
  `CriteriaSpec`, `CandidateRunner`, `EvaluationReport`, `TaskFeedback`, `RefereeAdvisory`, `RefereeService`.
- `DefaultRefereeService` — lock (immutable; re-lock → CONFLICT), `visibleInputs` (HELD_OUT → FORBIDDEN),
  `isHeldOutSample(id, sequence)` (boolean membership over all live HELD_OUT inputs by `id`/`sample_id`/`sampleId`
  and case-insensitive `sequence` hash; Caffeine 1 min, invalidated on lock; used by the mock lab sample guard),
  `evaluate` (tasks on virtual threads bounded by `mobius.referee.parallelism`, default 4; runner exceptions score 0;
  feedback only for TRAIN; HELD_OUT returns aggregates only), favoritism check (gap > 0.15 WARN /
  REQUIRE_USER_CONFIRMATION, > 0.3 CRITICAL / FREEZE_LINEAGE).
- `CriterionScorer` — criterion scoring; PANEL = 3 blind judge calls (no genome/agent identity), median. Default judges
  = distinct models of the `referee`, `structured`, `worker` roles (`mobius.referee.panel-models` overrides); each
  request carries a judge-index line so the gateway's temperature-0 cache cannot collapse them.

Task score = weight-averaged criterion scores; a task "fails" when it scores < 0.5. Cost sums the runner's
optional `_costUsd` output key. Revision log entries never contain task contents.
Depends on `llm.LlmGateway`, `monitor.MonitorBus`, `common`.
