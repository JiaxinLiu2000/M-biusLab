# features/insights

Routes `/insights`, `/knowledge`, `/devices`, `/workspace`, `/settings` and a canvas HUD (`canvas-overlay` slot).

| File | Content |
|---|---|
| `index.tsx` | registrations + `CanvasHud` (running agents, calls/min, cost vs budget, notes; click opens Insights) |
| `shared.tsx` | `useApi(path, fallback, demo)` (live fetch via `apiOr`, demo generator in demo mode), `Card`, `Stat`, `Meter`, `Page`, formatters |
| `mock.ts` | demo-only data for endpoints the store does not carry (skills, verdicts, files, policy, health, extensions, sandbox runs); device commands and traces come from `src/demo/fixtures/world.ts` |
| `Insights.tsx` | usage + $ budget (warn at 80%), AI endpoints with circuit state, tools, internet log, agent status (monitor/scheduled first), data between agents, safety verdicts by kind, evolution summary |
| `Knowledge.tsx`, `Graph.tsx` | 3D vault graph (grey per scope, outlined shape per kind, invalidated ghosted), 2D SVG fallback without WebGL, filters, note drawer, skill library, growth sparkline |
| `Devices.tsx` | device tiles with read-outs (gaze traces, 8x12 plate map, gauges) and recent commands, access requests (DEVICE_GRANT decisions + standing grants), register form, cluster + connected researchers |
| `Workspace.tsx` | shared / private / project browser with preview, sandbox runs, lock activity |
| `Settings.tsx` | safety policy editor + settings, theme/layout history + rollback, UI extensions + rollback, researchers, health/API keys |
| `shots.mjs` | screenshots → `.shots/insights/` (`node src/features/insights/shots.mjs` from `frontend/`) |

Growth animation: `useStableGraph` keeps node objects across `memoryGraph` updates; new nodes spawn on an outer ring and
fly into the cluster, new links carry particles for 4 s (off with reduced motion).

Film hooks (`data-demo-id`): `insights-page`, `insights-usage`, `insights-budget`, `insights-endpoints`, `insights-agents`,
`insights-tools`, `insights-safety`, `insights-evolution`, `insights-network`, `insights-flow`, `knowledge-page`, `knowledge-graph`,
`knowledge-graph-3d`, `knowledge-node-<id>` (2D only), `knowledge-note-<id>`, `knowledge-skills`, `knowledge-growth`, `devices-page`,
`devices-grid`, `device-<id>`, `devices-cluster`, `devices-requests`, `devices-register`, `workspace-page`, `workspace-files`,
`workspace-sandbox`, `workspace-locks`, `settings-page`, `settings-policy`, `settings-safety`, `settings-theme`, `settings-keys`,
`settings-extensions`, `settings-researchers`, `canvas-hud`.

## Lab-report style
Pages render as lab reports: `Page` shows a small-caps date/run kicker + serif title; `Card` is a numbered section whose `note` becomes a serif "Fig. n —" caption (CSS counter `ins-fig`). Tables get journal rules; devices are specimen cards (`sl-plate`, axis-labelled read-outs, lab log). Shots: `node src/features/insights/shots.mjs`.

## Design tokens
- Section heads (`Card`, `Page`) get an icon tile tinted by domain via `domainOf(title)` in `shared.tsx`; `KpiStrip` heads the Insights page.
- Knowledge graph colours nodes by kind (`KIND_TOKEN` in `Graph.tsx`, `--kind-*`/`--cat-*`), legend uses the same tokens.
- Settings > Appearance renders the shared `<DesignPicker variant="full" />` from `core/ui` (scoped `data-design` previews).
- Insights KPI strip shows Knowledge notes (memory-graph nodes, retracted count) instead of raw event count; AI endpoints show the model id without provider prefix, full id in a tooltip.
- Demo mock (`mock.ts`) follows the low-vision lab low-vision eye-tracking case (gaze event classifier, PRL, ≤ 20 ms display latency) plus the promoter lab.
- `design-shots.mjs` shoots every preset to `.shots/designs/<id>/`.

## i18n
All UI text comes from `core/i18n/messages/insights.ts` (`insights.*`). `Card`/`Page` take a message key as `title`; backend enum values are shown through `enumLabel` (`insights.enum.*`).
