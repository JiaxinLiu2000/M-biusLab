package ai.mobiuslab.knowledge;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.memory.HashingEmbedder;
import ai.mobiuslab.memory.MemoryBackend;
import ai.mobiuslab.memory.MemoryHit;
import ai.mobiuslab.memory.MemoryNote;
import ai.mobiuslab.memory.MemoryQuery;
import ai.mobiuslab.memory.MemoryScope;
import ai.mobiuslab.memory.MemoryService;
import ai.mobiuslab.memory.MemoryWrite;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** In-memory fakes: a PUBLIC-readable memory service with deterministic hashing similarity and a knowledge store. */
public final class KnowledgeFakes {

    private KnowledgeFakes() {
    }

    /** Memory fake that is also the system note writer; every agent may read PUBLIC notes only. */
    public static final class Memory implements MemoryService, SystemNoteWriter {
        /** Stored notes by id. */
        public final Map<String, MemoryNote> notes = new ConcurrentHashMap<>();
        private final HashingEmbedder embedder = new HashingEmbedder();

        @Override
        public MemoryNote persist(MemoryNote note, Actor actor) {
            notes.put(note.id(), note);
            return note;
        }

        @Override
        public void invalidate(String noteId, String reason, String supersededBy, Actor actor) {
            MemoryNote n = notes.get(noteId);
            notes.put(noteId, new MemoryNote(n.id(), n.scope(), n.ownerAgentId(), n.groupId(), n.kind(), n.title(),
                    n.body(), n.tags(), n.links(), n.source(), n.confidence(), n.createdAt(), true, supersededBy));
        }

        @Override
        public MemoryNote write(Actor actor, String agentId, MemoryWrite write) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<MemoryHit> search(String agentId, MemoryQuery query) {
            float[] q = embedder.embed(query.text() == null ? "" : query.text());
            List<MemoryHit> out = new ArrayList<>();
            for (MemoryNote n : notes.values()) {
                if (n.scope() != MemoryScope.PUBLIC || (!query.includeInvalidated() && n.invalidated())
                        || (query.kinds() != null && !query.kinds().isEmpty() && !query.kinds().contains(n.kind()))
                        || (query.scopes() != null && !query.scopes().contains(n.scope()))) {
                    continue;
                }
                out.add(new MemoryHit(n, cosine(q, embedder.embed(n.title() + "\n" + n.body()))));
            }
            out.sort(Comparator.comparingDouble(MemoryHit::score).reversed());
            return out.subList(0, Math.min(out.size(), query.limit() <= 0 ? 10 : query.limit()));
        }

        @Override
        public MemoryNote get(String agentId, String noteId) {
            return notes.get(noteId);
        }

        @Override
        public void invalidate(Actor actor, String agentId, String noteId, String reason, String supersededBy) {
            invalidate(noteId, reason, supersededBy, actor);
        }

        @Override
        public GraphView graph(Map<String, String> filter) {
            return new GraphView(List.of(), List.of());
        }

        @Override
        public void registerBackend(MemoryBackend backend, Actor actor) {
            throw new UnsupportedOperationException();
        }

        private static double cosine(float[] a, float[] b) {
            double dot = 0, na = 0, nb = 0;
            for (int i = 0; i < a.length; i++) {
                dot += a[i] * b[i];
                na += a[i] * a[i];
                nb += b[i] * b[i];
            }
            return na == 0 || nb == 0 ? 0 : dot / Math.sqrt(na * nb);
        }
    }

    /** In-memory knowledge store. */
    public static final class Store implements KnowledgeStore {
        private final Map<String, SeedRow> seeds = new ConcurrentHashMap<>();
        /** All skill versions with their status. */
        public final List<Object[]> skills = new CopyOnWriteArrayList<>();
        private final List<Object[]> usage = new CopyOnWriteArrayList<>();

        @Override
        public Optional<SeedRow> seed(String seedId) {
            return Optional.ofNullable(seeds.get(seedId));
        }

        @Override
        public List<SeedRow> seeds() {
            return List.copyOf(seeds.values());
        }

        @Override
        public void upsertSeed(SeedRow row, Actor actor) {
            seeds.put(row.seedId(), row);
        }

        @Override
        public Optional<Skill> latest(String skillId) {
            return skills.stream().filter(r -> ((Skill) r[0]).skillId().equals(skillId) && "ACTIVE".equals(r[1]))
                    .map(r -> (Skill) r[0]).max(Comparator.comparingInt(Skill::version));
        }

        @Override
        public Optional<Skill> byNote(String noteId) {
            return skills.stream().map(r -> (Skill) r[0]).filter(s -> s.noteId().equals(noteId)).findFirst();
        }

        @Override
        public List<Skill> allLatest() {
            return skills.stream().filter(r -> "ACTIVE".equals(r[1])).map(r -> (Skill) r[0]).toList();
        }

        @Override
        public synchronized boolean insert(Skill skill, Actor actor) {
            boolean dup = skills.stream().anyMatch(r -> ((Skill) r[0]).skillId().equals(skill.skillId())
                    && ((Skill) r[0]).version() == skill.version());
            if (dup) {
                return false;
            }
            skills.add(new Object[]{skill, "ACTIVE"});
            return true;
        }

        @Override
        public void supersede(String skillId, int version, Actor actor) {
            skills.stream().filter(r -> ((Skill) r[0]).skillId().equals(skillId) && ((Skill) r[0]).version() == version)
                    .forEach(r -> r[1] = "SUPERSEDED");
        }

        @Override
        public void recordUsage(String skillId, int version, String agentId, boolean success) {
            usage.add(new Object[]{skillId, success});
        }

        @Override
        public Usage usage(String skillId) {
            long n = usage.stream().filter(u -> u[0].equals(skillId)).count();
            long ok = usage.stream().filter(u -> u[0].equals(skillId) && (Boolean) u[1]).count();
            return new Usage(n, ok);
        }
    }
}
