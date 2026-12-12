# vision

Image understanding for agents via the `vision` model role (`sonnet` on the local Claude CLI).

## Main classes
- `VisionDescribeTool` (lab tool `vision.describe`): operation `describe {path, question?, area? PRIVATE|SHARED}`.
  Resolves the path inside the caller's workspace (confined by `WorkspaceManager`), asks `SafetyGate` for WORKSPACE_READ
  (target = resolved file path; protected paths such as referee / held-out / secrets are denied) and NETWORK (the
  image is sent to the model endpoint), reads the file (shared read lock for SHARED; png/jpg/webp/gif, ≤ 4 MB), sends
  one user message with a text part + `image_url` data-URL part through `LlmGateway` with thinking off, returns
  `{text, model}`. Emits `TOOL_CALL` monitor events (start, done/failed). Retries/backoff/timeouts come from the gateway.
- `VisionDescribeToolRegistrar`: registers the tool as SYSTEM on `ApplicationReadyEvent`; listed in
  `mobius.master.default-sub-agent-labs` defaults.

## Dependencies
`lab`, `llm`, `workspace`, `safety`, `monitor`.
