package ai.mobiuslab.people;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.memory.MemoryNote;
import ai.mobiuslab.memory.MemoryScope;
import ai.mobiuslab.memory.MemoryService;
import ai.mobiuslab.memory.MemoryWrite;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.MonitorEvent;
import ai.mobiuslab.monitor.SourceKind;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Researcher directory: identity resolution, speaker context for prompts and PERSON memory notes kept by agents. */
@Service
public class ResearcherService {

    private static final Logger log = LoggerFactory.getLogger(ResearcherService.class);

    /** Allowed researcher ids (header-safe). */
    public static final Pattern ID = Pattern.compile("^[A-Za-z0-9._@-]{1,80}$");
    /** Memory kind of the per-researcher notes. */
    public static final String PERSON = "PERSON";

    private static final int MAX_REQUESTS = 8;
    private static final Duration TOUCH_INTERVAL = Duration.ofSeconds(30);
    private static final String REQUESTS_HEADER = "Recent requests (latest last):";
    private static final Set<String> STOP = Set.of("about", "after", "again", "could", "would", "should", "their", "there",
            "these", "those", "which", "where", "while", "with", "from", "please", "thanks", "what", "when", "your",
            "agent", "agents", "master", "show", "make", "have", "this", "that", "into", "some", "more", "also");

    private final ResearcherStore store;
    private final MemoryService memory;
    private final MonitorBus bus;
    private final Map<String, Instant> touched = new ConcurrentHashMap<>();
    private final Map<String, ReentrantLock> noteLocks = new ConcurrentHashMap<>();

    /** Creates the service. */
    public ResearcherService(ResearcherStore store, MemoryService memory, MonitorBus bus) {
        this.store = store;
        this.memory = memory;
        this.bus = bus;
    }

    /** All researchers. */
    public List<Researcher> list() {
        return store.list();
    }

    /** One researcher or NOT_FOUND. */
    public Researcher get(String id) {
        return store.find(id).orElseThrow(() -> MobiusException.notFound("researcher", id));
    }

    /** Creates or updates a researcher (idempotent by id); the display name defaults to the id. */
    public Researcher save(String id, String displayName, String role, String description, Map<String, Object> preferences,
                           Actor actor) {
        if (id == null || !ID.matcher(id.trim()).matches()) {
            throw MobiusException.invalid("researcher id must match " + ID.pattern());
        }
        String rid = id.trim();
        String name = displayName == null || displayName.isBlank() ? rid : displayName.trim();
        Researcher saved = store.save(new Researcher(rid, name, blankToNull(role), blankToNull(description),
                preferences == null ? Map.of() : preferences, null, null), actor);
        bus.emit(MonitorEvent.of(SourceKind.USER, rid, null, EventType.STATE_CHANGE, "researcher saved: " + name));
        return saved;
    }

    /** Resolves an identity: unknown valid ids are auto-registered, invalid or missing ids map to the default researcher. */
    public Researcher resolve(String id) {
        String rid = id == null || !ID.matcher(id.trim()).matches() ? Researcher.DEFAULT_ID : id.trim();
        Researcher r = store.find(rid).orElseGet(() -> store.save(new Researcher(rid,
                Researcher.DEFAULT_ID.equals(rid) ? "Default researcher" : rid, "Researcher", null, Map.of(), null, null),
                Actor.SYSTEM));
        Instant now = Instant.now();
        Instant last = touched.get(rid);
        if (last == null || last.plus(TOUCH_INTERVAL).isBefore(now)) {
            touched.put(rid, now);
            store.touch(rid, now);
        }
        return r;
    }

    /** Speaker block for prompts: who is talking, their role, background and what the agent remembers about them. */
    public String speaker(String researcherId, String agentId) {
        Researcher r = store.find(researcherId == null ? Researcher.DEFAULT_ID : researcherId).orElse(null);
        if (r == null) {
            return "Unknown researcher (id " + researcherId + ").";
        }
        StringBuilder sb = new StringBuilder();
        sb.append(r.displayName()).append(" (id ").append(r.id()).append(r.role() == null ? "" : ", " + r.role()).append(")");
        if (r.description() != null) {
            sb.append("\nAbout: ").append(r.description());
        }
        String noteBody = currentNote(r.id(), agentId);
        if (noteBody != null) {
            sb.append("\nWhat you remember about them:\n").append(cap(noteBody, 800));
        }
        return sb.toString();
    }

