# ai.mobiuslab.uiext

Agents (and the user through the master) may change the UI in every project phase, including preparation, but only
inside `frontend/src/extensions/<extensionId>/`. The protected core (`frontend/src/core/**`: chat, safety settings,
approvals, layout shell, API client) is never writable (safety `protectedPaths`).

Flow of `UiExtensionService.propose`:
1. `ExtensionValidator` hard rules (no LLM): id `[a-z0-9-]{3,40}`; relative paths inside the folder; `.tsx/.ts/.css/.json/.svg`;
   ≤ 20 files / 200 KB; `index.tsx` + `manifest.json {id,title,slot,description}`; no core imports, no imports escaping the
   folder or absolute imports, no `eval`, `new Function`, `dangerouslySetInnerHTML`, `document.cookie`, `mobius.core*`
   localStorage writes, `fetch`/XHR/`WebSocket`/`EventSource` except relative `/api/` literals, `window.location` assignment,
   `<script`, `<iframe`; SVGs must pass `visual.SvgSanitizer`. Violations → `DENIED` with `[uiext.*]` reasons.
2. Files are staged in `${mobius.home}/uiext/staging/<proposalId>/<extensionId>/`.
3. `ScreenshotProvider` (`HeadlessChromeScreenshotProvider`) probes `${mobius.uiext.preview-base-url}/__preview__/<proposalId>`
   (2 s) and runs headless Chrome/Edge (`mobius.uiext.browser-path`, else auto-detect; killed after `mobius.uiext.screenshot-timeout`,
   default 45 s). No screenshot → `SCREENSHOT_FAILED` + a `DecisionService` question (`retry` / `discard`). Fail closed.
4. `SafetyGate.review(FRONTEND_CHANGE, "frontend/src/extensions/<id>", files ≤ 40k chars, {screenshotPath, previewUrl})`:
   ALLOW → apply; ESCALATE → `NEEDS_USER` + question (`approve` / `deny`); DENY → `DENIED`.
5. Apply (per-extension lock): staged files are archived to `${mobius.home}/uiext/versions/<id>/<version>/`, copied next to the
   live folder under a dot-name (ignored by Vite's glob) and swapped in by move. `rollback` restores the newest superseded
   version or removes the folder.

Decisions are watched on a virtual thread and also resolvable via `POST /api/ui-extensions/proposals/{id}/resolve`.

Config (defaults, no `application.yml` entry needed): `mobius.uiext.frontend-root=./frontend`,
`mobius.uiext.preview-base-url=http://127.0.0.1:55173` (IPv4 loopback, matching the Vite `server.host`; on Windows a refused `::1`
attempt for `localhost` stalls past the 2 s probe), `mobius.uiext.browser-path=`, `mobius.uiext.screenshot-timeout=45s`.

Tables (`V19__uiext.sql`): `ui_proposal`, `ui_extension_version` (audit columns, RevisionLog).

| Type | Role |
|---|---|
| `UiExtensionService` / `DefaultUiExtensionService` | propose, get, applied, rollback, resolve, screenshot |
| `UiProposal` | proposal record (`PENDING, SCREENSHOT_FAILED, DENIED, NEEDS_USER, APPLIED, ROLLED_BACK`) |
| `ExtensionValidator` | hard static checks |
| `ScreenshotProvider` / `HeadlessChromeScreenshotProvider` | preview screenshots |
| `UiProposalStore` / `JdbcUiProposalStore` | persistence |
| `web.UiExtensionController` | REST `/api/ui-extensions` |

## Theme & layout (agent-modifiable, safety-reviewed)
`UiThemeService` keeps two versioned documents in `ui_theme` (V22, `kind` = `theme` | `layout`, audit columns + `RevisionLog`):
- theme `content` = `{"paper": {token: value}, "ink": {...}}`; layout `content` = `{panelOrder, panels: {id: {open}}, dockWidth, canvasLayers}`. Version 0 = built-in defaults (`UiThemeService.defaultTheme/defaultLayout`).
- `ThemeValidator` hard rules (reason suffix `[rule]`): allowlisted tokens only (`--surface --surface-2 --surface-3 --ink --ink-2 --muted --line --line-strong --accent`, `--radius-chip/control/drawer` 0–12px, `--space-1..8` 0–64px, `--fs-11/12/13/15/20/28` 10–32px, `--dur-fast/base/slow` 0–600ms) `[theme.token]`; colour tokens must parse as hex/rgb()/hsl() (any hue, e.g. the `figure` Okabe–Ito palette; no url()/expressions) `[theme.color]`; `--warn --alert --ok` are immutable `[theme.protected]`; each of `--ink --ink-2 --muted --accent` on `--surface` must be opaque `[theme.opaque]` with WCAG contrast ≥ 4.5:1 `[theme.contrast]`; layout keeps `chat` in `panelOrder`, `dockWidth` 240–640, ids `^[a-z][a-z0-9-]{1,39}$`.
- Proposals are patches (theme: per-mode tokens, `null` resets; layout: top-level keys replace). USER proposals apply after the hard rules; agent/master proposals are screenshotted at `<preview>/__preview__/{kind}/{id}` (`ScreenshotProvider`) and reviewed as `FRONTEND_CHANGE` (target `theme`/`layout`, content = merged JSON). No screenshot → `NEEDS_USER` (decision board `ui-theme`, approve/deny), never a silent apply. ESCALATE → `NEEDS_USER`; DENY → `DENIED`. Applying supersedes the live version; rollback marks it `ROLLED_BACK` and re-applies the newest older `SUPERSEDED` version (or the defaults).
- Events: `MonitorBus` `STATE_CHANGE` / `SAFETY_VERDICT` / `USER_ESCALATION`, source `uitheme`, target `ui/theme` | `ui/layout` (frontend refetches).

REST (`web.UiThemeController`, `/api/ui`): GET `/theme`, GET `/theme/defaults` (version-0 built-in theme; the frontend layers only tokens that differ from it onto non-`mono` design presets), GET `/layout`, POST `/theme/proposals` and `/layout/proposals` `{projectId, patch, reason, requestedBy}` (requestedBy = actor string, default user), GET `/{theme|layout}/proposals/{id}` or `/proposals/{id}`, GET `/{kind}/history`, POST `/{kind}/rollback` `{reason, requestedBy}`, POST `/proposals/{id}/resolve` `{answer}`, GET `/proposals/{id}/screenshot`.

| Type | Role |
|---|---|
| `UiThemeService` | theme/layout proposals, review, apply, rollback |
| `ThemeValidator` | token allowlist, colour syntax, contrast, layout rules |
| `UiDocument` | one theme/layout version |
| `UiThemeStore` / `JdbcUiThemeStore` | persistence (`ui_theme`) |
| `web.UiThemeController` | REST `/api/ui` |
