package ai.mobiuslab.master;

import ai.mobiuslab.common.Actor;
import ai.mobiuslab.common.ErrorCode;
import ai.mobiuslab.common.Json;
import ai.mobiuslab.common.MobiusException;
import ai.mobiuslab.knowledge.Skill;
import ai.mobiuslab.knowledge.SkillLibrary;
import ai.mobiuslab.llm.ChatRequest;
import ai.mobiuslab.llm.LlmGateway;
import ai.mobiuslab.llm.UsageReport;
import ai.mobiuslab.monitor.EventType;
import ai.mobiuslab.monitor.MonitorBus;
import ai.mobiuslab.monitor.SourceKind;
import ai.mobiuslab.monitor.Span;
import ai.mobiuslab.prompt.PromptLibrary;
import ai.mobiuslab.tasks.TaskBoard;
import ai.mobiuslab.tasks.TaskDraft;
import ai.mobiuslab.tasks.TaskItem;
import ai.mobiuslab.tasks.UserConversationToken;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Preparation pipeline run after a design draft exists: self-rebuttal, alternatives, TRAIN-only pilot trials,
 * predictions and a recommendation message; results are stored on the design version (idempotent per version).
 */
@Component
public class PrepPipeline {

    /** Stage titles in board order. */
    static final List<String> STAGES = List.of("Self-rebuttal (red team + strict review)", "Propose alternative approaches",
            "Pilot trials on TRAIN sample", "Predict expected results", "Recommendation for the user");

    static final String CRITIQUE_SCHEMA = """
            {"type":"object","required":["objections","risks","missingControls","severity"],"properties":{
              "objections":{"type":"array","items":{"type":"string"}},
              "risks":{"type":"array","items":{"type":"string"}},
              "missingControls":{"type":"array","items":{"type":"string"}},
              "severity":{"type":"string","enum":["low","medium","high"]}}}""";

    static final String ALTERNATIVES_SCHEMA = """
            {"type":"object","required":["alternatives"],"properties":{
              "alternatives":{"type":"array","minItems":2,"maxItems":3,"items":{"type":"object",
                "required":["name","idea","teamPlanDelta","strengths","weaknesses","predictedScoreLow","predictedScoreHigh"],
                "properties":{"name":{"type":"string"},"idea":{"type":"string"},"teamPlanDelta":{"type":"string"},
                  "strengths":{"type":"string"},"weaknesses":{"type":"string"},
                  "predictedScoreLow":{"type":"number"},"predictedScoreHigh":{"type":"number"}}}}}}""";

    static final String PREDICTIONS_SCHEMA = """
            {"type":"object","required":["predictions","recommendation"],"properties":{
              "predictions":{"type":"array","items":{"type":"object","required":["approach","expectedScore","confidence","rationale"],
                "properties":{"approach":{"type":"string"},"expectedScore":{"type":"number"},
                  "confidence":{"type":"number"},"rationale":{"type":"string"}}}},
              "recommendation":{"type":"string"}}}""";

    /** Name of the drafted design in pilots and predictions. */
    static final String MAIN = "main design";

    private static final long PILOT_TIMEOUT_SECONDS = 120;

    private final MasterStore store;
    private final LlmGateway llm;
    private final PromptLibrary prompts;
    private final TaskBoard board;
    private final MonitorBus bus;
    private final MasterProperties props;
    private final ObjectProvider<SkillLibrary> skills;
    private final ObjectProvider<UsageReport> usage;
    private final Set<String> running = ConcurrentHashMap.newKeySet();

    /** Creates the pipeline. */
    public PrepPipeline(MasterStore store, LlmGateway llm, PromptLibrary prompts, TaskBoard board, MonitorBus bus,
                        MasterProperties props, ObjectProvider<SkillLibrary> skills, ObjectProvider<UsageReport> usage) {
        this.store = store;
        this.llm = llm;
        this.prompts = prompts;
        this.board = board;
        this.bus = bus;
        this.props = props;
        this.skills = skills;
        this.usage = usage;
    }

    /** LLM output of the alternatives stage. */
    record AlternativesOut(List<DesignDoc.Alternative> alternatives) {
    }

    /** LLM output of the predictions stage. */
    record PredictionsOut(List<DesignDoc.Prediction> predictions, String recommendation) {
    }

    /** Preparation results of the latest design version. */
    public record PrepResult(String designId, int version, DesignDoc.Critique critique,
                             List<DesignDoc.Alternative> alternatives, List<DesignDoc.Pilot> pilots,
                             List<DesignDoc.Prediction> predictions, String recommendation) {
    }

