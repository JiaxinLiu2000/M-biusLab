package ai.mobiuslab.evolution;

import ai.mobiuslab.safety.referee.EvaluationReport;

import java.util.Map;

/** Gate and budget rules shared by the individual and team evolution engines. */
final class EvolutionGate {

    private EvolutionGate() {
    }

    /** Edit budget of a generation: max(1, round(editBudget * budgetDecay^generation)). */
    static int editBudget(int editBudget, double budgetDecay, int generation) {
        return (int) Math.max(1, Math.round(editBudget * Math.pow(budgetDecay, generation)));
    }

    /** Returns null when the candidate passes, otherwise the rollback reason. */
    static String check(EvolutionProperties props, EvolutionRequest cfg, EvaluationReport parent, EvaluationReport cand) {
        double delta = cand.overall() - parent.overall();
        if (delta <= props.noiseThreshold()) {
            return String.format("gain %.4f not above noise threshold %.4f", delta, props.noiseThreshold());
        }
        for (Map.Entry<String, Double> e : parent.byCategory().entrySet()) {
            double after = cand.byCategory().getOrDefault(e.getKey(), 0.0);
            if (e.getValue() - after > cfg.categoryRegressionTolerance()) {
                return String.format("category %s regressed %.4f -> %.4f (tolerance %.4f)", e.getKey(), e.getValue(),
                        after, cfg.categoryRegressionTolerance());
            }
        }
        if (parent.costUsd() > 0 && cand.costUsd() > parent.costUsd() * cfg.maxCostMultiplier()) {
            return String.format("cost %.4f exceeds %.1fx parent cost %.4f", cand.costUsd(), cfg.maxCostMultiplier(),
                    parent.costUsd());
        }
        return null;
    }

    /** Task board of a run: the configured board or {@code goal:<goalId>}. */
    static String board(EvolutionStatus run) {
        String b = run.config().boardId();
        return b == null || b.isBlank() ? "goal:" + run.goalId() : b;
    }
}
