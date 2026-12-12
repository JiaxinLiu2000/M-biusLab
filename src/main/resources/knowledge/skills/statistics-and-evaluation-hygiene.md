---
id: skill.statistics-and-evaluation-hygiene
title: "Statistics and evaluation hygiene"
kind: SKILL
tags: [statistics, evaluation]
skillId: skill.statistics-and-evaluation-hygiene
name: "Statistics and evaluation hygiene"
summary: "Avoid fooling yourself with noise, overfitting, imbalanced metrics and unsupported significance claims."
whenToUse: "Use whenever you compute, compare or report scores."
---

# Statistics and evaluation hygiene

- Noise: estimate run-to-run variance; a gain smaller than the noise is not a gain.
- Overfitting: many tweaks on the same validation set overfit it; keep a final untouched test.
- Imbalance: report balanced accuracy (mean per-class recall) and per-class/category results, not just accuracy.
- Small n: report counts with the metric (e.g. 7/10); use bootstrap confidence intervals or a sign/permutation test for paired comparisons.
- Multiple comparisons: more variants tried → stricter threshold.
- Compare against baselines from [[skill.experiment-design]].
- Report honestly [[skill.honest-reporting]]; the referee checks claims ([[platform.referee-and-held-out]]).
