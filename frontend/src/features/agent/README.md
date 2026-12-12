# agent

Agent inspector, agent workspace and the project evolution page.

| Registration | What |
| --- | --- |
| panel `inspector` | Header (icon, name, role, kind, lifecycle, status, generation, genome, models), quick stats (calls/min, avg latency, cost, success), view buttons, collapsible node list and lineage. Shows node detail when `ui.selectedNodeId` is set. |
| route `/agent/<id>/<tab>` | Full-screen workspace; tabs `workflow`, `evolution`, `versions`, `memory`, `permissions`, `council` (master only). |
| route `/evolution` | All lineages (objective filter, hide rolled back), tree + score ladder + Pareto per lineage, held-out comparison card, team-structure lane. |

## Files
- `model.ts` – route parsing, genome/lineage selectors, gene history, genome diff, live flow state from monitor events, icon bindings.
- `Workflow.tsx` – React Flow genome graph: kind glyphs (or bound icons from `/api/visual/bindings?entityType=node|module`), live badges, condition labels, travelling dots on active edges, diff marks.
- `Evolution.tsx` – `LineageTree` (drag a node onto another to compare), `ScoreLadder` (KEEP/ROLLBACK markers, noise band, category hover), `Pareto`, `TeamLane`, `FinalCard`.
- `Views.tsx` – `NodeDetail`, `Compare` (A/B sliders, side-by-side graphs, prompt/param diff, category delta, rollback reason), `Council`, `MemoryView`, `PermissionsView`.
- `Agent.tsx` – `Inspector`, `AgentWorkspace`, `EvolutionPage`.
- `fixture.ts` – local demo fixture (screener lineage g0–g5, two objectives, council with self-edits and team changes).

## Data conventions
- Live flow: monitor events with `sourceId = <agentId>/<geneId>` light the node; `targetId = <agentId>/<geneId>` animates that edge (2.6 s window).
- Prompt segments: `NodeGene.config.prompt = { segments: [{ text, stable }], invocations }`; node model: `config.model` or `models.perNode`.
- Scores: `TreeNode.scores.total` (else mean); two other keys (e.g. `accuracy`, `cost`) draw the Pareto plot.
- Council: `kind: 'SELF_EDIT'` with `proposal { summary, parentScore, candidateScore, outcome: 'KEPT' | 'ROLLED_BACK' }`; kinds starting `TEAM` feed the team lane (`proposal { summary, score? }`).
- Held-out card: `evolution.final` (optional `FinalComparison[]`).

## Research-instrument styling
Uses the core `sl-*` classes (`core/styles/academic.css`). Charts are `<figure class="sl-figure">` with ticked axes, units and a serif-italic `sl-caption` (Fig. 1 score ladder, Fig. 2 Pareto, Fig. 3 lineage dendrogram with generation axis; `ScoreLadder` takes optional `nTasks` for the n in its caption). `CategoryDelta` is an `sl-table` (optional `caption`). Node detail: config as `sl-table`, prompt as a numbered mono protocol with a stable/volatile margin. Compare reads as 1. Method / 2. Result / 3. Decision (KEEP/ROLLBACK plate + referee note). Council reads as meeting minutes (members, numbered motions with vote tables and outcome, self-edits).

## Film hooks
`data-demo-id`: `agent-open-<tab>` (inspector buttons), `agent-tab-<tab>`, `workflow-node-<geneId>`, `node-detail`, `tree-node-<genomeId>`,
`evolution-ladder`, `agent-compare-slider`, `council-panel`, `final-comparison`.
Store: `ui.selectedNodeId` opens node detail; setting `ui.compareGenomes` while the workspace is open switches to `versions`.
Demo only: `window.mobiusAgentFixture({ flow })` loads `fixture.ts` and streams data-flow events; `window.mobiusAgentUi(patch)` sets ui state.
Screenshots: `node scripts/shots-agent.mjs` → `.shots/agent/`.

## Design tokens
- Lineages get `--series` = `--cat-n` per objective (trees, ladder, header tile); selection/active edges use `--accent`.
