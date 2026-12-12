# core (protected)

Never writable by agents. Sub-folders:
- `styles/` tokens (paper/ink) + base.
- `ui/` accessible primitives.
- `shell/` layout shell + registries (`registerPanel`, `registerRoute`, `registerSlot`).
- `data/` DTO types, `DataSource` (Live/Demo), zustand store `useMobius`.
- `demo/` timeline engine, `window.mobiusDemo`, fake cursor, `smoke` scenario.
- `extensions/` discovery/mounting of `src/extensions/<id>/`.
- `preview/` entry used by `/__preview__/<proposalId>`.
