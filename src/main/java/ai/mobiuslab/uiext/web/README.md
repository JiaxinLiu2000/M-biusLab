# ai.mobiuslab.uiext.web

REST `/api/ui-extensions` (`UiExtensionController`):

| Method | Path | Body / result |
|---|---|---|
| POST | `/api/ui-extensions` | `{projectId, extensionId, title, description, files: {path: content}, requestedBy}` → `UiProposal` |
| GET | `/api/ui-extensions/{proposalId}` | `UiProposal` |
| GET | `/api/ui-extensions/applied` | latest applied `UiProposal` per extension |
| POST | `/api/ui-extensions/{extensionId}/rollback` | `{reason, requestedBy}` → restored (or rolled-back) proposal |
| POST | `/api/ui-extensions/proposals/{id}/resolve` | `{answer?}` (`approve`/`deny` or `retry`/`discard`) → `UiProposal` |
| GET | `/api/ui-extensions/proposals/{id}/screenshot` | `image/png` reviewed by the safety officer |
