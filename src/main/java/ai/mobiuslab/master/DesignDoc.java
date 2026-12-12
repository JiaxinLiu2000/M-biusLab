package ai.mobiuslab.master;

import java.util.List;
import java.util.Map;

/** Structured project design: goal, approach, team plan, locked criteria, evaluation tasks and optional preparation results. */
public record DesignDoc(String goal, String approach, String expectedResults, List<TeamRole> teamPlan,
                        Criteria criteria, List<Task> tasks, Integer heldOutCount, Critique critique,
                        List<Alternative> alternatives, List<Pilot> pilots, List<Prediction> predictions,
                        String recommendation) {

    /** JSON Schema used for structured LLM drafting. */
    public static final String SCHEMA = """
            {"type":"object","required":["goal","approach","expectedResults","teamPlan","criteria","tasks"],
             "properties":{
              "goal":{"type":"string"},"approach":{"type":"string"},"expectedResults":{"type":"string"},
              "teamPlan":{"type":"array","items":{"type":"object","required":["role","description","trigger"],
                "properties":{"role":{"type":"string"},"description":{"type":"string"},
                  "trigger":{"type":"string","enum":["ON_DEMAND","SCHEDULED","EVENT","BATCH"]},
                  "memoryAccess":{"type":"object","additionalProperties":{"type":"string","enum":["READ","READ_WRITE","NONE"]}},
                  "labs":{"type":"array","items":{"type":"string"}}}}},
              "criteria":{"type":"object","required":["description","noiseThreshold","criteria"],
                "properties":{"description":{"type":"string"},"noiseThreshold":{"type":"number"},
                  "criteria":{"type":"array","items":{"type":"object","required":["id","category","kind","weight"],
                    "properties":{"id":{"type":"string"},"category":{"type":"string"},
                      "kind":{"type":"string","enum":["EXACT","REGEX","NUMERIC_TOLERANCE","JSON_FIELD","CONTAINS_ALL","PANEL"]},
                      "config":{"type":"object"},"weight":{"type":"number"}}}}}},
              "tasks":{"type":"array","items":{"type":"object","required":["id","split","category","input","expected"],
                "properties":{"id":{"type":"string"},"split":{"type":"string","enum":["TRAIN","VALIDATION","HELD_OUT"]},
                  "category":{"type":"string"},"input":{"type":"object"},"expected":{"type":"object"}}}}}}
            """;

    /** Compact constructor normalising null lists. */
    public DesignDoc {
        teamPlan = teamPlan == null ? List.of() : List.copyOf(teamPlan);
        tasks = tasks == null ? List.of() : List.copyOf(tasks);
    }

    /** Design without a held-out redaction count (drafts). */
    public DesignDoc(String goal, String approach, String expectedResults, List<TeamRole> teamPlan,
                     Criteria criteria, List<Task> tasks) {
        this(goal, approach, expectedResults, teamPlan, criteria, tasks, null);
    }

    /** Design with a held-out count and no preparation results. */
    public DesignDoc(String goal, String approach, String expectedResults, List<TeamRole> teamPlan,
                     Criteria criteria, List<Task> tasks, Integer heldOutCount) {
        this(goal, approach, expectedResults, teamPlan, criteria, tasks, heldOutCount, null, null, null, null, null);
    }

    /** Copy with preparation results (critique, alternatives, pilots, predictions, recommendation). */
    public DesignDoc withPrep(Critique newCritique, List<Alternative> newAlternatives, List<Pilot> newPilots,
                              List<Prediction> newPredictions, String newRecommendation) {
        return new DesignDoc(goal, approach, expectedResults, teamPlan, criteria, tasks, heldOutCount, newCritique,
                newAlternatives, newPilots, newPredictions, newRecommendation);
    }

    /** True when the preparation pipeline (self-rebuttal to predictions) already ran for this body. */
    public boolean prepared() {
        return critique != null && alternatives != null && pilots != null && predictions != null;
    }

    /** Copy with replaced tasks. */
    public DesignDoc withTasks(List<Task> newTasks) {
        return new DesignDoc(goal, approach, expectedResults, teamPlan, criteria, newTasks, heldOutCount, critique,
                alternatives, pilots, predictions, recommendation);
    }

    /** Copy where HELD_OUT tasks keep only id, split and category, plus the number of held-out tasks. */
    public DesignDoc redactHeldOut() {
        int count = 0;
        List<Task> out = new java.util.ArrayList<>();
        for (Task t : tasks) {
            if ("HELD_OUT".equalsIgnoreCase(t.split())) {
                count++;
                out.add(new Task(t.id(), t.split(), t.category(), null, null));
            } else {
                out.add(t);
            }
        }
        return new DesignDoc(goal, approach, expectedResults, teamPlan, criteria, out, count, critique, alternatives,
                pilots, predictions, recommendation);
    }

    /** True when held-out tasks were already redacted. */
    public boolean redacted() {
        return heldOutCount != null;
    }

    /** Self-rebuttal result: merged red-team and strict-persona critique of the draft. */
    public record Critique(List<String> objections, List<String> risks, List<String> missingControls, String severity) {
        /** Compact constructor normalising null lists. */
        public Critique {
            objections = objections == null ? List.of() : List.copyOf(objections);
            risks = risks == null ? List.of() : List.copyOf(risks);
            missingControls = missingControls == null ? List.of() : List.copyOf(missingControls);
        }
    }

    /** A materially different approach proposed by the planner. */
    public record Alternative(String name, String idea, String teamPlanDelta, String strengths, String weaknesses,
                              Double predictedScoreLow, Double predictedScoreHigh) {
    }

    /** Pilot trial result of one approach on a small TRAIN sample. */
    public record Pilot(String approach, int sampled, int correct, double accuracy, double costUsd, String notes) {
    }

    /** Expected result of one approach with the planner's confidence (0..1). */
    public record Prediction(String approach, Double expectedScore, Double confidence, String rationale) {
    }

    /** Planned sub-agent role. */
    public record TeamRole(String role, String description, String trigger, Map<String, String> memoryAccess,
                           List<String> labs) {

        /** Compact constructor normalising the optional lab list. */
        public TeamRole {
            labs = labs == null ? List.of() : List.copyOf(labs);
        }

        /** Role without an explicit lab list: the deployer grants the configured defaults. */
        public TeamRole(String role, String description, String trigger, Map<String, String> memoryAccess) {
            this(role, description, trigger, memoryAccess, null);
        }
    }

    /** Evaluation criteria in CriteriaSpec shape. */
    public record Criteria(String description, double noiseThreshold, List<CriterionDef> criteria) {
        /** Compact constructor normalising null lists. */
        public Criteria {
            criteria = criteria == null ? List.of() : List.copyOf(criteria);
        }
    }

    /** One scoring criterion. */
    public record CriterionDef(String id, String category, String kind, Map<String, Object> config, double weight) {
    }

    /** One evaluation task case. */
    public record Task(String id, String split, String category, Map<String, Object> input,
                       Map<String, Object> expected) {
    }
}
