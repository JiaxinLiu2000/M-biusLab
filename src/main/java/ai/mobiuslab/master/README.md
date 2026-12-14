# ai.mobiuslab.master

Per-project master agent: preparation chat, design review, council, deploy, chat triage.

- `ProjectService` — create/list projects, preparation chat (planner answers with full conversation), uploads (shared workspace `projects/<id>/uploads/`, sha256 dedup), web research, design draft/edit/approve. Once past DESIGN_REVIEW, `design()` (GET `/api/projects/{id}/design`) omits HELD_OUT tasks.
- `MasterAgentBootstrap` — registers `master-<projectId>` (nodes: planner, coordinator, committee.pragmatist/strict/redteam; params `council.rule`, `council.weights`).
- `MasterCouncil` — parallel structured votes (`master.council.vote`), rule MAJORITY | UNANIMOUS | WEIGHTED from the master's active genome; persisted in `council_decision`/`council_vote`, DECISION events.
- `MasterAgent` — sole holder of the `FactoryCapability`; create/delete sub-agents and self-edits only after council approval; self-edit activates only after a referee comparison, otherwise rollback.
- `ChatModule` — Decision intent triage (noul keys "true"/"false"); read_data/progress/general answered from read-only context; architecture_change/complex_request forwarded to `MasterInbox` (per-project virtual-thread queue, recovered from `project_message.forwarded` on startup). Decision failure → treated as complex_request.
- `MasterDeployer` — long-press deploy (`holdMillis >= mobius.master.min-hold-millis`, default 1500): DB phase claim DESIGN_REVIEW → DEPLOYING (concurrent deploy → CONFLICT; failure reverts to DESIGN_REVIEW) → referee lock → board plan → council-approved sub-agents (ids `agt_<ulid>`, reused by role under the master on retry) → initial **pipeline** topology (`TopologyShapes.pipeline`: master → first sub-agent → … → last sub-agent, so one task flows through the whole team and team evolution exercises every member) → triggers → DEPLOYED → evolution start. Idempotent; failures fail the board task and open a user decision.
- `DatasetSplitter` — JSONL `{input, expected, category, group?}` → deterministic content-seeded 60/20/20 split (by row count). Rows sharing `group` (alias `participant` / `subject`) form one unit and always land in the same split, so a participant never spans TRAIN and HELD_OUT; ungrouped rows are split exactly as before.
- `WebResearch` — when the message asks to search and mentions no URL: one `claude --tools WebSearch` call through `ClaudeCliClient.webSearch` (model `mobius.master.search-model`, default `haiku`); URLs the user mentions are fetched with `ClaudeCliClient.webFetch` (`--tools WebFetch`) instead. Every request passes `SafetyGate.require(NETWORK)`; sources (text ends with `Source: <url>`) are stored as PUBLIC `SOURCE` memory notes citing the URL; `TOOL_CALL` events.
- `WebSearchTool` / `WebSearchToolRegistrar` — built-in lab tool `web-search` (POOLED 4, registered as SYSTEM on ready, in the default sub-agent labs): op `search {query, count≤10}` → `[{url,title,snippet}]` from the local Claude CLI's own WebSearch tool; `SafetyGate.require(NETWORK)` per call with the agent as actor and `claude-cli://web-search` as target; each result stored as a PUBLIC `SOURCE` note in the caller's memory with the URL as citation; `TOOL_CALL` events. Without the local CLI the tool returns `UNAVAILABLE`.

REST: `/api/projects` (see `web.ProjectController`). Config: `mobius.master.*` (`MasterProperties`). Prompts: `prompts/master-*.yml`.

