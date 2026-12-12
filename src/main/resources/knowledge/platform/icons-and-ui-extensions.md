---
id: platform.icons-and-ui-extensions
title: "Icons and UI extensions"
kind: PLATFORM_DOC
tags: [ui, icons, frontend]
---

# Icons and UI extensions

## Icons
Canvas entities (agents, devices, tools) get animated SVG icons: bound icon → preset → latest agent icon → generic. Generate with POST /api/visual/icons/generate {kindHint, description, requestedBy}; the SVG is sanitized (no scripts, external URLs, images, text; max 20 KB, use currentColor) and reviewed as UI_ASSET_CHANGE. The style guide is versioned; improve drawing via the visual.icon.generate prompt [[platform.prompt-library]].

## UI extensions
Agents (or the user via the master) may change the UI only inside frontend/src/extensions/<extensionId>/. Core UI (safety, chat, settings) is protected. Each change is validated, previewed, screenshotted and reviewed as FRONTEND_CHANGE (no screenshot → DENY) [[platform.safety-officer]], then applied; every applied version can be rolled back.

Tip: small, self-contained extensions; describe the purpose in the proposal. See [[platform.monitoring]] for verifying effects.
