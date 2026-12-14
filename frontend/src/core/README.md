# core (protected)

Never writable by agents. Sub-folders:
- `styles/` tokens (paper/ink) + base.
- `ui/` accessible primitives.
- `shell/` layout shell + registries (`registerPanel`, `registerRoute`, `registerSlot`).
- `data/` DTO types, `DataSource` (LiveSource), zustand store `useMobius`.
- `extensions/` discovery/mounting of `src/extensions/<id>/`.
- `preview/` entry used by `/__preview__/<proposalId>`.