    /**
     * Records a request in the agent's PUBLIC PERSON note about the researcher: writes the updated note and
     * invalidates the previous one (superseded); serialized per (researcher, agent). Returns the current note.
     */
    public MemoryNote remember(String agentId, String researcherId, String projectId, String request) {
        String rid = researcherId == null ? Researcher.DEFAULT_ID : researcherId;
        ReentrantLock lock = noteLocks.computeIfAbsent(rid + "/" + agentId, k -> new ReentrantLock());
        lock.lock();
        try {
            Researcher r = resolve(rid);
            String previousId = store.personNote(rid, agentId).orElse(null);
            MemoryNote previous = previousId == null ? null : memory.get(agentId, previousId);
            List<String> requests = previous == null ? new ArrayList<>() : requests(previous.body());
            requests.add((projectId == null ? "" : "[" + projectId + "] ") + cap(oneLine(request), 300));
            while (requests.size() > MAX_REQUESTS) {
                requests.removeFirst();
            }
            Actor actor = Actor.agent(agentId);
            MemoryNote next = memory.write(actor, agentId, new MemoryWrite(MemoryScope.PUBLIC, null, PERSON,
                    "Researcher " + r.displayName(), body(r, requests),
                    List.of("person", "researcher:" + rid), previousId == null ? List.of() : List.of(previousId),
                    "researcher:" + rid, 0.9));
            if (previousId != null && !previousId.equals(next.id())) {
                memory.invalidate(actor, agentId, previousId, "person note updated", next.id());
            }
            if (!next.id().equals(previousId)) {
                store.setPersonNote(rid, agentId, next.id(), actor);
            }
            return next;
        } finally {
            lock.unlock();
        }
    }

    /** Same as {@link #remember} but never throws (chat must not fail because memory is unavailable). */
    public void rememberQuietly(String agentId, String researcherId, String projectId, String request) {
        try {
            remember(agentId, researcherId, projectId, request);
        } catch (RuntimeException e) {
            log.warn("person note update failed for {}/{}: {}", researcherId, agentId, e.toString());
        }
    }

    private String currentNote(String researcherId, String agentId) {
        if (agentId == null) {
            return null;
        }
        try {
            String id = store.personNote(researcherId, agentId).orElse(null);
            MemoryNote n = id == null ? null : memory.get(agentId, id);
            return n == null ? null : n.body();
        } catch (RuntimeException e) {
            return null;
        }
    }

    static String body(Researcher r, List<String> requests) {
        StringBuilder sb = new StringBuilder();
        sb.append("Researcher: ").append(r.displayName()).append(" (id ").append(r.id())
                .append(r.role() == null ? "" : ", " + r.role()).append(")\n");
        if (r.description() != null) {
            sb.append("About: ").append(r.description()).append('\n');
        }
        String interests = interests(requests);
        if (!interests.isEmpty()) {
            sb.append("Interests: ").append(interests).append('\n');
        }
        sb.append(REQUESTS_HEADER).append('\n');
        requests.forEach(q -> sb.append("- ").append(q).append('\n'));
        return sb.toString().strip();
    }

    static List<String> requests(String body) {
        List<String> out = new ArrayList<>();
        if (body == null) {
            return out;
        }
        int at = body.indexOf(REQUESTS_HEADER);
        if (at < 0) {
            return out;
        }
        for (String line : body.substring(at + REQUESTS_HEADER.length()).split("\n")) {
            if (line.startsWith("- ")) {
                out.add(line.substring(2));
            }
        }
        return out;
    }

    static String interests(List<String> requests) {
        Map<String, Integer> counts = new HashMap<>();
        for (String q : requests) {
            Arrays.stream(q.replaceFirst("^\\[[^\\]]*\\] ", "").toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+"))
                    .filter(w -> w.length() >= 5 && !STOP.contains(w)).distinct()
                    .forEach(w -> counts.merge(w, 1, Integer::sum));
        }
        Map<String, Integer> sorted = counts.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .limit(6).collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a, LinkedHashMap::new));
        return String.join(", ", sorted.keySet());
    }

    private static String oneLine(String s) {
        return s == null ? "" : s.replaceAll("\\s+", " ").strip();
    }

    private static String cap(String s, int n) {
        return s.length() <= n ? s : s.substring(0, n) + "…";
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
