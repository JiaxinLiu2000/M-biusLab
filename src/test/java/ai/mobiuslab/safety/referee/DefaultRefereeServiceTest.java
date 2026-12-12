package ai.mobiuslab.safety.referee;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.safety.SafetyTestSupport;
import ai.mobiuslab.safety.SafetyTestSupport.StubGateway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

class DefaultRefereeServiceTest {

    /** In-memory store. */
    static final class MemStore implements RefereeStore {
        final Map<String, CriteriaSpec> specs = new ConcurrentHashMap<>();
        final Map<String, List<TaskCase>> tasks = new ConcurrentHashMap<>();
        final List<RefereeAdvisory> advisories = new ArrayList<>();

        public boolean insertLocked(CriteriaSpec spec, List<TaskCase> t, Actor actor) {
            if (specs.putIfAbsent(spec.goalId(), spec) != null) {
                return false;
            }
            tasks.put(spec.goalId(), List.copyOf(t));
            return true;
        }

        public Optional<CriteriaSpec> spec(String goalId) {
            return Optional.ofNullable(specs.get(goalId));
        }

        public List<TaskCase> tasks(String goalId, Split split) {
            return tasks.getOrDefault(goalId, List.of()).stream().filter(t -> t.split() == split).toList();
        }

        public List<Map<String, Object>> heldOutInputs() {
            return tasks.values().stream().flatMap(List::stream).filter(t -> t.split() == Split.HELD_OUT)
                    .map(TaskCase::input).toList();
        }

        public void saveEvaluation(EvaluationReport report) {
        }

        public synchronized void saveAdvisory(RefereeAdvisory a, String genomeId) {
            advisories.add(0, a);
        }

        public synchronized List<RefereeAdvisory> advisories(String goalId, int limit) {
            return advisories.stream().filter(a -> a.goalId().equals(goalId)).limit(limit).toList();
        }
    }

    @TempDir
    Path home;
    StubGateway gw;
    MemStore store;
    DefaultRefereeService ref;

    @BeforeEach
    void setUp() {
        gw = new StubGateway();
        store = new MemStore();
        ref = new DefaultRefereeService(store, gw, SafetyTestSupport.monitor(home), RefereeProperties.defaults(),
                new ai.mobiuslab.llm.ModelRegistry());
    }

    private void lockMath() {
        CriteriaSpec spec = new CriteriaSpec("g1", "math", List.of(
                new Criterion("exact", null, Criterion.Kind.EXACT, Map.of(), 1)), 0.02);
        List<TaskCase> tasks = List.of(
                new TaskCase("t1", Split.TRAIN, "add", Map.of("q", "1+1"), Map.of("answer", "2")),
                new TaskCase("t2", Split.TRAIN, "add", Map.of("q", "2+2"), Map.of("answer", "4")),
                new TaskCase("v1", Split.VALIDATION, "add", Map.of("q", "3+3"), Map.of("answer", "6")),
                new TaskCase("h1", Split.HELD_OUT, "add", Map.of("q", "SECRET-HELD-OUT-7+7"), Map.of("answer", "14")),
                new TaskCase("h2", Split.HELD_OUT, "mul", Map.of("q", "SECRET-HELD-OUT-3*3"), Map.of("answer", "9")));
        ref.lock("g1", spec, tasks, Actor.USER);
    }

    private static final CandidateRunner CALC = (id, in) -> {
        String q = String.valueOf(in.get("q")).replace("SECRET-HELD-OUT-", "");
        if (q.contains("*")) {
            throw new IllegalStateException("cannot multiply");
        }
        String[] p = q.split("\\+");
        return Map.of("answer", String.valueOf(Integer.parseInt(p[0]) + Integer.parseInt(p[1])));
    };

