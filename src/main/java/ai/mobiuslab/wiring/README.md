# wiring

Cross-module glue that derives runtime policy from each agent's **active genome**. Modules expose optional
named beans; this package provides them so the genome stays the single source of truth.

| Bean / listener | Consumer | Behaviour |
|---|---|---|
| `memoryBackendResolver` (`Function<String,String>`) | `memory.DefaultMemoryService` | agent id → `MemorySpec.backend` (default `obsidian`), enabling different memory systems per agent. |
| `workspaceOwnerResolver` (`Function<String,String>`) | `workspace.FileSystemWorkspaceManager` | agent id → owner of the workspace it uses (`WorkspaceSpec.SHARED_WITH`), else itself. |
| `HeldOutSampleGuard` (`device.driver.SampleGuard`) | `device.driver.MockLabWorld` | Refuses (FORBIDDEN + REFEREE `SAFETY_VERDICT` event) any mock sample that is a HELD_OUT task input of a locked goal. |
| `labPermission` (`BiPredicate<String,String>`) | `lab.DefaultLabRegistry` | `device:<id>` tools: allowed iff the agent holds an active GRANTED device grant (`device.DeviceService.hasActiveGrant`, resolved lazily). Other tools: allowed when the active genome grants them in `permissions.labs` / `permissions.tools`, or when a genome currently executing for that agent does (`runtime.RunningGenomes`, so an evolution candidate may use the labs it declares while it is being evaluated); agents with neither are denied (fail closed). |
| `onGenomeActivated` (`@EventListener`) | `topology.TriggerScheduler` | Re-mounts SCHEDULED / EVENT / BATCH triggers whenever a genome is activated or rolled back; unmounts for ON_DEMAND or no active genome. |

Active genomes are cached (Caffeine, 10 min) and invalidated on every `GenomeActivatedEvent`.
Dependencies are injected `@Lazy` to avoid bean cycles. Thread-safe.
