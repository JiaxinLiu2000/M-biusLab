# Mobius Lab frontend

Vite + React 19 + TypeScript. `npm install`, `npm run dev` (http://localhost:55173, `/api` proxied to :58080, SSE-friendly),
`npm run build`, `npm run shots` (Playwright + installed Chrome → `.shots/`, dev server must run). Pass `MOBIUS_HOME` like the backend
(default `../runtime`). Demo mode: `/?demo=smoke` (see `src/core/demo/README.md`). Design rules: `DESIGN.md` (binding).

```
frontend/
  src/
    main.tsx              entry: styles, default registrations, src/features/*, extensions, demo
    core/                 PROTECTED: styles, ui, shell (registries), data (store/sources), demo, extensions, preview
    features/<name>/      feature modules (register panels/routes/slots in index.ts[x])
    demo/scenarios/       video scenarios (DemoScenario exports)
    extensions/
      <extensionId>/      agent-modifiable, one folder per extension
        index.tsx         default-exports a React component
        manifest.json     {"id", "title", "slot": "panel" | "canvas-overlay" | "page", "description"}
        ...               more .tsx/.ts/.css/.json/.svg files (max 20 files / 200 KB)
  preview/                preview contract for staged (not yet applied) proposals, see preview/README.md
  scripts/shots.mjs       screenshot script
```

## Rules
- `src/core/**` is a protected path in `safety/default-rules.yml`; agents can never write it.
- The core discovers extensions with `import.meta.glob('./extensions/*/index.tsx')` (and `./extensions/*/manifest.json`
  eagerly), so Vite HMR shows applied changes instantly. Folders starting with `.` are temporary swap folders and are
  ignored by the glob.
- `extensionId` matches `[a-z0-9-]{3,40}`. Extensions may import `react`, other npm packages and files inside their own folder
  only; never `../` outside the folder or anything under `core`.
- Extensions may only call the backend with relative `/api/**` URLs (`fetch`, `EventSource`, `WebSocket`).
- Forbidden: `eval`, `new Function`, `dangerouslySetInnerHTML`, `document.cookie`, writing `localStorage` keys starting with
  `mobius.core`, assigning `window.location`, `<script>`, `<iframe>`. SVGs must pass the backend `SvgSanitizer`.
- Every change is staged, rendered at `/__preview__/<proposalId>`, screenshotted and reviewed by the safety officer before
  it is copied here; without a screenshot nothing is applied. Applied versions can be rolled back
  (`POST /api/ui-extensions/{extensionId}/rollback`).
