# core/extensions

`registerExtensions()` globs `src/extensions/*/index.tsx` (lazy) + `manifest.json` (eager) and mounts by slot:
`panel` → dock panel `x-<id>`, `page` → route `/x/<id>`, `canvas-overlay` → canvas-overlay slot. `mountExtension` is reused by preview.
