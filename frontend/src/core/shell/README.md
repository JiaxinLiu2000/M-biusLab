# core/shell

Layout: `TopBar` (project switcher, search `/`, connection, researcher chip, theme toggle), `Rail` (routes + dock toggles),
`Outlet` (hash router, `#/canvas` home, longest-prefix match), `Dock` (open panels), floating `safety` slot bottom-right,
global `halt` slot (fallback: caution-tape band while `safety.halt.halted`; body gets `data-halted` → dimmed).

## Registry API (`shell/registry.ts`)
```ts
registerPanel({ id, title, icon, render: () => ReactNode, defaultOpen?, order? })   // same id replaces the default
registerRoute({ path, title, icon, render, order?, rail? })                         // paths: /canvas /knowledge /evolution /insights /devices /workspace /settings
registerSlot('safety' | 'halt' | 'canvas-overlay' | 'topbar-extra', render) → unregister
```
Dock panel ids: `chat`, `tasks`, `decisions`, `activity`, `inspector` (defaults in `defaults.tsx` are minimal read-only views).
Feature modules live in `src/features/<name>/index.ts(x)` and are imported eagerly by `main.tsx`; register there.
`icon` is a glyph name from `ui/icons.tsx` (`GLYPHS`).

## Titles and i18n
`PanelDef.title` / `RouteDef.title` are **i18n keys** (e.g. `'shell.panel.chat'`, `'shell.route.canvas'`, or a feature's own `'<ns>.route.x'`).
`Dock`, `Rail` and `Outlet` resolve them with `t(title)` at render time, so titles follow the language switch and registration
can still happen at import time. Keys without a translation render as-is, so literal titles (e.g. extension manifests) keep working.
Inside `render` callbacks that run outside a component, use `translate()` from `core/i18n`.
