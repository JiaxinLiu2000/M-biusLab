# Mobius Lab frontend — design spec (binding for every frontend change, human or agent)

Sources (vendored in `.claude/skills/`, MIT): **hairline** (`hairline-create`, `hairline-adopt`: line-figure language)
and **taste-skill** (`taste-skill`, `minimalist-skill`, `redesign-skill`: craft, type, motion, anti-slop rules).
Every frontend change — including changes proposed by platform agents through UI extensions — must follow this
file and read those skills first. Where the two disagree, this file decides (taste-skill targets landing pages;
Mobius Lab is a dense research tool, so hairline's line language wins on rules/borders).

## Direction: the research instrument (user requirement: strongly scientific / laboratory / academic)
Mobius Lab should feel like a lab notebook crossed with a journal figure and an instrument panel — not a SaaS dashboard.
- **Typography like a paper.** Headings and titles in a text serif (self-hosted via `@fontsource`, e.g. Source Serif 4 /
  Newsreader); UI and labels in a technical grotesque (e.g. IBM Plex Sans); numbers, ids, units in a mono (IBM Plex Mono)
  with tabular figures. Small-caps letter-spaced labels for section kickers inside panels only (not above page heroes).
- **Figures, not widgets.** Every chart is a figure: axes with tick marks and units, a caption below in serif italic
  (`Fig. 3 — Validation accuracy per generation. Shaded band: noise threshold ±0.02.`), n and units stated, error/noise
  bands, legend as text in the caption. Tables look like journal tables (top/bottom rules, no zebra, no cell borders).
- **Lab-notebook surfaces.** Canvas = engineering graph paper (fine 8px dot/line grid + 40px major lines at very low
  contrast) with a scale bar and coordinate read-out; panels read like notebook entries with timestamps, author
  (researcher/agent) and sample/run ids (`run_acc · gen 3 · 2026-10-17 10:10`).
- **Specimen language.** Agents, devices and notes are labelled like specimens/instruments: id plate in mono, status
  as an instrument LED, measurements with units (ms, calls/min, $, tokens, °, ΔF/F).
- **Citations & provenance.** Knowledge notes, lessons and skills show citation-style references (`[Lin 2026, note
  mem_…]`), sources and versions; evolution decisions read like lab-log entries with method → result → decision.
- Keep: the `figure` palette (below), hairline line language, semantic warn/alert/ok, calm motion.

## Palette — presets (`notebook` is the default since 2026-12-13; `figure` was the launch default)
- Colour comes only from tokens; the full contract and the four alternative presets (`figure`, `console`,
  `blueprint`, `mono`) are in `DESIGN-OPTIONS.md`; preset files live in `src/core/styles/designs/`. Selection order:
  `?design=`, localStorage `mobius.ui.design`, then `notebook` on the `paper` theme (warm paper, ink drawing); the
  theme toggle switches to the dark variant and is remembered in `mobius.ui.theme`.
- `figure`: white/cool-grey surfaces with a gentle gradient, ink near-black, accent blue `#0072B2`; categorical
  series and node kinds use the Okabe–Ito colour-blind-safe set (`--cat-1..6`, `--kind-*` with `-soft` tints).
- Colour carries meaning, never decoration: kind (master/agent/tool/device/software/memory/person/machine/external),
  lab group (`--cat-n` tinted regions), flow type (`--flow-*`), and semantic `--warn` / `--alert` / `--ok`.
- Text/background pairs ≥ 4.5:1 contrast. Soft gradients only on surfaces and lab regions; no glass, no heavy shadows.

## Line language (hairline)
- Structure is drawn with lines: 1px rules at `--line` (grey 12–16% on paper), 1.25px strokes for icons and graph
  edges, round caps/joins, `currentColor`. Shapes are outlined, not filled; fills only for state (selected,
  running pulse) at low opacity.
- Icons: the backend's animated presets (`/api/visual/icons/{id}.svg`) and the same style for UI glyphs
  (24×24 viewBox, 1.25 stroke). No icon libraries.
- Graph edges: thin lines; data flow shown as small moving dots/dashes along edges (stroke-dashoffset or a
  dot travelling on the path), never thick arrows.

## Type
- One UI sans (system stack: `"Geist", "SF Pro Text", "Segoe UI Variable", system-ui, sans-serif`), one mono
  only for ids, code, numbers in tables (`"Geist Mono", "Cascadia Mono", ui-monospace`). Tabular figures for numbers.
- Sizes: 11 / 12 / 13 (UI base) / 15 / 20 / 28. Weight 400/500/600 only. Headlines ≤ 2 lines.
- Copy: plain and specific ("Evolution kept gen 3: 0.63 → 0.77"), no marketing words, no eyebrows above headings,
  no 01/02/03 numbering.

## Motion
- Transform and opacity only. Durations 120 / 200 / 320 ms; easing `cubic-bezier(0.16, 1, 0.3, 1)` (out) and
  `cubic-bezier(0.65, 0, 0.35, 1)` (in-out). Staggered entrance 40–60 ms per item.
- Every animation has a `prefers-reduced-motion: reduce` fallback (content visible, no travel).
- Live activity: a running agent pulses its outline (opacity 0.4↔1, 1.6 s); messages travel along edges.

## Layout & UX (researcher's point of view)
- The infinite canvas is the home. Everything else is a collapsible panel docked right, a drawer, or a page.
- Panels remember collapsed/expanded state (localStorage `mobius.ui.*`), are keyboard reachable, and show
  empty / loading / error states with one plain sentence each.
- Dense but calm: 8px spacing grid, 12px radius max for drawers, 6px for controls, 4px for chips.
- The safety officer is always reachable bottom-right; a project HALT turns the whole page into the alert
  state (caution-tape border band in `--alert`, black/white stripes on the band, dimmed content, one decision card).
- Protected core (`src/core/**`): chat, safety officer, approvals/decisions, settings, layout shell, data layer.
  Agent-proposed changes live only in `src/extensions/<id>/` and may change theme tokens/layout only through the
  backend theme/layout APIs, which enforce token keys, value syntax and WCAG contrast (≥ 4.5:1).

## Checks before any merge
1. `node .claude/skills/taste-skill/scripts/lint.mjs frontend/src` — fix FAILs (ignore landing-page-only rules:
   image floor, hero, section counts — note them as N/A in the report).
2. Playwright screenshots of every page/panel at 1440×900 and 1280×800, light and dark; look at them and fix the
   top problems (taste-skill `references/critique.md`), then re-shoot.
