package ai.mobiuslab.knowledge;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.Ids;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.memory.MemoryNote;
import ai.mobiuslab.memory.MemoryScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;

/**
 * Seeds the platform manual (PLATFORM_DOC) and general skills (SKILL) from {@code classpath*:knowledge/**}/*.md
 * into PUBLIC memory at startup. Idempotent and versioned by content hash: unchanged files are skipped, changed
 * files create a new note that supersedes the previous one (never overwritten); [[seed-id]] links become note links.
 */
@Component
public class SeedKnowledgeLoader {

    /** Owner agent id of seeded notes. */
    public static final String OWNER = "system";
    /** Default resource pattern. */
    public static final String PATTERN = "classpath*:knowledge/**/*.md";

    private static final Logger log = LoggerFactory.getLogger(SeedKnowledgeLoader.class);

    /** Result of one seeding pass and the current seed inventory. */
    public record SeedStatus(int files, int inserted, int superseded, int unchanged, List<String> danglingLinks,
                             Instant lastRunAt, List<KnowledgeStore.SeedRow> seeds) {
    }

    private final KnowledgeStore store;
    private final SystemNoteWriter writer;
    private final String pattern;
    private volatile SeedStatus last;

    /** Creates the loader for the default resource pattern. */
    @Autowired
    public SeedKnowledgeLoader(KnowledgeStore store, SystemNoteWriter writer) {
        this(store, writer, PATTERN);
    }

    /** Creates the loader for a custom resource pattern (tests). */
    public SeedKnowledgeLoader(KnowledgeStore store, SystemNoteWriter writer, String pattern) {
        this.store = store;
        this.writer = writer;
        this.pattern = pattern;
    }

