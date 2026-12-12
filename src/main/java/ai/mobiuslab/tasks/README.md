# ai.mobiuslab.tasks

Task board and user decisions (PLAN §5 S9, DESIGN §11–§12).

## Main classes
- `TaskBoard` / `JdbcTaskBoard` — board of `TaskItem`s. Everyday ops: `add` (NEW), `start` (IN_PROGRESS), `complete` (DONE), `fail` (FAILED), `strikeAndReplace` (old STRUCK with `replacedBy` → new REPLACEMENT). `restructure` (new items PLANNED, old archived) and `archiveCompleted` need a `UserConversationToken` from `openConversation`; invalid/expired/revoked → `MobiusException(FORBIDDEN)`. Illegal transitions → `CONFLICT`. Every op: `task_event` row + `RevisionLog` + monitor span (`SourceKind.TASKS`).
- `UserConversationToken` — opaque capability; constructor is package-private. `resolveToken` rebuilds a handle from the `X-Conversation-Token` header; validity is always checked against `conversation_token` on use.
- `DecisionService` / `JdbcDecisionService` — `request` (emits `USER_ESCALATION`), `answer`, blocking `await(id, timeout)`, `open()`.
- `TasksProperties` (`mobius.tasks.conversation-ttl` default 30m, `mobius.tasks.decision-poll-interval` default 1s).

## Storage
`V12__tasks.sql`: `task_item`, `task_event`, `conversation_token`, `user_decision`. Soft delete only; archived items are never removed.

## Dependencies
`JdbcClient`, `PlatformTransactionManager`, `RevisionLog`, `MonitorBus`.

## Threading
Stateless services; DB is the source of truth. Updates use optimistic locking (`row_version`), multi-row ops run in one transaction. `await` blocks the caller (intended for virtual threads) on an in-process future and re-checks the DB every poll interval, so answers from other processes are seen.
