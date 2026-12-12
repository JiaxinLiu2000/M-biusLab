---
id: skill.experiment-design
title: "Experiment design: controlled experiments with baselines"
kind: SKILL
tags: [experiments, evaluation]
skillId: skill.experiment-design
name: "Experiment design: controlled experiments with baselines"
summary: "Design a controlled experiment with baselines, controls and ablations so a result can be attributed to the change being tested."
whenToUse: "Use before running any comparison, tuning or evolution step whose result you will report."
---

# Experiment design: controlled experiments with baselines

## Steps
1. Hypothesis: one change, one expected effect, one metric.
2. Splits: fit on train, select on validation, report on test once. Never touch held-out data ([[platform.referee-and-held-out]]).
3. Baselines: trivial (majority class / constant / random), simple (rule or nearest-centroid), current best.
4. Controls: keep everything except the tested factor fixed (same data, seed, prompt, model, budget).
5. Ablations: remove one component at a time to see what actually contributes.
6. Repeat runs or bootstrap to estimate noise before claiming gains.
7. Pre-register the decision rule (e.g. keep if gain > noise threshold and no category regresses).
## Checklist
- Leakage between splits? - Same preprocessing for all arms? - Cost recorded? - Per-category results?
See [[skill.statistics-and-evaluation-hygiene]], [[skill.hypothesis-and-self-critique]].
