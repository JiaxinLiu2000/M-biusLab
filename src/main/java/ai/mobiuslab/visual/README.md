# ai.mobiuslab.visual

Animated SVG icons for canvas entities (devices, tools, agents), agent-drawn icons and the versioned icon style guide (PLAN S15).

- `IconService` / `DefaultIconService` — `iconFor(entityType, entityId, kindHint)`: bound icon → preset `preset-<kind>` → latest agent icon `agent-<kind>` → `preset-generic` (never null, works even before the DB seed). `bind` upserts `icon_binding` idempotently (no write/revision when unchanged). `get(iconId, version)`, `presets()`.
- `IconAsset` — `(iconId, version, name, kindHint, svg, origin preset|agent)`.
- `SvgSanitizer` — pure, thread-safe allowlist sanitizer (XXE/DOCTYPE disabled; allowed elements/attributes only; rejects `on*`, script, foreignObject, image, use, text, `href` other than `#id`, `javascript:`/`data:`/http(s) URLs, `@import`, non-local `url(`, CSS escapes; max 20 KB). Output is normalized (comments dropped, `xmlns` fixed, `xlink:href` → `href`). Throws `SvgRejectedException` (VALIDATION) with `reasons()`.
- `PresetCatalog` — kind hints → `classpath:visual/presets/<kind>-<name>.svg` (19 presets incl. `generic`).
- `VisualSeedLoader` — on startup imports presets (new version only when the sanitized file changed) and seeds the style guide.
- `IconGenerator` — `generate(requestedBy, kindHint, description)`: prompt `visual.icon.generate` (style guide stable, kind/description last) → `LlmGateway.chatStructured` `{svg, name, rationale}` → sanitize (one repair round with the reasons) → `SafetyGate.require(UI_ASSET_CHANGE, kindHint, svg)` → new version of `agent-<kind>` (origin agent). MonitorBus span `visual.icon`.
- `StyleGuideService` — versioned guide in `icon_style_guide`, seeded from `visual/style-guide.md`; `propose(text, actor, reason)` requires `SafetyGate.require(UI_ASSET_CHANGE, "style-guide")`. Agents improve the drawing prompt via `PromptLibrary.propose("visual.icon.generate", ...)`.
- `VisualStore` / `JdbcVisualStore` — tables `icon` (unique icon_id+version, ACTIVE/SUPERSEDED), `icon_binding` (unique entity_type+entity_id), `icon_style_guide` (V17); audit columns + `RevisionLog`.

REST (`web.VisualController`, `/api/visual`): GET `/presets`; GET `/icons/{id}[?version=]` (JSON); GET `/icons/{id}.svg` (image/svg+xml, `Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'`, nosniff); POST `/icons/generate` `{kindHint, description, requestedBy}`; PUT `/bindings/{entityType}/{entityId}` `{iconId}`; GET `/style-guide`.

Style: `src/main/resources/visual/style-guide.md` (from lucasmarkes/hairline rules and leonxlnx/taste-skill). Icons use `currentColor`, so the frontend theme colours them.

## Node and module illustrations
- Entity types: `module` (catalog moduleId) and `node` (`agentId + "/" + geneId`) besides device/tool/agent. Because node ids contain `/`, bind with POST `/api/visual/bindings` `{entityType, entityId, iconId}`; GET `/api/visual/bindings?entityType=` lists `IconBinding {entityType, entityId, iconId}` for the canvas (all types when omitted).
- `ModuleIconBinder` (a `genome.ModuleListener`, notified by `JdbcModuleCatalog` after `register` — CREATE_CODE_MODULE and master-created modules — and `markReused`) asynchronously asks `IconGenerator` (kind hint = module name) for an icon and binds it as `("module", moduleId)`; skipped when already bound, and silently when no LLM is reachable (the generator fails; the canvas falls back to presets).
