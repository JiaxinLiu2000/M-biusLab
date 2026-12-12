# agent

Agent registry and the capability-guarded factory the master agent uses to create, edit and retire agents.

| Class | Purpose |
|---|---|
| `AgentFactory` / `AgentFactoryImpl` | `registerMaster`, `capabilityForMaster` (once per MASTER id), `create`, `edit` (new version, not activated), `delete` (soft, RETIRED), `selfEdit`, `list`, `get`. |
| `FactoryCapability` | Unforgeable token (package-private constructor); validated by identity against the issued map. Invalid → `MobiusException(FORBIDDEN)`. |
| `AgentRecord` | Row view of `agent`. |
| `AgentRepository` | JDBC access to `agent` (soft delete only). |

Every mutation: `SafetyGate.require` (AGENT_CREATE / GENOME_CHANGE / AGENT_DELETE, plus PERMISSION_CHANGE when the
permissions differ from the master's / current genome), `RevisionLog`, and a `SourceKind.MASTER` monitor span.

Dependencies: `GenomeService`, `RevisionLog`, `ObjectProvider<SafetyGate>` (lazy, avoids cycles), `MonitorBus`.
Threading: issued capabilities in a `ConcurrentHashMap`; no locks held during remote calls.