    /** Current preparation results (fields null until the pipeline ran); NOT_FOUND without a design. */
    public PrepResult result(String projectId) {
        DesignVersion v = store.latestDesign(projectId);
        if (v == null) {
            throw MobiusException.notFound("design", projectId);
        }
        return toResult(v);
    }

    /** Runs stages c-g on the latest design version; returns the stored result when this version was already prepared. */
    public PrepResult run(String projectId) {
        Project p = store.project(projectId);
        if (p == null) {
            throw MobiusException.notFound("project", projectId);
        }
        if (p.phase() != ProjectPhase.PREPARING && p.phase() != ProjectPhase.DESIGN_REVIEW) {
            throw new MobiusException(ErrorCode.CONFLICT, "project is " + p.phase() + "; preparation runs only before deploy");
        }
        DesignVersion v = store.latestDesign(projectId);
        if (v == null || v.body() == null) {
            throw new MobiusException(ErrorCode.CONFLICT, "draft a design before running preparation");
        }
        if (v.body().prepared()) {
            return toResult(v);
        }
        if (!running.add(v.id())) {
            throw new MobiusException(ErrorCode.CONFLICT, "preparation already running for design v" + v.version());
        }
        try {
            return execute(p, v);
        } finally {
            running.remove(v.id());
        }
    }

    private PrepResult execute(Project p, DesignVersion v) {
        String masterId = MasterSupport.masterId(p.id());
        Actor actor = Actor.master(masterId);
        DesignDoc design = v.body();
        List<TaskItem> items = restructureBoard(p, v);
        try (Span root = bus.start(SourceKind.MASTER, "prep", masterId, "preparation run design v" + v.version())) {
            String summary = designSummary(design);
            String skillText = skillsFor(masterId, p.goal() == null ? design.goal() : p.goal());

            DesignDoc.Critique critique = stage(items, 0, actor, masterId, "self-rebuttal", () -> critique(masterId, summary, skillText));
            List<DesignDoc.Alternative> alternatives = stage(items, 1, actor, masterId, "alternatives",
                    () -> alternatives(masterId, summary, critique, skillText));
            List<DesignDoc.Pilot> pilots = stage(items, 2, actor, masterId, "pilot trials",
                    () -> pilots(masterId, design, alternatives));
            PredictionsOut predicted = stage(items, 3, actor, masterId, "predictions",
                    () -> predictions(masterId, summary, critique, alternatives, pilots, skillText));
            List<DesignDoc.Prediction> predictions = predicted.predictions() == null ? List.of() : List.copyOf(predicted.predictions());
            String recommendation = predicted.recommendation() == null ? "" : predicted.recommendation();
            String message = stage(items, 4, actor, masterId, "recommendation", () -> {
                DesignDoc body = design.withPrep(critique, alternatives, pilots, predictions, recommendation);
                store.replaceDesignBody(v.id(), body, actor, "preparation results");
                Project fresh = store.project(p.id());
                if (fresh != null && fresh.phase() == ProjectPhase.PREPARING) {
                    store.updateProject(fresh.withPhase(ProjectPhase.DESIGN_REVIEW), actor, "preparation finished");
                }
                String text = summaryMessage(v.version(), critique, alternatives, pilots, predictions, recommendation);
                store.addMessage(p.id(), MessageRole.MASTER, text, "prep", false, null);
                return text;
            });
            MasterSupport.emit(bus, "prep", masterId, EventType.DECISION, v.id(), "preparation finished for design v" + v.version(),
                    Map.of("recommendation", MasterSupport.cap(recommendation, 300), "messageChars", message.length()));
            root.ok("prepared design v" + v.version());
        }
        return toResult(store.design(p.id(), v.version()));
    }

    private List<TaskItem> restructureBoard(Project p, DesignVersion v) {
        if (p.boardId() == null) {
            return List.of();
        }
        UserConversationToken token = board.openConversation(p.boardId(), "prep-" + v.id());
        try {
            List<TaskDraft> drafts = STAGES.stream().map(s -> new TaskDraft(s, "design v" + v.version(), null)).toList();
            List<TaskItem> items = board.restructure(token, drafts);
            board.archiveCompleted(token);
            return items;
        } finally {
            board.closeConversation(token);
        }
    }

