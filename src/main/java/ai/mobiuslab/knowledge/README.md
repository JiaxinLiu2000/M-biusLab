# ai.mobiuslab.knowledge

The knowledge every agent starts with. It contains a platform usage manual and general research and engineering skills. Agents retrieve it on demand from memory, so none of it is stuffed into prompts. It holds no domain knowledge: agents learn genomics, neuroscience and similar fields themselves.

## Seed content (`src/main/resources/knowledge/**`)
- `platform/*.md` holds `PLATFORM_DOC` notes, one per platform feature, plus `platform.index`.
- `skills/*.md` holds `SKILL` notes for general skills, plus `skill.index`.
- Format: flat YAML frontmatter (`id`, `title`, `kind`, `tags: [..]`; skills also have `skillId`, `name`, `summary`, `whenToUse`) followed by a Markdown body.
- Cross-links are written `[[<seed id>]]`. A link to an id that does not exist fails `KnowledgeTest`.

## Main classes
- `SeedKnowledgeLoader` runs at `ApplicationReadyEvent`. It is idempotent and serialized:
  - Each file is versioned by the sha256 of its content (`knowledge_seed` table). Unchanged files are skipped.
  - A new or changed file gets a new PUBLIC note owned by `system`.
  - The previous note is invalidated with `supersededBy`; notes are never overwritten.
  - `[[id]]` links become note links (note ids, assigned before persisting). In the body they are rewritten as `*Title* (id)`.
  - Linked notes are persisted first, so vault `## Links` show the right file stems.
  - Every SKILL seed also registers a `skill` row (`origin=seed`, next version).
- `SystemNoteWriter` / `ObsidianSystemNoteWriter` is the system-only PUBLIC write path. It calls `ObsidianQdrantBackend.persist/invalidate` directly, because `Actor.SYSTEM` has no agent row and so no PUBLIC grant in `MemoryService`. Use it only for seeding and for proposals the safety gate has approved.
- `DefaultSkillLibrary` (`SkillLibrary`):
  - `find`: semantic `MemoryService.search` as the calling agent (kinds `[SKILL]`, so the ACL applies). Hits map through `skill.note_id` to the latest ACTIVE version, with usage stats.
  - `propose`:
    - Calls `SafetyGate.require(MEMORY_SHARED_WRITE, target=skillId, content=body)` first.
    - Then writes a new PUBLIC note authored by the agent. It links to and supersedes the previous version's note, and the previous row becomes SUPERSEDED.
    - There is no lock around the remote calls. Races resolve through the unique key `(skill_id, version)`, with up to 3 retries; the losing note is invalidated.
  - `recordUse` appends to `skill_usage`.
  - Latest versions are cached in Caffeine and invalidated on writes.
- `KnowledgeStore` / `JdbcKnowledgeStore` cover the V18 tables `knowledge_seed`, `skill` (audit columns, soft delete, RevisionLog) and `skill_usage` (append-only).
- `web.KnowledgeController`:
  - `GET /api/knowledge/skills` returns all latest skills. With `?q=&agentId=&limit=` it runs `find` instead.
  - `GET /api/knowledge/skills/{id}` returns one skill.
  - `POST /api/knowledge/skills` takes `{agentId, draft:{skillId|null,name,summary,whenToUse,body}, reason}` and proposes a skill.
  - `GET /api/knowledge/seed-status` returns the seed inventory and the last pass.

## Retrieval wiring
- `GenomeTemplates.singleLlmAgent` is `INPUT -> MEMORY_READ("skills") -> LLM -> OUTPUT`.
  - The MEMORY_READ step uses `GenomeTemplates.skillRetrievalConfig()`: kinds SKILL and PLATFORM_DOC, PUBLIC scope, `queryFromInput`, limit 3, `compact` output under `skills`.
  - The LLM node excludes `skills` from `{{input}}`.
- `agent.generic.task` has a `{{skills}}` SYSTEM segment at volatility 5, placed before `{{input}}` at volatility 9.
- `LlmNode` defaults `skills` to `(none)`, so genomes without a MEMORY_READ node still render.
- The master's preparation planner uses `SkillLibrary.find(masterId, query, 3)`; see the master README.

## Dependencies
memory (`MemoryService`, `ObsidianQdrantBackend`), safety (lazy `ObjectProvider<SafetyGate>`), common (Ids, Json, RevisionLog).
