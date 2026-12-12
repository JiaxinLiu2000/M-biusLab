# core/ui

Accessible primitives (no UI kit). Import from `core/ui`.

| Export | Notes |
|---|---|
| `Button` (`variant`: default/primary/ghost/danger), `IconButton({icon,label,active})` | focus rings, aria-label required |
| `Panel({id,title,icon,actions,defaultOpen})` | collapsible; remembers `mobius.ui.panel.<id>` |
| `Drawer({open,title,onClose,side,width})` | modal, Esc closes |
| `Tabs({tabs,value,onChange,label})` | arrow-key navigation |
| `Tooltip({text})`, `Badge({tone})`, `StatusDot({status})`, `Kbd` | status: idle/running/failed/halted/ok/warn |
| `Sparkline({values})`, `BarList({items})`, `Table({columns,rows,rowKey,onRow})`, `EmptyState`, `Spinner` | |
| `SvgIcon({id})` | local glyph if `id` in `GLYPHS`, else `/api/visual/icons/{id}.svg` (cached) |
| `Glyph({name})`, `GLYPHS` | local hairline glyphs (24×24, 1.25 stroke) |
| `LongPressButton({holdMs,onConfirm(holdMillis),label,demoId})` | progress ring |
| `CautionTape({level})` | warn/halt band |

Styles: `ui.css` (tokens from `../styles/tokens.css`).

## Academic primitives
`<Figure n? title? caption>` (auto-numbered inside `<FigureCounter>`), `<Measure value unit decimals?>`. CSS (styles/academic.css): `.sl-figure .sl-caption .sl-kicker .sl-serif .sl-num .sl-unit .sl-table .sl-plate .sl-led[data-state=ok|idle|running|warn|alert|halted] .sl-logline .sl-empty`. Fonts: `--font-serif` (Source Serif 4), `--font-sans` (IBM Plex Sans), `--font-mono` (IBM Plex Mono).

## Design & tone
- `DesignPicker({ variant: 'compact' | 'full' })` + `DESIGNS` metadata: radio group bound to `ui.design` / `setDesign`. `full` cards show a 64px live preview (preset bg, top bar, six `--cat-*` chips) above name and mood.
- `AREA_TONE` / `toneStyle(key)`: sets `--tone` / `--tone-soft` for a route/panel key; rail items and panel header tiles (`.ui-tile`) use it.
- `Badge kind="agent|tool|…"`: soft `--kind-*-soft` fill with a kind dot.
- `SvgIcon`: bundled `core/icons/presets/*.svg` (`preset-<name>` or `<name>`) first, then `/api/visual/icons/{id}.svg`; inlined so it inherits `currentColor`. `bundledIcon(id)` returns the raw SVG.

UI strings go through `core/i18n` (`useT`); defaults such as `Table.empty`, `Spinner.label` and `StatusDot.label` fall back to `common.*` keys.
