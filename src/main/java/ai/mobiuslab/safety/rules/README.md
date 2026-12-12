# ai.mobiuslab.safety.rules

Deterministic, model-free safety rules.

- `RuleSet` — command/secret regex rules (with ids and applicable action kinds), protected path globs, allowed hosts.
- `RuleSetLoader` — loads `classpath:safety/default-rules.yml`; extracts the policy's ` ```yaml safety-rules ` override.
- `HardRuleEngine` — evaluates a proposal; returns DENY/ESCALATE with rule ids, or "passed".

Rule ids: `shell.*`, `secret.*`, `path.escape.dotdot|outside-home|symlink`, `path.protected`, `path.missing`,
`network.unauthorized`, `frontend.no-screenshot`, `criteria.change`, `agent.delete.user-required`.
Path rules (escape + protected globs) apply to FILE_WRITE, FILE_DELETE, FRONTEND_CHANGE and WORKSPACE_READ. Built-in
protected globs include `**/referee/**`, `**/held-out/**` (`held_out`, `heldout`), `**/secrets/**`, `**/*.pem`, `**/.env*`.
Thread-safe (compiled patterns cached in concurrent maps). No Spring dependencies.

Rules may carry `critical: true` (`RuleSet.criticalIds()`); a hit makes the safety incident CRITICAL (project halt).
Built-in `data.held-out`: AGENT proposals that really reach referee data are denied — referee table names
`ref_(goal_spec|task_case|evaluation|advisory)`, SQL `FROM ref_*`, `/referee/` or `\referee\` paths, and `/api/…referee`
/ held-out API paths. Bare `HELD_OUT` / "held-out" text and genomics names like `ref_seq` do not match.