Team evolution: `MasterDeployer` starts `TeamEvolutionEngine` only after the individual evolution run reaches a terminal status (a waiting virtual thread polls every 10 s), so the two loops never mutate the same agents concurrently or compete for rate limits. Entry = the first sub-agent (the master's planner genome needs chat context and cannot take task inputs); team edits grow the collaboration graph from there. Enabled when the team has >= 2 sub-agents and `mobius.master.team-evolution-enabled` (default true). `MasterAgent.applySelfEditParams(projectId, params, reason)` runs the council + `selfEdit` for explicit param changes (FactoryCapability stays private); a change that leaves the params identical is skipped (`wouldChange`), and `concludeSelfEdit` never rolls back a parentless baseline; a non-active candidate is marked ROLLED_BACK.
Sub-agent lab permissions: a role that names `labs` in the design gets exactly those (the design is what the council reviewed, so the deployment must match it); a role that names none falls back to `mobius.master.default-sub-agent-labs` (default `[python-runner, dataset-store]`). Either way the template's own labs are unioned in, and GROUP memory access follows the design's request, so LAB/TOOL nodes added by evolution pass the lab-permission check.
Sub-agent prompts are pinned to the prompt version that is latest at creation, so evolution prompt proposals (which supersede the shared key's latest) never change the baseline genome. When locking criteria, a criterion whose `category` matches no task category is widened to `*` (otherwise every task would score 0). Dataset `category` must be a task category, not the class label (see `demo/README.md`).

## Sub-agent output contract

`MasterDeployer.outputContract(design)` appends to every sub-agent description an instruction to reply with ONLY a JSON object holding the fields the referee reads (union of `expected` keys over TRAIN tasks; small categorical fields list their allowed values). `LlmNode` merges top-level JSON fields of the reply into the agent output, so EXACT/JSON_FIELD criteria can score real model answers.

Known limit: the contract is appended to *every* role, so a design with a non-answering role (auditor, validator) states
an instruction that contradicts that role's own description and the council rejects the deployment. Until the contract
is per-role, a design evaluated by the referee should use a single answering role.

## S16 additions
- `ProjectFolders`: `projectRootResolver` bean for `WorkspaceArea.PROJECT`; sub-agents get the `project-read` grant by default.
- `MasterDeployer.outputSchema`: JSON Schema derived from TRAIN expected fields, stored as genome `params.outputSchema` (enforced by `LlmNode`).
- After deploy the approved `design_doc` is redacted: HELD_OUT tasks keep only {id, split, category} and `heldOutCount` is set; retries rely on the referee's locked data.
- `MasterInbox`: the planner may return `taskPlan`; the board is restructured inside a conversation token opened and closed for that user turn.

## S19 preparation pipeline and UI changes

- `PrepPipeline` (`POST /api/projects/{id}/prep/run`, `GET /api/projects/{id}/prep`) runs after a design draft exists, on the latest design version, idempotently (results stored on the version via `replaceDesignBody`; a prepared version is returned as is; concurrent runs of the same version get CONFLICT):
  1. self-rebuttal — red-team (committee model) and strict-reviewer (diverse model) critiques via `master.prep.critique`, merged into `critique {objections, risks, missingControls, severity}`;
  2. alternatives — `master.prep.alternatives`, 2–3 materially different approaches (`name, idea, teamPlanDelta, strengths, weaknesses, predictedScoreLow/High`);
  3. pilots — main design + each alternative on a deterministic sample (`mobius.master.pilot-sample-size`, default 6, sorted by id) of **TRAIN tasks only**, one `master.prep.pilot` call per task with the sub-agent model and `MasterDeployer.outputSchema`; field-equality scoring; concurrency 2; total calls capped by `mobius.master.pilot-max-calls` (default 24, split fairly across approaches); cost from the usage snapshot delta (approximate);
  4. predictions + recommendation — `master.prep.predictions`;
  5. summary message (role MASTER) with critique, alternatives, pilot table and recommendation; phase DESIGN_REVIEW.
- Planner prompts only see a design summary (goal, approach, team, criteria, split counts) — never task inputs/expectations. They receive `{{skills}}`: top 3 `SkillLibrary.find(masterId, query, 3)` summaries with note ids (optional bean).
- Each stage is a monitor span and a task-board item; the board is restructured once per run inside a conversation token `prep-<designId>`, then only start/complete/fail are used.
- Chat triage gained `ui_change`: `ChatModule.uiChange` drafts a frontend extension via `master.ui.extension` (`{extensionId, title, description, files}`), keeps only relative `.tsx/.ts/.css` paths inside the extension folder, calls `UiExtensionService.propose` (optional bean) and replies with the status (applied / waiting for your decision / denied with reasons) or that UI extensions are unavailable. During PREPARING the preparation chat checks the same intent first.

## Researcher identity (multi-researcher labs)
- `project_message.researcher_id` (V20): `ProjectService.postUserMessage(projectId, text, researcherId)` stores the caller (`people.ResearcherContext`, header `X-Mobius-Researcher`); replies inherit the asker's id from `reply_to` inside `MasterStore.addMessage`. `messages(projectId, after, researcherId)` filters one researcher's thread (`GET /api/projects/{id}/messages?researcherId=`). Transcripts label USER lines with the researcher id.
- `master.chat.answer`, `master.inbox.handle` and `master.prep.reply` receive the volatile `{{speaker}}` segment (`people.ResearcherService.speaker`: name, role, description, the master's PERSON note). The master's PUBLIC PERSON note about the researcher is updated (write + invalidate/supersede) on a separate virtual thread after each message.
- Chat never waits for agent work: `ChatModule.handle` runs on the HTTP request thread and only enqueues structural requests; `MasterInbox` processes them on a per-project virtual-thread executor (`ResearcherChatTest.chatReplyCompletesWhileTheMasterInboxIsBusy`). The chat path takes no evolution/topology locks.

## Theme / layout chat requests
`ChatModule.uiChange` first asks `master.ui.route` (structured `{target: theme|layout|extension, patch, reason}`, seed `prompts/master-ui-route.yml`) when the optional `uiext.UiThemeService` is present (`setUiThemes`). `theme`/`layout` → `UiThemeService.propose(master actor, …)` and a status reply (applied / waiting for your decision / denied with reasons); `extension` (data views, charts, node illustrations) or a routing failure → the existing `master.ui.extension` flow.
