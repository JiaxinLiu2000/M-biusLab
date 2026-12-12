# Preview harness contract

The safety officer reviews a screenshot of a proposed extension before it is applied. The frontend dev server
(Vite, `http://localhost:55173` = `mobius.uiext.preview-base-url`) must serve the staged proposal:

- Route: `GET /__preview__/<proposalId>` → HTML page that renders the layout shell from `src/core` with exactly one
  extension: the staged one.
- Staged files: `${mobius.home}/uiext/staging/<proposalId>/<extensionId>/` (same layout as `src/extensions/<extensionId>/`;
  `mobius.home` defaults to `./runtime` (env `MOBIUS_HOME`); pass the same value to Vite). `<extensionId>` is the only sub-folder except
  the backend's `screenshot.png` next to it.
- Implementation (frontend phase): a Vite plugin that adds the staging root to `server.fs.allow`, resolves the virtual module
  `virtual:mobius-preview/<proposalId>` to `<staging>/<proposalId>/<extensionId>/index.tsx` plus its `manifest.json`, and answers
  `/__preview__/<proposalId>` with an `index.html` whose entry mounts `<PreviewShell slot={manifest.slot}>` around that component.
  Unknown proposal ids answer HTTP 404 (the backend then records `SCREENSHOT_FAILED`).
- The page must finish rendering without user interaction (the screenshot is taken once the page has loaded,
  `--window-size=1280,800`). `/api/**` requests are proxied to the backend like in the normal app.
- The backend probes the URL first (2 s timeout, 2xx/3xx required); if the dev server is down the proposal is
  `SCREENSHOT_FAILED` and the user is asked to `retry` or `discard`.
