# core/preview

`mountPreview(Component, {slot, extensionId, proposalId})`: entry for `/__preview__/<proposalId>` (served by the `mobius-preview`
plugin in `vite.config.ts` from `${MOBIUS_HOME:-../runtime}/uiext/staging/<proposalId>/<extensionId>/`). Renders the shell with only that
extension, opened. Unknown ids → 404. Theme proposals: `/__preview__/theme/<proposalId>`.