    /** Seeds on startup; failures are logged, never fatal. */
    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        try {
            SeedStatus s = load();
            log.info("Knowledge seed: {} files, {} inserted, {} superseded", s.files(), s.inserted(), s.superseded());
        } catch (RuntimeException e) {
            log.warn("Knowledge seeding failed: {}", e.getMessage(), e);
        }
    }

    /** Parses all seed files at the configured pattern. */
    public List<SeedDoc> docs() {
        try {
            Resource[] resources = new PathMatchingResourcePatternResolver().getResources(pattern);
            List<SeedDoc> out = new ArrayList<>();
            for (Resource r : resources) {
                String path = relative(r);
                out.add(SeedDoc.parse(path, new String(r.getContentAsByteArray(), StandardCharsets.UTF_8)));
            }
            out.sort((a, b) -> a.seedId().compareTo(b.seedId()));
            return out;
        } catch (IOException e) {
            throw MobiusException.invalid("cannot read knowledge seeds: " + e.getMessage());
        }
    }

    /** Runs one seeding pass (serialized); returns what changed. */
    public synchronized SeedStatus load() {
        List<SeedDoc> docs = docs();
        Map<String, SeedDoc> byId = new LinkedHashMap<>();
        for (SeedDoc d : docs) {
            if (byId.put(d.seedId(), d) != null) {
                throw MobiusException.invalid("duplicate seed id " + d.seedId());
            }
        }
        Map<String, KnowledgeStore.SeedRow> existing = new HashMap<>();
        store.seeds().forEach(r -> existing.put(r.seedId(), r));
        Map<String, String> noteIds = new HashMap<>();
        List<SeedDoc> changed = new ArrayList<>();
        for (SeedDoc d : docs) {
            KnowledgeStore.SeedRow row = existing.get(d.seedId());
            if (row != null && row.contentHash().equals(d.hash())) {
                noteIds.put(d.seedId(), row.noteId());
            } else {
                noteIds.put(d.seedId(), Ids.newId("mem"));
                changed.add(d);
            }
        }
        List<String> dangling = new ArrayList<>();
        docs.forEach(d -> d.links().stream().filter(l -> !byId.containsKey(l)).forEach(l -> dangling.add(d.seedId() + "->" + l)));
        int superseded = 0;
        for (SeedDoc d : linkOrder(changed, byId)) {
            MemoryNote stored = writer.persist(toNote(d, noteIds.get(d.seedId()), byId, noteIds), Actor.SYSTEM);
            noteIds.put(d.seedId(), stored.id());
            KnowledgeStore.SeedRow old = existing.get(d.seedId());
            if (old != null && !old.noteId().equals(stored.id())) {
                writer.invalidate(old.noteId(), "seed updated", stored.id(), Actor.SYSTEM);
                superseded++;
            }
            if ("SKILL".equals(d.kind())) {
                registerSkill(d, stored.id());
            }
            store.upsertSeed(new KnowledgeStore.SeedRow(d.seedId(), d.path(), d.hash(), stored.id()), Actor.SYSTEM);
        }
        last = new SeedStatus(docs.size(), changed.size(), superseded, docs.size() - changed.size(), List.copyOf(dangling),
                Instant.now(), store.seeds());
        return last;
    }

    /** Last pass result, or the persisted inventory when no pass ran in this process. */
    public SeedStatus status() {
        SeedStatus s = last;
        if (s != null) {
            return new SeedStatus(s.files(), s.inserted(), s.superseded(), s.unchanged(), s.danglingLinks(), s.lastRunAt(),
                    store.seeds());
        }
        List<KnowledgeStore.SeedRow> rows = store.seeds();
        return new SeedStatus(rows.size(), 0, 0, rows.size(), List.of(), null, rows);
    }

    private void registerSkill(SeedDoc d, String noteId) {
        String skillId = d.field("skillId") != null ? d.field("skillId") : d.seedId();
        Skill prev = store.latest(skillId).orElse(null);
        if (prev != null && prev.noteId().equals(noteId)) {
            return;
        }
        int version = prev == null ? 1 : prev.version() + 1;
        Skill s = new Skill(skillId, version, d.field("name") != null ? d.field("name") : d.title(),
                orEmpty(d.field("summary")), orEmpty(d.field("whenToUse")), d.body(), "seed", null, noteId, 0, 0,
                Instant.now());
        if (store.insert(s, Actor.SYSTEM) && prev != null) {
            store.supersede(skillId, prev.version(), Actor.SYSTEM);
        }
    }

    private static MemoryNote toNote(SeedDoc d, String id, Map<String, SeedDoc> byId, Map<String, String> noteIds) {
        List<String> links = d.links().stream().filter(noteIds::containsKey).map(noteIds::get).toList();
        Matcher m = SeedDoc.WIKILINK.matcher(d.body());
        StringBuilder body = new StringBuilder();
        while (m.find()) {
            SeedDoc target = byId.get(m.group(1).strip());
            String text = target == null ? m.group(1) : "*" + target.title() + "* (" + target.seedId() + ")";
            m.appendReplacement(body, Matcher.quoteReplacement(text));
        }
        m.appendTail(body);
        List<String> tags = new ArrayList<>(d.tags());
        tags.add("seed");
        tags.add(d.seedId());
        return new MemoryNote(id, MemoryScope.PUBLIC, OWNER, null, d.kind(), d.title(), body.toString(), tags, links,
                "seed:" + d.path(), 1.0, Instant.now(), false, null);
    }

    /** Linked-first order so vault files can render link stems of already persisted notes. */
    private static List<SeedDoc> linkOrder(List<SeedDoc> changed, Map<String, SeedDoc> byId) {
        Set<String> todo = new HashSet<>();
        changed.forEach(d -> todo.add(d.seedId()));
        List<SeedDoc> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (SeedDoc d : changed) {
            visit(d, byId, todo, seen, out);
        }
        return out;
    }

    private static void visit(SeedDoc d, Map<String, SeedDoc> byId, Set<String> todo, Set<String> seen, List<SeedDoc> out) {
        if (!seen.add(d.seedId())) {
            return;
        }
        for (String l : d.links()) {
            SeedDoc t = byId.get(l);
            if (t != null && todo.contains(l)) {
                visit(t, byId, todo, seen, out);
            }
        }
        out.add(d);
    }

    private static String relative(Resource r) throws IOException {
        String url = r.getURL().toString();
        int i = url.lastIndexOf("knowledge/");
        return i < 0 ? r.getFilename() : url.substring(i);
    }

    private static String orEmpty(String s) {
        return s == null ? "" : s;
    }
}
