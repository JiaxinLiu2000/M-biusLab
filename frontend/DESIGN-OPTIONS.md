# Mobius Lab — design options (for the user to choose)

The user relaxed the strict black/grey/white rule: keep the scientific character, but allow designed colour with
gradation, clearer layout and iconography so every area's function is obvious at a glance. Four directions are built
as switchable **design presets** in the real app so they can be compared on the same data:

| id | Name | Mood | Base | Accent family |
|---|---|---|---|---|
| `notebook` | Lab Notebook | warm paper, ink drawings, pencil greys, gentle tints | light warm paper | sage / slate / ochre / clay |
| `figure` | Journal Figure | crisp white like a Nature/Cell figure, colour-blind-safe categorical palette | cool white | muted Okabe–Ito (blue, orange, green, vermilion, purple, sky) |
| `console` | Instrument Console | dark graphite instrument panel, glowing traces like an oscilloscope | deep graphite | teal / amber / violet traces |
| `blueprint` | Blueprint | engineering drawing, navy paper with pale cyan line work | deep navy | cyan / ice / sand |
| `mono` | Monochrome (current) | strict black/grey/white | paper | none |

Selection: `?design=<id>` URL param, the design picker in the top bar, or Settings; stored in localStorage
`mobius.ui.design`; applied as `data-design` on `<html>`. Each preset defines light/dark-appropriate values (console and
blueprint are dark-native; notebook and figure are light-native with a dark variant).

## Token contract (all presets define all tokens)
- Surfaces with gradation: `--bg` (app background), `--surface`, `--surface-2`, `--surface-3`, `--surface-raised`,
  `--surface-sunken`, plus `--bg-gradient` (a very subtle background wash allowed on the app background and
  canvas only).
- Text: `--ink`, `--ink-2`, `--muted`, `--faint`. Lines: `--line`, `--line-strong`.
- Accent: `--accent`, `--accent-ink` (text on accent), `--accent-soft` (tinted fill).
- Categorical (labs/groups/objectives/series): `--cat-1` … `--cat-6` and `--cat-1-soft` … `--cat-6-soft`
  (soft = translucent background tint for group regions and chips).
- Node kinds (canvas + legends + icons): `--kind-master`, `--kind-agent`, `--kind-tool`, `--kind-device`,
  `--kind-software`, `--kind-memory`, `--kind-person`, `--kind-machine`, `--kind-external`, each with `-soft`.
- Flow: `--flow` (agent↔agent data), `--flow-tool`, `--flow-memory`, `--flow-device`.
- Semantic (unchanged meaning): `--ok`, `--warn`, `--alert` with `-soft` variants.
- Canvas: `--canvas-bg`, `--canvas-grid`, `--canvas-grid-major`.
- Type: `--font-display`, `--font-serif`, `--font-sans`, `--font-mono` (presets may choose different pairings
  from the self-hosted fonts available); existing size/space/radius/motion tokens remain and presets may tune
  `--radius-*`.

Legacy tokens used by existing components (`--surface*`, `--ink*`, `--muted`, `--line*`, `--accent`, `--fill-hover`,
`--fill-selected`, `--overlay`, `--shadow`, `--warn/--alert/--ok`) stay valid and are set by every preset.

After the user picks, `frontend/DESIGN.md` is updated to the chosen preset (others may remain as alternates) and the
backend theme validator (`UiThemeService`, currently achromatic-only) is relaxed to the chosen palette's rules.