    private <T> T stage(List<TaskItem> items, int index, Actor actor, String masterId, String name, Supplier<T> work) {
        TaskItem item = index < items.size() ? items.get(index) : null;
        if (item != null) {
            board.start(item.id(), actor);
        }
        try (Span span = bus.start(SourceKind.MASTER, "prep", masterId, "prep " + name)) {
            try {
                T out = work.get();
                span.ok(name + " done");
                if (item != null) {
                    board.complete(item.id(), actor, name + " done");
                }
                return out;
            } catch (RuntimeException e) {
                span.fail(e);
                if (item != null) {
                    board.fail(item.id(), actor, MasterSupport.cap(e.getMessage(), 300));
                }
                throw e;
            }
        }
    }

    private DesignDoc.Critique critique(String masterId, String summary, String skillText) {
        List<DesignDoc.Critique> parts = new ArrayList<>();
        parts.add(critiqueAs(masterId, "red team: attack the design, find leakage, confounders and ways it can fail",
                props.committeeModel(), summary, skillText));
        parts.add(critiqueAs(masterId, "strict reviewer: demand controls, baselines, reproducibility and clear success criteria",
                props.diverseModel(), summary, skillText));
        Set<String> objections = new LinkedHashSet<>();
        Set<String> risks = new LinkedHashSet<>();
        Set<String> controls = new LinkedHashSet<>();
        String severity = "low";
        for (DesignDoc.Critique c : parts) {
            objections.addAll(c.objections());
            risks.addAll(c.risks());
            controls.addAll(c.missingControls());
            if (rank(c.severity()) > rank(severity)) {
                severity = c.severity().toLowerCase(Locale.ROOT);
            }
        }
        return new DesignDoc.Critique(List.copyOf(objections), List.copyOf(risks), List.copyOf(controls), severity);
    }

    private DesignDoc.Critique critiqueAs(String masterId, String persona, String model, String summary, String skillText) {
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("persona", persona);
        vars.put("skills", skillText);
        vars.put("design", summary);
        MasterSupport.Rendered r = MasterSupport.render(prompts, "master.prep.critique", vars);
        DesignDoc.Critique c = llm.chatStructured(ChatRequest.of("master.prep", masterId, r.messages())
                .withModel(model).withPrompt(r.key(), r.version()), CRITIQUE_SCHEMA, DesignDoc.Critique.class);
        if (c == null) {
            throw MobiusException.invalid("critique was empty");
        }
        return c;
    }

    private static int rank(String severity) {
        if (severity == null) {
            return 0;
        }
        return switch (severity.toLowerCase(Locale.ROOT)) {
            case "high" -> 2;
            case "medium" -> 1;
            default -> 0;
        };
    }

    private List<DesignDoc.Alternative> alternatives(String masterId, String summary, DesignDoc.Critique critique,
                                                     String skillText) {
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("skills", skillText);
        vars.put("design", summary);
        vars.put("critique", Json.write(critique));
        MasterSupport.Rendered r = MasterSupport.render(prompts, "master.prep.alternatives", vars);
        AlternativesOut out = llm.chatStructured(ChatRequest.of("master.prep", masterId, r.messages())
                .withModel(props.plannerModel()).withPrompt(r.key(), r.version())
                .withThinking(true).withMaxTokens(ChatRequest.REASONING_MAX_TOKENS), ALTERNATIVES_SCHEMA, AlternativesOut.class);
        List<DesignDoc.Alternative> list = out == null || out.alternatives() == null ? List.of()
                : out.alternatives().stream().filter(Objects::nonNull).filter(a -> a.name() != null && !a.name().isBlank())
                .limit(3).toList();
        if (list.size() < 2) {
            throw MobiusException.invalid("planner proposed " + list.size() + " alternatives; at least 2 are required");
        }
        return list;
    }

