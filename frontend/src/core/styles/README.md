# core/styles

- `tokens.css`: `[data-theme=paper|ink]` achromatic tokens. Names equal the backend theme allowlist:
  `--surface --surface-2 --surface-3 --ink --ink-2 --muted --line --line-strong --accent --warn --alert --ok`,
  `--radius-chip|control|drawer`, `--space-1..8`, `--fs-11..28`, `--dur-fast|base|slow`; plus local
  `--fill-hover --fill-selected --overlay --font-sans --font-mono --ease-out --ease-in-out --topbar-h --rail-w --dock-w`.
- Runtime overrides: `shell/useTheme.ts` applies `GET /api/ui/theme` `content.paper|ink` (allowlisted names and safe values only),
  refetched on monitor `STATE_CHANGE` sourceId `uitheme`. `/__preview__/theme/<proposalId>` renders the shell with
  `GET /api/ui/theme/proposals/<id>` applied.
- `base.css`: reset, focus ring, `.mono`, `.muted`, `.sr-only`. Reduced motion zeroes durations.

## Design presets
`designs/{notebook,figure,console,blueprint,mono}.css` (imported by `designs/index.css` from `tokens.css`) define every
colour token from `frontend/DESIGN-OPTIONS.md` on `[data-design='<id>']` (dark variant on `[data-theme='ink']` for the
light-native presets), plus `--font-display`, `--font-display-weight`, `--label-transform`, `--label-tracking`,
`--trace-glow` and radii. Selectors are plain attribute selectors, so any element with `data-design` scopes a preview.
Backend `/api/ui/theme` overrides (validated: allowlist + WCAG contrast) apply whole on `mono`; other presets get only the
tokens that differ from `GET /api/ui/theme/defaults`, layered on top of the preset (none if that endpoint is unavailable).
