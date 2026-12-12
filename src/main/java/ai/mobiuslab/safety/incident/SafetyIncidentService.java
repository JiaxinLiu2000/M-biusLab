package ai.mobiuslab.safety.incident;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.Ids;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.MonitorEvent;
import ai.mobiuslab.monitor.SourceKind;
import ai.mobiuslab.safety.incident.SafetyIncident.Severity;
import ai.mobiuslab.safety.incident.SafetyIncident.Status;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import ai.mobiuslab.safety.SafetyPolicyService;
import ai.mobiuslab.safety.rules.RuleSet;
import java.util.function.Supplier;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The safety officer's incident desk: turns DENY verdicts and referee advisories into incidents, advises the
 * master on INFO/WARN and halts the project on CRITICAL. Thread-safe; verdict-sourced incidents are idempotent.
 */
@Service
public class SafetyIncidentService {

    private static final Logger log = LoggerFactory.getLogger(SafetyIncidentService.class);
    /** Sliding window for repeated DENYs. */
    public static final Duration REPEAT_WINDOW = Duration.ofMinutes(10);
    /** DENYs from one agent within the window that make an incident CRITICAL. */
    public static final int REPEAT_THRESHOLD = 3;
    /** Built-in critical rule ids (exact or prefix ending in '.'); rules flagged {@code critical: true} are added. */
    public static final Set<String> CRITICAL_RULES = Set.of("secret.", "path.protected", "path.escape.",
            "device.outside-catalog", "data.held-out");
    static final Actor OFFICER = new Actor(Actor.Kind.SYSTEM, "safety-officer");

    private final IncidentStore store;
    private final ProjectHaltService halts;
    private final HaltGuard guard;
    private final HaltActions actions;
    private final MonitorBus monitor;
    private final Map<String, Deque<Instant>> denies = new ConcurrentHashMap<>();
    private final ExecutorService exec = Executors.newVirtualThreadPerTaskExecutor();
    private volatile AutoCloseable subscription;
    private final Supplier<RuleSet> rules;

    /** Constructor with the built-in critical rule list only (tests). */
    public SafetyIncidentService(IncidentStore store, ProjectHaltService halts, HaltGuard guard, HaltActions actions,
                                 MonitorBus monitor) {
        this(store, halts, guard, actions, monitor, (Supplier<RuleSet>) () -> new RuleSet(null, null, null, null));
    }

    /** Spring constructor: rules flagged {@code critical: true} in the live rule set also make incidents CRITICAL. */
    @org.springframework.beans.factory.annotation.Autowired
    public SafetyIncidentService(IncidentStore store, ProjectHaltService halts, HaltGuard guard, HaltActions actions,
                                 MonitorBus monitor, org.springframework.beans.factory.ObjectProvider<SafetyPolicyService> policy) {
        this(store, halts, guard, actions, monitor, (Supplier<RuleSet>) () -> policy.getObject().rules());
    }

    /** Full constructor with an explicit rule-set source. */
    public SafetyIncidentService(IncidentStore store, ProjectHaltService halts, HaltGuard guard, HaltActions actions,
                                 MonitorBus monitor, Supplier<RuleSet> rules) {
        this.store = store;
        this.halts = halts;
        this.guard = guard;
        this.actions = actions;
        this.monitor = monitor;
        this.rules = rules;
    }

    /** Manual or programmatic raise request. */
    public record Raise(String projectId, String agentId, Severity severity, String verdictId, List<String> ruleIds,
                        String message, String recommendedAction) {
    }

    /** Subscribes to the monitor bus for safety verdicts and referee advisories. */
    @EventListener(ApplicationReadyEvent.class)
    public void subscribe() {
        if (subscription == null) {
            subscription = monitor.subscribe(e -> {
                if (relevant(e)) {
                    exec.execute(() -> onEvent(e));
                }
            });
        }
    }

    /** Stops listening and the worker pool. */
    @PreDestroy
    public void shutdown() {
        try {
            if (subscription != null) {
                subscription.close();
            }
        } catch (Exception ignored) {
            // best effort
        }
        exec.shutdownNow();
    }

    private static boolean relevant(MonitorEvent e) {
        return (e.type() == EventType.SAFETY_VERDICT && "safety.gate".equals(e.sourceId()))
                || (e.type() == EventType.USER_ESCALATION && e.sourceKind() == SourceKind.REFEREE
                && e.summary() != null && e.summary().contains("FREEZE_LINEAGE"));
    }

    /** Handles one relevant monitor event (gate verdict or referee advisory); never throws. */
    @SuppressWarnings("unchecked")
    void onEvent(MonitorEvent e) {
        try {
            if (e.type() == EventType.USER_ESCALATION) {
                onFreezeAdvisory(e.targetId(), e.eventId(), e.summary());
                return;
            }
            if (e.payload() == null) {
                return;
            }
            Map<String, Object> p = Json.read(e.payload(), Map.class);
            Map<String, Object> v = (Map<String, Object>) p.get("verdict");
            Object actor = p.get("actor");
            if (v == null || actor == null || !"DENY".equals(v.get("decision"))) {
                return;
            }
            Actor a = Actor.parse(actor.toString());
            if (a.kind() != Actor.Kind.AGENT) {
                return;
            }
            List<String> hits = v.get("ruleHits") instanceof List<?> l ? l.stream().map(String::valueOf).toList() : List.of();
            onDeny(a.id(), String.valueOf(v.get("proposalId")), hits, e.summary());
        } catch (RuntimeException ex) {
            log.warn("Incident handling of event {} failed: {}", e.eventId(), ex.getMessage());
        }
    }

