# ai.mobiuslab

Root package of the Mobius Lab backend (Spring Boot). Each subpackage has its own README.

| Package | Purpose |
|---|---|
| `agent` | Agent registry (`AgentRecord`, `AgentRepository`) and `AgentFactory` (create master/sub agents). |
| `api` | REST controllers for health, monitor SSE, tasks, decisions, workspaces, memory graph, usage, agent detail and project canvas. |
| `common` | Shared types: `Actor`, `Ids`, `Json`, `MobiusException`/`ErrorCode`, `MobiusProperties`, `audit.RevisionLog`. |
| `device` | Hardware/software device registry, drivers and device grants exposed as lab tools. |
| `evolution` | Genome/team evolution engines, mutators (incl. `CREATE_CODE_MODULE`), objectives and trees. |
| `genome` | Immutable agent definitions (nodes, edges, models, permissions, memory, workspace) and the module catalog. |
| `lab` | Lab tool registry, Docker sandbox, python runner and agent-written tools. |
| `llm` | `LlmGateway` (chat, structured JSON with schema validation, Decision decisions). |
| `master` | Master agent: projects, chat/inbox, council, design docs, deploy, project folders. |
| `memory` | Memory service over the Obsidian vault, MySQL note index and Qdrant vectors. |
| `monitor` | `MonitorBus` events/spans, rolling stats and persistence. |
| `prompt` | Versioned `PromptLibrary` and YAML seed loading. |
| `runtime` | Graph executor and node implementations that run a genome. |
| `safety` | `SafetyGate`, rules, LLM review and the locked referee. |
| `tasks` | Task board with conversation tokens and user decisions. |
| `topology` | Team topologies, agent message bus, triggers and team runner. |
| `training` | Fine-tuning JSONL export (SFT / preference) of evolution traces, safety-gated (`DATA_EXPORT`). |
| `visual` | Icons and style guide (`IconService`). |
| `wiring` | Spring glue turning active genomes into runtime policies. |
| `workspace` | Confined agent / shared / project file areas with locks. |