    /** Runs pilot calls for the main design and each alternative on a deterministic TRAIN-only sample within the call budget. */
    List<DesignDoc.Pilot> pilots(String masterId, DesignDoc design, List<DesignDoc.Alternative> alternatives) {
        List<DesignDoc.Task> sample = design.tasks().stream()
                .filter(t -> "TRAIN".equalsIgnoreCase(t.split()) && t.expected() != null && !t.expected().isEmpty())
                .sorted(Comparator.comparing(DesignDoc.Task::id, Comparator.nullsLast(Comparator.naturalOrder())))
                .limit(props.pilotSampleSize()).toList();
        Map<String, Object> schemaMap = MasterDeployer.outputSchema(design);
        List<String[]> approaches = new ArrayList<>();
        approaches.add(new String[]{MAIN, Objects.toString(design.approach(), "")});
        for (DesignDoc.Alternative a : alternatives) {
            approaches.add(new String[]{a.name(), Objects.toString(a.idea(), "") + "\nTeam change: " + Objects.toString(a.teamPlanDelta(), "")});
        }
        if (sample.isEmpty() || schemaMap == null) {
            return approaches.stream().map(a -> new DesignDoc.Pilot(a[0], 0, 0, 0, 0, "no TRAIN tasks with expected fields")).toList();
        }
        String schema = Json.write(schemaMap);
        String contract = MasterDeployer.outputContract(design);
        int budget = props.pilotMaxCalls();
        List<DesignDoc.Pilot> out = new ArrayList<>();
        Semaphore permits = new Semaphore(2);
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            int remaining = budget;
            for (int i = 0; i < approaches.size(); i++) {
                String[] a = approaches.get(i);
                int fair = budget / approaches.size() + (i < budget % approaches.size() ? 1 : 0);
                int quota = Math.min(Math.min(sample.size(), fair), remaining);
                remaining -= quota;
                List<DesignDoc.Task> mine = sample.subList(0, quota);
                if (mine.isEmpty()) {
                    out.add(new DesignDoc.Pilot(a[0], 0, 0, 0, 0, "skipped: pilot call budget exhausted"));
                    continue;
                }
                double costBefore = cost();
                List<Future<Boolean>> futures = new ArrayList<>();
                for (DesignDoc.Task t : mine) {
                    futures.add(pool.submit(() -> {
                        permits.acquire();
                        try {
                            return pilotCall(masterId, a[0], a[1], contract, schema, t);
                        } finally {
                            permits.release();
                        }
                    }));
                }
                int correct = 0;
                int failed = 0;
                for (Future<Boolean> f : futures) {
                    try {
                        if (Boolean.TRUE.equals(f.get(PILOT_TIMEOUT_SECONDS, TimeUnit.SECONDS))) {
                            correct++;
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        failed++;
                    } catch (ExecutionException | TimeoutException e) {
                        f.cancel(true);
                        failed++;
                    }
                }
                double cost = Math.max(0, cost() - costBefore);
                String notes = (failed == 0 ? "" : failed + " call(s) failed; ")
                        + "sample of " + mine.size() + " TRAIN task(s), field-equality scoring";
                out.add(new DesignDoc.Pilot(a[0], mine.size(), correct, (double) correct / mine.size(), cost, notes));
            }
        }
        return out;
    }

    private boolean pilotCall(String masterId, String name, String instructions, String contract, String schema,
                              DesignDoc.Task task) {
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("approach", name);
        vars.put("instructions", instructions);
        vars.put("contract", contract);
        vars.put("input", Json.write(task.input() == null ? Map.of() : task.input()));
        MasterSupport.Rendered r = MasterSupport.render(prompts, "master.prep.pilot", vars);
        @SuppressWarnings("unchecked")
        Map<String, Object> answer = llm.chatStructured(ChatRequest.of("master.pilot", masterId, r.messages())
                .withModel(props.subAgentModel()).withPrompt(r.key(), r.version()), schema, Map.class);
        return matches(task.expected(), answer);
    }

    /** Pilot-only scorer: every expected field equals the answer field (numbers compared numerically, strings case-insensitively). */
    static boolean matches(Map<String, Object> expected, Map<String, Object> answer) {
        if (expected == null || expected.isEmpty() || answer == null) {
            return false;
        }
        for (Map.Entry<String, Object> e : expected.entrySet()) {
            Object got = answer.get(e.getKey());
            Object want = e.getValue();
            if (want instanceof Number wn && got instanceof Number gn) {
                if (Double.compare(wn.doubleValue(), gn.doubleValue()) != 0) {
                    return false;
                }
            } else if (got == null || !String.valueOf(want).trim().equalsIgnoreCase(String.valueOf(got).trim())) {
                return false;
            }
        }
        return true;
    }

    private double cost() {
        UsageReport u = usage.getIfAvailable();
        UsageReport.Snapshot s = u == null ? null : u.snapshot();
        return s == null ? 0 : s.costUsd();
    }

