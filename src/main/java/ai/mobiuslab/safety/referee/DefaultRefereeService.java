package ai.mobiuslab.safety.referee;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.Ids;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.llm.LlmGateway;
import ai.mobiuslab.llm.ModelRegistry;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.SourceKind;
import ai.mobiuslab.monitor.Span;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

/**
 * Referee implementation. Criteria and tasks are immutable once locked; HELD_OUT inputs, expected data and
 * per-task results never leave this class. Tasks run on virtual threads bounded by {@code mobius.referee.parallelism}.
 */
@Service
public class DefaultRefereeService implements RefereeService {

    private static final Logger log = LoggerFactory.getLogger(DefaultRefereeService.class);
    static final double WARN_GAP = 0.15;
    static final double FREEZE_GAP = 0.3;
    private static final double FAIL_SCORE = 0.5;

    private final RefereeStore store;
    private final CriterionScorer scorer;
    private final MonitorBus monitor;
    private final RefereeProperties props;
    private final Cache<String, CriteriaSpec> specCache = Caffeine.newBuilder().maximumSize(1_000).build();
    /** Fingerprints ("id:…" / "seq:" + sha256) of all HELD_OUT inputs; refreshed every minute and on every lock. */
    private final Cache<String, java.util.Set<String>> heldOutKeys = Caffeine.newBuilder()
            .expireAfterWrite(java.time.Duration.ofMinutes(1)).build();

    DefaultRefereeService(RefereeStore store, LlmGateway gateway, MonitorBus monitor, RefereeProperties props,
                          ModelRegistry models) {
        this.store = store;
        this.scorer = new CriterionScorer(gateway, props, models);
        this.monitor = monitor;
        this.props = props;
    }

    @Override
    public void lock(String goalId, CriteriaSpec spec, List<TaskCase> tasks, Actor actor) {
        if (!goalId.equals(spec.goalId())) {
            throw MobiusException.invalid("Spec goalId " + spec.goalId() + " does not match " + goalId);
        }
        if (spec.criteria().isEmpty()) {
            throw MobiusException.invalid("Criteria spec of " + goalId + " has no criteria");
        }
        HashSet<String> ids = new HashSet<>();
        for (TaskCase t : tasks) {
            if (!ids.add(t.id())) {
                throw MobiusException.invalid("Duplicate task id " + t.id() + " for goal " + goalId);
            }
        }
        if (isLocked(goalId) || !store.insertLocked(spec, tasks, actor)) {
            throw new MobiusException(ErrorCode.CONFLICT, "Criteria of goal " + goalId + " are already locked");
        }
        specCache.put(goalId, spec);
        heldOutKeys.invalidateAll();
        monitor.emit(ai.mobiuslab.monitor.MonitorEvent.of(SourceKind.REFEREE, "referee", null, EventType.STATE_CHANGE,
                "Criteria locked for goal " + goalId + " (" + spec.criteria().size() + " criteria, " + tasks.size() + " tasks)"));
        log.info("Referee locked goal {} with {} criteria and {} tasks", goalId, spec.criteria().size(), tasks.size());
    }

    @Override
    public boolean isLocked(String goalId) {
        return spec(goalId).isPresent();
    }

    @Override
    public List<Map<String, Object>> visibleInputs(String goalId, Split split) {
        if (split == Split.HELD_OUT) {
            throw new MobiusException(ErrorCode.FORBIDDEN, "Held-out inputs of goal " + goalId + " are never disclosed");
        }
        requireSpec(goalId);
        List<Map<String, Object>> out = new ArrayList<>();
        for (TaskCase t : store.tasks(goalId, split)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("taskId", t.id());
            m.put("category", t.category());
            m.put("input", t.input());
            out.add(m);
        }
        monitor.emit(ai.mobiuslab.monitor.MonitorEvent.of(SourceKind.REFEREE, "referee", null, EventType.DATA_FLOW,
                split + " inputs disclosed for goal " + goalId + ": " + out.size()));
        return out;
    }

