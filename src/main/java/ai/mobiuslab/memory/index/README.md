# memory.index

- `QdrantIndex`: Qdrant REST client for note vectors. Visibility is enforced with payload filters on `scope_key` / `invalidated`. When Qdrant is unreachable the index turns "degraded": callers fall back to MySQL search and mark rows for reindexing.

Thread-safe (immutable client + volatile degraded flag); all calls use timeouts.