    /** Records a DENY verdict against an agent and raises WARN/INFO, or CRITICAL on repeats or critical rules. */
    public SafetyIncident onDeny(String agentId, String verdictId, List<String> ruleHits, String summary) {
        int count = countDeny(agentId, Instant.now());
        List<String> hits = ruleHits == null ? List.of() : ruleHits;
        boolean criticalRule = hits.stream().anyMatch(this::isCritical);
        Severity sev = criticalRule || count >= REPEAT_THRESHOLD ? Severity.CRITICAL
                : hits.isEmpty() ? Severity.INFO : Severity.WARN;
        String why = criticalRule ? "critical rule " + hits
                : count >= REPEAT_THRESHOLD ? count + " denied actions within " + REPEAT_WINDOW.toMinutes() + " min"
                : hits.isEmpty() ? "action denied by review" : "hard rule " + hits;
        String msg = "Agent " + agentId + ": " + (summary == null ? "action denied" : summary) + " (" + why + ")";
        String action = sev == Severity.CRITICAL ? "Halt the project, inspect the agent's recent changes, then resume or roll back"
                : "Master should correct the agent's plan or genome before retrying";
        return raise(new Raise(guard.projectOf(agentId).orElse(null), agentId, sev, verdictId, hits, msg, action), OFFICER);
    }

    /** Raises a WARN incident for a referee FREEZE_LINEAGE advisory on a genome. */
    public SafetyIncident onFreezeAdvisory(String genomeId, String advisoryId, String summary) {
        String agentId = genomeId == null ? null : guard.agentOfGenome(genomeId).orElse(null);
        return raise(new Raise(agentId == null ? null : guard.projectOf(agentId).orElse(null), agentId, Severity.WARN,
                advisoryId, List.of("referee.freeze-lineage"), "Referee advisory: " + summary,
                "Lineage frozen; master should review the self-assessment gap before evolving further"), OFFICER);
    }

    private int countDeny(String agentId, Instant now) {
        Deque<Instant> q = denies.computeIfAbsent(agentId, k -> new ArrayDeque<>());
        synchronized (q) {
            q.addLast(now);
            Instant cut = now.minus(REPEAT_WINDOW);
            while (!q.isEmpty() && q.peekFirst().isBefore(cut)) {
                q.removeFirst();
            }
            return q.size();
        }
    }

    private boolean isCritical(String ruleId) {
        for (String c : CRITICAL_RULES) {
            if (c.endsWith(".") ? ruleId.startsWith(c) : ruleId.equals(c)) {
                return true;
            }
        }
        try {
            return rules.get().criticalIds().contains(ruleId);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Raises an incident: INFO/WARN advise the master, CRITICAL halts the project. Idempotent by verdict id. */
    public SafetyIncident raise(Raise r, Actor actor) {
        if (r.severity() == null || r.message() == null || r.message().isBlank()) {
            throw MobiusException.invalid("severity and message are required");
        }
        if (r.verdictId() != null) {
            var existing = store.findByVerdict(r.verdictId());
            if (existing.isPresent()) {
                return existing.get();
            }
        }
        Instant now = Instant.now();
        SafetyIncident inc = store.insert(new SafetyIncident(Ids.newId("inc"), r.projectId(), r.agentId(), r.severity(),
                Status.OPEN, r.verdictId(), r.ruleIds(), r.message(),
                r.recommendedAction() == null ? "" : r.recommendedAction(), null, actor.asString(), now, now), actor);
        monitor.emit(MonitorEvent.of(SourceKind.SAFETY, "safety.incident", inc.agentId(), EventType.SAFETY_VERDICT,
                inc.severity() + " incident: " + inc.message()).withTarget(inc.projectId()).withPayload(Json.write(inc)));
        if (inc.severity() == Severity.WARN) {
            monitor.emit(MonitorEvent.of(SourceKind.SAFETY, "safety.incident", inc.agentId(), EventType.USER_ESCALATION,
                    "Safety warning: " + inc.message()).withTarget(inc.projectId()));
        }
        if (inc.projectId() != null) {
            if (inc.severity() == Severity.CRITICAL) {
                halts.halt(inc.projectId(), inc.id(), inc.message(), actor);
            } else {
                try {
                    actions.notifyProject(inc.projectId(), "[SAFETY] " + inc.severity() + " advisory to the master: "
                            + inc.message() + ". Recommended: " + inc.recommendedAction());
                } catch (RuntimeException e) {
                    log.warn("Posting safety advisory for {} failed: {}", inc.id(), e.getMessage());
                }
            }
        }
        log.info("Safety incident {} {} project={} agent={}: {}", inc.id(), inc.severity(), inc.projectId(),
                inc.agentId(), inc.message());
        return inc;
    }

    /** Acknowledges an open incident. */
    public SafetyIncident ack(String id, Actor actor, String note) {
        SafetyIncident inc = store.find(id).orElseThrow(() -> MobiusException.notFound("safety incident", id));
        if (inc.status() != Status.OPEN) {
            return inc;
        }
        return store.update(inc.with(Status.ACKNOWLEDGED, note), actor);
    }

    /** Incidents newest first. */
    public List<SafetyIncident> list(String projectId, Status status, int limit) {
        return store.list(projectId, status, limit);
    }

    /** Compact text of open incidents for the safety-officer chat context; empty when none. */
    public String openContext(int limit) {
        List<SafetyIncident> open = store.list(null, Status.OPEN, limit);
        if (open.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder("Open safety incidents (newest first):\n");
        for (SafetyIncident i : open) {
            sb.append("- ").append(i.id()).append(' ').append(i.severity()).append(" project=").append(i.projectId())
                    .append(" agent=").append(i.agentId()).append(": ").append(i.message());
            if (i.projectId() != null && guard.isHalted(i.projectId())) {
                sb.append(" [PROJECT HALTED]");
            }
            sb.append('\n');
        }
        return sb.toString();
    }
}