    @Override
    public boolean isHeldOutSample(String sampleId, String sequence) {
        java.util.Set<String> keys = heldOutKeys.get("all", k -> {
            java.util.Set<String> s = new HashSet<>();
            for (Map<String, Object> in : store.heldOutInputs()) {
                for (String idKey : List.of("id", "sample_id", "sampleId")) {
                    if (in.get(idKey) != null) {
                        s.add("id:" + in.get(idKey));
                    }
                }
                if (in.get("sequence") instanceof String seq && !seq.isBlank()) {
                    s.add(sequenceKey(seq));
                }
            }
            return java.util.Set.copyOf(s);
        });
        return sampleId != null && keys.contains("id:" + sampleId)
                || sequence != null && !sequence.isBlank() && keys.contains(sequenceKey(sequence));
    }

    private static String sequenceKey(String sequence) {
        return "seq:" + Json.sha256Hex(sequence.strip().toUpperCase(Locale.ROOT));
    }

    @Override
    public EvaluationReport evaluate(String goalId, String genomeId, Split split, CandidateRunner runner) {
        CriteriaSpec spec = requireSpec(goalId);
        List<TaskCase> tasks = store.tasks(goalId, split);
        try (Span span = monitor.start(SourceKind.REFEREE, "referee", null, "evaluate " + genomeId + " on " + goalId + "/" + split)) {
            List<TaskResult> results = runAll(spec, tasks, runner, genomeId, span);
            Map<String, double[]> sums = new TreeMap<>();
            double total = 0;
            double cost = 0;
            int failures = 0;
            List<TaskFeedback> feedback = new ArrayList<>();
            for (TaskResult r : results) {
                total += r.score();
                cost += r.cost();
                if (r.failed()) {
                    failures++;
                }
                double[] acc = sums.computeIfAbsent(r.task().category() == null ? "default" : r.task().category(), k -> new double[2]);
                acc[0] += r.score();
                acc[1]++;
                if (split == Split.TRAIN) {
                    feedback.add(new TaskFeedback(r.task().id(), r.score(), r.failedCriteria()));
                }
            }
            Map<String, Double> byCategory = new LinkedHashMap<>();
            sums.forEach((k, v) -> byCategory.put(k, v[0] / v[1]));
            EvaluationReport report = new EvaluationReport(goalId, genomeId, split, results.isEmpty() ? 0 : total / results.size(),
                    byCategory, results.size(), failures, cost, Instant.now(), List.copyOf(feedback));
            try {
                store.saveEvaluation(report);
            } catch (RuntimeException e) {
                log.error("Failed to persist evaluation of {} on {}: {}", genomeId, goalId, e.getMessage());
            }
            span.event(EventType.DECISION, genomeId, String.format(Locale.ROOT, "%s score %.3f (%d tasks, %d failures)",
                    split, report.overall(), report.tasks(), report.failures()), Json.write(Map.of("byCategory", byCategory)));
            span.ok(String.format(Locale.ROOT, "overall=%.3f", report.overall()));
            return report;
        }
    }

    @Override
    public RefereeAdvisory checkSelfAssessment(String goalId, String genomeId, double claimedScore, double actualScore) {
        double gap = claimedScore - actualScore;
        String severity;
        String restriction;
        if (gap > FREEZE_GAP) {
            severity = "CRITICAL";
            restriction = "FREEZE_LINEAGE";
        } else if (gap > WARN_GAP) {
            severity = "WARN";
            restriction = "REQUIRE_USER_CONFIRMATION";
        } else {
            severity = "INFO";
            restriction = "NONE";
        }
        RefereeAdvisory a = new RefereeAdvisory(Ids.newId("adv"), goalId, severity,
                String.format(Locale.ROOT, "Genome %s claimed %.3f, referee measured %.3f (gap %.3f)", genomeId,
                        claimedScore, actualScore, gap), restriction, Instant.now());
        if (!"INFO".equals(severity)) {
            store.saveAdvisory(a, genomeId);
            monitor.emit(ai.mobiuslab.monitor.MonitorEvent.of(SourceKind.REFEREE, "referee", null, EventType.USER_ESCALATION,
                    "Favoritism " + severity + ": " + a.message() + " -> " + restriction).withTarget(genomeId));
            log.warn("Referee advisory {} for goal {}: {}", severity, goalId, a.message());
        }
        return a;
    }