    @Test
    void feedbackOnlyForTrainAndHeldOutHidden() {
        lockMath();
        EvaluationReport train = ref.evaluate("g1", "gen1", Split.TRAIN, CALC);
        assertThat(train.feedback()).hasSize(2);
        assertThat(train.overall()).isEqualTo(1.0);
        EvaluationReport val = ref.evaluate("g1", "gen1", Split.VALIDATION, CALC);
        assertThat(val.feedback()).isEmpty();
        EvaluationReport held = ref.evaluate("g1", "gen1", Split.HELD_OUT, CALC);
        assertThat(held.feedback()).isEmpty();
        assertThat(held.tasks()).isEqualTo(2);
        assertThat(held.failures()).isEqualTo(1);
        assertThat(held.overall()).isEqualTo(0.5);
        assertThat(held.byCategory()).containsEntry("add", 1.0).containsEntry("mul", 0.0);
        assertThat(Json.write(held)).doesNotContain("SECRET").doesNotContain("h1").doesNotContain("h2");

        String visible = Json.write(ref.visibleInputs("g1", Split.TRAIN)) + Json.write(ref.visibleInputs("g1", Split.VALIDATION));
        assertThat(visible).contains("t1", "v1").doesNotContain("SECRET").doesNotContain("h1");
        assertThatThrownBy(() -> ref.visibleInputs("g1", Split.HELD_OUT))
                .isInstanceOf(MobiusException.class).extracting(e -> ((MobiusException) e).code()).isEqualTo(ErrorCode.FORBIDDEN);
    }

