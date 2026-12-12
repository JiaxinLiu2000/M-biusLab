# ai.mobiuslab.people

Researchers sharing one Mobius Lab platform: who is talking, per-researcher history and what the master remembers about each person.

## Responsibilities
- **Identity** (`ResearcherContext`): every request carries `X-Mobius-Researcher: <id>` (EventSource clients use the
  `?researcher=<id>` query parameter). Missing/invalid ids (allowed: `[A-Za-z0-9._@-]{1,80}`) resolve to the default
  researcher `user` (seeded by `V20__people_cluster.sql`). Unknown valid ids are auto-registered so a new computer
  works immediately. The resolved `Researcher` is cached per request; `last_seen_at` is updated at most every 30 s.
- **Directory** (`ResearcherService`, `JdbcResearcherStore`): table `researcher` (display name, role/title,
  description, preferences JSON, audit columns, soft delete, RevisionLog). Upsert is idempotent by id.
- **Speaker context**: `speaker(researcherId, agentId)` renders name, role, description and the agent's current
  PERSON note. The master's chat (`master.chat.answer`), inbox planner (`master.inbox.handle`) and preparation
  planner (`master.prep.reply`) prompts receive it as the volatile `{{speaker}}` segment.
- **PERSON memory** (`remember`): after each chat message the master's PUBLIC note (kind `PERSON`, tags
  `person`, `researcher:<id>`) is rewritten with interests (frequent keywords) and the last 8 requests; the
  previous note is invalidated with `supersededBy` = new note and linked from it. The current note id per
  (researcher, agent) lives in `researcher_memory`. Updates are serialized per (researcher, agent) by a lock and
  run on a separate virtual thread from `ProjectService.postUserMessage`, so chat replies never wait for memory.

## Thread safety
Stateless apart from `ConcurrentHashMap`s (touch throttle, per-key `ReentrantLock`s).

See `web/README.md` for the REST API.
