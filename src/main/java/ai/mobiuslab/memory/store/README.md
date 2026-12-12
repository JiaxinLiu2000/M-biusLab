# memory.store

- `MemoryNoteStore`: metadata index of memory notes (`memory_note` table); the note body lives in the vault file.
- `JdbcMemoryNoteStore`: MySQL implementation with hand-written SQL, audit columns, soft delete and RevisionLog.