    private PredictionsOut predictions(String masterId, String summary, DesignDoc.Critique critique,
                                       List<DesignDoc.Alternative> alternatives, List<DesignDoc.Pilot> pilots, String skillText) {
        Map<String, Object> vars = new LinkedHashMap<>();
        vars.put("skills", skillText);
        vars.put("design", summary);
        vars.put("critique", Json.write(critique));
        vars.put("alternatives", Json.write(alternatives));
        vars.put("pilots", Json.write(pilots));
        MasterSupport.Rendered r = MasterSupport.render(prompts, "master.prep.predictions", vars);
        PredictionsOut out = llm.chatStructured(ChatRequest.of("master.prep", masterId, r.messages())
                .withModel(props.plannerModel()).withPrompt(r.key(), r.version())
                .withThinking(true).withMaxTokens(ChatRequest.REASONING_MAX_TOKENS), PREDICTIONS_SCHEMA, PredictionsOut.class);
        if (out == null) {
            throw MobiusException.invalid("predictions were empty");
        }
        return out;
    }

    private String skillsFor(String masterId, String query) {
        SkillLibrary lib = skills.getIfAvailable();
        if (lib == null) {
            return "(skill library unavailable)";
        }
        try {
            List<Skill> found = lib.find(masterId, "research preparation: design critique, alternatives, pilots, predictions. "
                    + Objects.toString(query, ""), 3);
            if (found.isEmpty()) {
                return "(no matching skills)";
            }
            return found.stream().map(s -> "- " + s.name() + " [note " + s.noteId() + ", " + s.skillId() + "]: " + s.summary())
                    .collect(Collectors.joining("\n"));
        } catch (RuntimeException e) {
            return "(skill lookup failed: " + MasterSupport.cap(e.getMessage(), 200) + ")";
        }
    }

    /** Design summary for planner prompts: no task inputs/expectations, only split counts (never leaks VALIDATION/HELD_OUT). */
    static String designSummary(DesignDoc d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("goal", d.goal());
        m.put("approach", d.approach());
        m.put("expectedResults", d.expectedResults());
        m.put("teamPlan", d.teamPlan());
        m.put("criteria", d.criteria());
        m.put("taskCounts", d.tasks().stream().collect(Collectors.groupingBy(
                t -> Objects.toString(t.split(), "UNKNOWN"), LinkedHashMap::new, Collectors.counting())));
        m.put("taskCategories", d.tasks().stream().map(DesignDoc.Task::category).filter(Objects::nonNull).distinct().limit(20).toList());
        return Json.write(m);
    }

    static String summaryMessage(int version, DesignDoc.Critique c, List<DesignDoc.Alternative> alts,
                                 List<DesignDoc.Pilot> pilots, List<DesignDoc.Prediction> preds, String recommendation) {
        StringBuilder sb = new StringBuilder("Preparation for design v").append(version).append(" finished.\n\n");
        sb.append("Self-rebuttal (severity ").append(c.severity()).append("):\n");
        c.objections().forEach(o -> sb.append("- Objection: ").append(o).append('\n'));
        c.risks().forEach(o -> sb.append("- Risk: ").append(o).append('\n'));
        c.missingControls().forEach(o -> sb.append("- Missing control: ").append(o).append('\n'));
        sb.append("\nAlternatives:\n");
        for (DesignDoc.Alternative a : alts) {
            sb.append("- ").append(a.name()).append(": ").append(a.idea());
            if (a.predictedScoreLow() != null && a.predictedScoreHigh() != null) {
                sb.append(String.format(Locale.ROOT, " (predicted %.2f-%.2f)", a.predictedScoreLow(), a.predictedScoreHigh()));
            }
            sb.append('\n');
        }
        sb.append("\nPilot trials (TRAIN sample only):\n| approach | sampled | correct | accuracy | cost USD |\n|---|---|---|---|---|\n");
        for (DesignDoc.Pilot pl : pilots) {
            sb.append(String.format(Locale.ROOT, "| %s | %d | %d | %.2f | %.4f |%n", pl.approach(), pl.sampled(), pl.correct(),
                    pl.accuracy(), pl.costUsd()));
        }
        sb.append("\nPredictions:\n");
        for (DesignDoc.Prediction pr : preds) {
            sb.append(String.format(Locale.ROOT, "- %s: expected %s (confidence %s) — %s%n", pr.approach(),
                    pr.expectedScore(), pr.confidence(), Objects.toString(pr.rationale(), "")));
        }
        sb.append("\nRecommendation: ").append(recommendation);
        return sb.toString();
    }

    private static PrepResult toResult(DesignVersion v) {
        DesignDoc b = v.body();
        return new PrepResult(v.id(), v.version(), b == null ? null : b.critique(), b == null ? null : b.alternatives(),
                b == null ? null : b.pilots(), b == null ? null : b.predictions(), b == null ? null : b.recommendation());
    }
}
