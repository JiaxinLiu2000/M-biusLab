# common.audit

- `RevisionLog`: append-only `entity_revision` history. Every repository calls `record(entityType, entityId, operation, actor, reason, before, after)` on each change; before/after are serialized canonically (capped at 60k chars).

Stateless and thread-safe; writes share the caller's transaction.
