# runtime.node

`Node` implementations executed by `GraphExecutor`, one per `NodeKind`:

- `InputNode` / `OutputNode`: pass the merged input through (OUTPUT values become the run output).
- `LlmNode`: renders the gene's prompt and calls `LlmGateway`. Default vars: `role`, `description`, `skills` (`(none)`), `input` (input JSON minus `config.inputExclude` keys). With `config.jsonSchema`, or when the genome has `params.outputSchema` and this is the last LLM node before OUTPUT, it uses `chatStructured` (schema validation + retries) and merges the fields into the output.
- `DecisionNode`: asks Decision questions; flattened answers drive conditional edges.
- `CodeNode`: calls a registered `CodeFunction`.
- `ToolNode` / `LabNode` (via `LabCallNode`): invoke lab tools permitted by `permissions.tools` / `permissions.labs`.
- `MemoryReadNode` / `MemoryWriteNode`: search and write memory notes. MEMORY_READ config `queryFromInput` (query = joined input strings when `queryKey` is absent) and `compact` (one Markdown line per hit with note id; `(none)`/`(unavailable)`, never fails the run) power skill retrieval.
- `SubagentCallNode`: runs another agent with depth limiting.
- `Cfg`: typed accessors over node config maps.

Nodes are stateless Spring components and thread-safe.