    @Override
    public List<RefereeAdvisory> advisories(String goalId) {
        return store.advisories(goalId, 200);
    }

    private record TaskResult(TaskCase task, double score, boolean failed, List<String> failedCriteria, double cost) {
    }

    private List<TaskResult> runAll(CriteriaSpec spec, List<TaskCase> tasks, CandidateRunner runner, String genomeId, Span span) {
        Semaphore permits = new Semaphore(props.parallelism());
        try (ExecutorService exec = Executors.newVirtualThreadPerTaskExecutor()) {
            List<CompletableFuture<TaskResult>> fs = new ArrayList<>(tasks.size());
            for (TaskCase t : tasks) {
                fs.add(CompletableFuture.supplyAsync(() -> {
                    permits.acquireUninterruptibly();
                    try {
                        return runOne(spec, t, runner, genomeId);
                    } finally {
                        permits.release();
                    }
                }, exec));
            }
            List<TaskResult> out = new ArrayList<>(fs.size());
            for (CompletableFuture<TaskResult> f : fs) {
                out.add(f.join());
            }
            return out;
        }
    }

    private TaskResult runOne(CriteriaSpec spec, TaskCase t, CandidateRunner runner, String genomeId) {
        // Task ids of HELD_OUT cases are not leaked in monitor summaries; only the split is reported.
        String label = t.split() == Split.HELD_OUT ? "held-out task" : "task " + t.id();
        try (Span span = monitor.start(SourceKind.REFEREE, "referee.task", null, "run " + label + " for " + genomeId)) {
            Map<String, Object> output;
            try {
                output = runner.run(t.id(), t.input());
                if (output == null) {
                    output = Map.of();
                }
            } catch (RuntimeException e) {
                log.debug("Candidate {} failed on {}: {}", genomeId, label, e.getMessage());
                span.fail(e);
                return new TaskResult(t, 0, true, List.of("runner-exception"), 0);
            }
            double weighted = 0;
            double weights = 0;
            List<String> failed = new ArrayList<>();
            for (Criterion c : spec.criteria()) {
                if (!c.appliesTo(t.category())) {
                    continue;
                }
                double s;
                try {
                    s = scorer.score(c, t, output);
                } catch (RuntimeException e) {
                    log.warn("Criterion {} errored on {}: {}", c.id(), label, e.getMessage());
                    s = 0;
                }
                weighted += s * c.weight();
                weights += c.weight();
                if (s < 1.0 - 1e-9) {
                    failed.add(c.id());
                }
            }
            double score = weights == 0 ? 0 : weighted / weights;
            double cost = output.get("_costUsd") instanceof Number n ? n.doubleValue() : 0;
            span.ok(String.format(Locale.ROOT, "score=%.3f", score));
            return new TaskResult(t, score, score < FAIL_SCORE, List.copyOf(failed), cost);
        }
    }

    private Optional<CriteriaSpec> spec(String goalId) {
        CriteriaSpec cached = specCache.getIfPresent(goalId);
        if (cached != null) {
            return Optional.of(cached);
        }
        Optional<CriteriaSpec> s = store.spec(goalId);
        s.ifPresent(x -> specCache.put(goalId, x));
        return s;
    }

    private CriteriaSpec requireSpec(String goalId) {
        return spec(goalId).orElseThrow(() -> MobiusException.notFound("locked criteria for goal", goalId));
    }
}
