package ai.mobiuslab.knowledge;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.Ids;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.memory.MemoryHit;
import ai.mobiuslab.memory.MemoryNote;
import ai.mobiuslab.memory.MemoryQuery;
import ai.mobiuslab.memory.MemoryScope;
import ai.mobiuslab.memory.MemoryService;
import ai.mobiuslab.safety.ActionKind;
import ai.mobiuslab.safety.ActionProposal;
import ai.mobiuslab.safety.SafetyGate;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * {@link SkillLibrary} over the {@code skill} table and SKILL memory notes. Retrieval is semantic search through
 * the ACL-checked MemoryService; proposals pass the safety gate (MEMORY_SHARED_WRITE) and become a new PUBLIC note
 * version superseding the previous one. Latest versions are cached (Caffeine), invalidated on writes.
 */
@Service
public class DefaultSkillLibrary implements SkillLibrary {

    private static final int MAX_ATTEMPTS = 3;

    private final KnowledgeStore store;
    private final MemoryService memory;
    private final SystemNoteWriter writer;
    private final ObjectProvider<SafetyGate> safety;
    private final ai.mobiuslab.memory.Embedder embedder;
    private final Cache<String, Optional<Skill>> latest = Caffeine.newBuilder().maximumSize(5_000)
            .expireAfterWrite(Duration.ofMinutes(5)).build();

    /** Creates the library. */
    public DefaultSkillLibrary(KnowledgeStore store, MemoryService memory, SystemNoteWriter writer,
                               ObjectProvider<SafetyGate> safety, ai.mobiuslab.memory.Embedder embedder) {
        this.store = store;
        this.memory = memory;
        this.writer = writer;
        this.safety = safety;
        this.embedder = embedder;
    }

    /** {@inheritDoc} */
    @Override
    public List<Skill> find(String agentId, String query, int limit) {
        int n = limit <= 0 ? 5 : limit;
        List<MemoryHit> hits = memory.search(agentId, new MemoryQuery(query, List.of(MemoryScope.PUBLIC,
                MemoryScope.GROUP, MemoryScope.PRIVATE), List.of(), List.of("SKILL"), n * 3, false));
        Map<String, Skill> out = new LinkedHashMap<>();
        for (MemoryHit h : hits) {
            store.byNote(h.note().id()).flatMap(s -> cachedLatest(s.skillId()))
                    .ifPresent(s -> out.putIfAbsent(s.skillId(), s));
            if (out.size() >= n) {
                break;
            }
        }
        return List.copyOf(out.values());
    }

    /**
     * Ranks every latest PUBLIC skill against {@code query} by embedding similarity of name, summary and
     * when-to-use. Used for the user (who has no agent memory ACL); agents must use {@link #find}.
     */
    public List<Skill> findPublic(String query, int limit) {
        int n = limit <= 0 ? 5 : limit;
        float[] q = embedder.embed(query);
        return all().stream()
                .map(s -> Map.entry(s, ai.mobiuslab.memory.Embedder.cosine(q,
                        embedder.embed(s.name() + "\n" + s.summary() + "\n" + s.whenToUse()))))
                .sorted((a, b) -> Double.compare(b.getValue(), a.getValue()))
                .limit(n).map(Map.Entry::getKey).toList();
    }

    /** {@inheritDoc} */
    @Override
    public Skill get(String skillId) {
        return cachedLatest(skillId).orElseThrow(() -> MobiusException.notFound("skill", skillId));
    }

    /** {@inheritDoc} */
    @Override
    public Skill propose(Actor actor, String agentId, SkillDraft draft, String reason) {
        if (draft == null || blank(draft.name()) || blank(draft.body())) {
            throw MobiusException.invalid("skill draft needs name and body");
        }
        String skillId = blank(draft.skillId()) ? "skill.agent." + slug(draft.name()) : draft.skillId().strip();
        safety.getObject().require(ActionProposal.of(actor, ActionKind.MEMORY_SHARED_WRITE, skillId,
                "skill proposal by " + agentId + ": " + (reason == null ? "" : reason), draft.body()));
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            Skill prev = store.latest(skillId).orElse(null);
            int version = prev == null ? 1 : prev.version() + 1;
            List<String> links = prev == null ? List.of() : List.of(prev.noteId());
            MemoryNote note = writer.persist(new MemoryNote(Ids.newId("mem"), MemoryScope.PUBLIC, agentId, null, "SKILL",
                    draft.name().strip() + " (v" + version + ")", render(draft), List.of("skill", skillId), links,
                    "skill:" + skillId + "@" + version, 0.7, Instant.now(), false, null), actor);
            Skill s = new Skill(skillId, version, draft.name().strip(), orEmpty(draft.summary()),
                    orEmpty(draft.whenToUse()), draft.body(), "agent", agentId, note.id(), 0, 0, Instant.now());
            if (store.insert(s, actor)) {
                if (prev != null) {
                    store.supersede(skillId, prev.version(), actor);
                    writer.invalidate(prev.noteId(), "superseded by " + skillId + "@" + version, note.id(), actor);
                }
                latest.invalidate(skillId);
                return s;
            }
            writer.invalidate(note.id(), "lost version race", null, actor);
        }
        throw MobiusException.invalid("concurrent proposals for " + skillId + "; retry");
    }

    /** {@inheritDoc} */
    @Override
    public void recordUse(String skillId, String agentId, boolean success) {
        Skill s = get(skillId);
        store.recordUsage(skillId, s.version(), agentId, success);
        latest.invalidate(skillId);
    }

    /** {@inheritDoc} */
    @Override
    public List<Skill> all() {
        List<Skill> out = new ArrayList<>();
        for (Skill s : store.allLatest()) {
            out.add(withStats(s));
        }
        return out;
    }

    private Optional<Skill> cachedLatest(String skillId) {
        return latest.get(skillId, id -> store.latest(id).map(this::withStats));
    }

    private Skill withStats(Skill s) {
        KnowledgeStore.Usage u = store.usage(s.skillId());
        return new Skill(s.skillId(), s.version(), s.name(), s.summary(), s.whenToUse(), s.body(), s.origin(),
                s.authorAgentId(), s.noteId(), u.uses(), u.uses() == 0 ? 0 : (double) u.successes() / u.uses(),
                s.createdAt());
    }

    private static String render(SkillDraft d) {
        return "**Summary:** " + orEmpty(d.summary()) + "\n\n**When to use:** " + orEmpty(d.whenToUse()) + "\n\n" + d.body();
    }

    private static String slug(String name) {
        String s = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        return s.length() > 60 ? s.substring(0, 60) : s;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String orEmpty(String s) {
        return s == null ? "" : s;
    }
}
