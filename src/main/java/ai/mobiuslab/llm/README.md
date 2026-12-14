# ai.mobiuslab.llm

Single gateway for every model call. There is exactly one transport: the **locally installed Claude Code CLI**
(`claude -p`). No cloud HTTP client, no API key, no provider routing.

## Main classes
- `LlmGateway` (contract) → `DefaultLlmGateway`: model resolution (`ModelRegistry` role `worker` by default), `Backoff`
  retries of retryable errors, two Resilience4j circuit breakers (`claude-chat`, `claude-decision`; only transient
  failures count), Caffeine idempotent result cache for `temperature == 0` (10 min, 2000 entries, key = `Json.sha256`
  of request + schema), empty-content/`length` retry with a doubled reply budget, monitor span (`SourceKind.LLM`,
  sourceId = callerModule) plus `LLM_CALL` / `DECISION` event with model, tokens, cache hit, cost, latency.
- `chatStructured`: the JSON Schema is sent with the request, the reply is fence-stripped, parsed and validated
  (networknt, 2020-12); failures append the reply plus a user message listing the errors; 1 +
  `mobius.llm.structured-retries` (3) attempts, then `LLM_BAD_OUTPUT`.
- `ClaudeCliClient`: one `claude -p` process per call, started in a scratch directory under `mobius.home/llm` with
  `--output-format json --safe-mode --no-session-persistence --strict-mcp-config --disable-slash-commands
  --permission-prompts none --tools "" --system-prompt-file <file>`, so a platform call never picks up the
  repository's CLAUDE.md, MCP servers, hooks or settings. The prompt goes in on stdin, system messages into the
  prompt file. Per-model `Semaphore` cap (`mobius.llm.max-concurrency-per-model`), hard timeout with
  `destroyForcibly`. Usage comes from the CLI envelope: prompt = `input + cache_read + cache_creation`,
  cached = `cache_read_input_tokens`, completion = `output_tokens`; `stop_reason=max_tokens` → `length`;
  `total_cost_usd` is the call's real cost and wins over the catalog estimate; `session_id` is the request id.
  - `maxTokens` is a soft budget: the CLI has no `max_tokens`, so it is stated in the system prompt.
  - `temperature` is ignored by the CLI; the gateway still uses `0.0` as the result-cache key.
  - A JSON Schema travels in the system prompt, not as `--json-schema`: Windows strips the quotes out of a JSON
    command-line argument. The gateway validates and repairs the reply either way.
  - The last line of every system prompt sets the output language (`mobius.claude.output-language`, default
    `English`), after the caller's own prompt so it outranks a request that asks for another language.
  - `webSearch` / `webFetch` run the same process with `--tools WebSearch` / `--tools WebFetch`; they are the
    platform's only search and page-fetch backends (`master.WebSearchTool`, `master.WebResearch`).
- `ChatMessage.parts`: optional image content (`ContentPart.image(mime, bytes)`, ≤ 4 MB per image, ≤ 4 images).
  Images are written into the call's scratch directory and the CLI reads them with `--tools Read --add-dir`.
  `content` keeps the text for accounting. Used by `vision.describe` (role `vision`).
- `DecisionClient`: typed decisions — one state, many independent questions, answered in a single schema-pinned
  call on the cheapest model (`haiku`, role `decision`). Answer kinds: `noul` (calibrated probability),
  `choice` (one option key), `score` (rubric level index), each with a confidence. A missing answer is
  `LLM_BAD_OUTPUT`. `DecisionQuestion` / `DecisionAnswer` / `DecisionRequest` / `DecisionResult` are the contract
  used by `JEV`-style callers: `runtime.node.DecisionNode`, `safety.review.FastSafetyScreen`, the evolution
  anti-cheat reviewer and the master council.
- `ModelRegistry`: `classpath:models.yml` (provider, USD per 1M input/cachedInput/output, context, roles, optional
  `requestDefaults`); `requestBody` deep-merges a model's defaults under the caller `extraBody` (caller wins);
  `cost = ((prompt-cached)*in + cached*cachedIn + completion*out) / 1e6` — only a fallback estimate, the CLI reports
  the real cost. Ids are CLI model aliases: `opus` (role master), `sonnet` (worker, referee, structured, vision),
  `haiku` (judge, decision).
- Reasoning policy (`ChatRequest.withThinking` / `withEffort` → `reasoning.thinking` / `reasoning.effort` →
  CLI `--effort`): master planning, council and evolution reflect/mutate run with thinking on and
  `REASONING_MAX_TOKENS` (8192); judges, safety review and chat run with it off; `LlmNode` is off unless the gene
  config says `thinking: true`, and `effort: low|medium|high|xhigh|max` overrides it. Catalog defaults:
  opus `high`, sonnet `medium`, haiku `low`.
- `UsageMeter implements UsageReport`: LongAdder aggregates by model/module/agent (incl. calls in the last minute,
  failures), budget WARN once at `credit * warnRatio`; async batch insert into `llm_call` via `LlmCallRepository`.
- `LlmProperties` (`mobius.llm.*`) and `MobiusProperties.Claude` (`mobius.claude.*`: `cli-path`, `timeout`,
  `decision-timeout`, `max-retries`): defaults in code, no YAML required.

## Failure modes
- CLI not installed / not on PATH → `LLM_UNAVAILABLE` before any process starts (`/api/health` reports
  `providers.claudeCli`).
- Non-zero exit or an error envelope → `EXTERNAL_FAILURE` / `LLM_UNAVAILABLE`, retryable except `error_max_turns`.
- Timeout → the process is killed and the call fails `TIMEOUT` (retryable).