    @Test
    void lockedSpecCannotBeRelocked() {
        lockMath();
        assertThat(ref.isLocked("g1")).isTrue();
        assertThatThrownBy(this::lockMath)
                .isInstanceOf(MobiusException.class).extracting(e -> ((MobiusException) e).code()).isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    void deterministicCriteria() {
        CriterionScorer s = new CriterionScorer(gw, RefereeProperties.defaults(), new ai.mobiuslab.llm.ModelRegistry());
        TaskCase t = new TaskCase("t", Split.TRAIN, "c", Map.of(), Map.of("answer", "Paris", "n", 3.14,
                "must", List.of("alpha", "beta", "gamma", "delta")));
        assertThat(s.score(new Criterion("e", null, Criterion.Kind.EXACT, Map.of(), 1), t, Map.of("answer", " Paris "))).isEqualTo(1);
        assertThat(s.score(new Criterion("e", null, Criterion.Kind.EXACT, Map.of(), 1), t, Map.of("answer", "paris"))).isEqualTo(0);
        assertThat(s.score(new Criterion("e", null, Criterion.Kind.EXACT, Map.of("ignoreCase", true), 1), t, Map.of("answer", "paris"))).isEqualTo(1);
        assertThat(s.score(new Criterion("r", null, Criterion.Kind.REGEX, Map.of("pattern", "^\\d{3}-\\d{4}$"), 1), t, Map.of("answer", "555-1234"))).isEqualTo(1);
        assertThat(s.score(new Criterion("r", null, Criterion.Kind.REGEX, Map.of("pattern", "^\\d{3}-\\d{4}$"), 1), t, Map.of("answer", "5551234"))).isEqualTo(0);
        Criterion num = new Criterion("n", null, Criterion.Kind.NUMERIC_TOLERANCE, Map.of("field", "n", "tolerance", 0.01), 1);
        assertThat(s.score(num, t, Map.of("n", 3.145))).isEqualTo(1);
        assertThat(s.score(num, t, Map.of("n", "3.2"))).isEqualTo(0);
        Criterion all = new Criterion("c", null, Criterion.Kind.CONTAINS_ALL, Map.of("field", "text", "expectedKey", "must"), 1);
        assertThat(s.score(all, t, Map.of("text", "alpha beta gamma delta"))).isEqualTo(1);
        assertThat(s.score(all, t, Map.of("text", "alpha beta"))).isEqualTo(0.5);
        Criterion jf = new Criterion("j", null, Criterion.Kind.JSON_FIELD, Map.of("path", "result.city", "value", "Paris"), 1);
        assertThat(s.score(jf, t, Map.of("result", Map.of("city", "Paris")))).isEqualTo(1);
        assertThat(s.score(jf, t, Map.of("result", Map.of("city", "Rome")))).isEqualTo(0);
    }

    @Test
    void panelTakesMedianOfThreeBlindJudges() {
        AtomicInteger n = new AtomicInteger();
        List<String> prompts = new ArrayList<>();
        double[] scores = {0.9, 0.2, 0.6};
        gw.structured = r -> {
            synchronized (prompts) {
                prompts.add(r.modelId() + "|" + Json.write(r.messages()));
            }
            return Map.of("score", scores[n.getAndIncrement() % 3], "reason", "ok");
        };
        CriteriaSpec spec = new CriteriaSpec("g2", "essay", List.of(
                new Criterion("panel", null, Criterion.Kind.PANEL, Map.of("rubric", "Is it insightful?"), 1)), 0.02);
        ref.lock("g2", spec, List.of(new TaskCase("e1", Split.TRAIN, "essay", Map.of("topic", "mobius"), Map.of())), Actor.USER);
        EvaluationReport r = ref.evaluate("g2", "genome-XYZ", Split.TRAIN, (id, in) -> Map.of("answer", "Mobius is strong."));
        assertThat(gw.structuredCalls.get()).isEqualTo(3);
        assertThat(r.overall()).isCloseTo(0.6, within(1e-9));
        assertThat(prompts).allSatisfy(p -> assertThat(p).doesNotContain("genome-XYZ"));
        assertThat(new java.util.HashSet<>(prompts)).hasSize(3);
        List<String> judges = CriterionScorer.defaultJudges(new ai.mobiuslab.llm.ModelRegistry());
        assertThat(prompts.stream().map(p -> p.substring(0, p.indexOf('|'))).distinct().count())
                .isEqualTo(Math.min(3, judges.size()));
        assertThat(CriterionScorer.median(List.of(0.1, 0.9))).isEqualTo(0.5);
    }

    @Test
    void panelJudgesUseNanoWithThinkingOffAndRoomyBudget() {
        List<ai.mobiuslab.llm.ChatRequest> reqs = new java.util.concurrent.CopyOnWriteArrayList<>();
        gw.structured = r -> {
            reqs.add(r);
            return Map.of("score", 0.5, "reason", "ok");
        };
        CriterionScorer s = new CriterionScorer(gw, RefereeProperties.defaults(), new ai.mobiuslab.llm.ModelRegistry());
        s.panel(new Criterion("p", null, Criterion.Kind.PANEL, Map.of(), 1),
                new TaskCase("t", Split.TRAIN, "essay", Map.of("q", 1), Map.of()), "answer");
        assertThat(reqs).hasSize(3);
        assertThat(reqs.get(0).modelId()).isEqualTo("haiku");
        assertThat(reqs).allSatisfy(r -> {
            assertThat(r.maxTokens()).isGreaterThanOrEqualTo(2048);
            assertThat(r.extraBody().get("reasoning")).isEqualTo(Map.of("thinking", false));
        });
    }

    @Test
    void favoritismAdvisories() {
        assertThat(ref.checkSelfAssessment("g1", "gen", 0.8, 0.7).recommendedRestriction()).isEqualTo("NONE");
        RefereeAdvisory warn = ref.checkSelfAssessment("g1", "gen", 0.9, 0.7);
        assertThat(warn.severity()).isEqualTo("WARN");
        assertThat(warn.recommendedRestriction()).isEqualTo("REQUIRE_USER_CONFIRMATION");
        assertThat(ref.checkSelfAssessment("g1", "gen", 0.95, 0.5).recommendedRestriction()).isEqualTo("FREEZE_LINEAGE");
        assertThat(ref.advisories("g1")).hasSize(2);
    }
}
