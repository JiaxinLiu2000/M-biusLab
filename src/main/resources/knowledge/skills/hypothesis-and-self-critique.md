---
id: skill.hypothesis-and-self-critique
title: "Hypothesis and self-critique (red-team checklist)"
kind: SKILL
tags: [critique, reasoning]
skillId: skill.hypothesis-and-self-critique
name: "Hypothesis and self-critique (red-team checklist)"
summary: "Stress-test your own hypothesis or result with a red-team checklist before acting on it."
whenToUse: "Use before reporting a result, keeping a change, or committing to a plan."
---

# Hypothesis and self-critique (red-team checklist)

Red-team checklist:
1. What else could explain this result (leakage, chance, bug, easier subset)?
2. Would a trivial baseline do as well?
3. Does it hold per category and on fresh data?
4. Did I tune on the data I evaluate on?
5. Is the effect larger than measured noise?
6. What evidence would prove me wrong, and did I look for it?
7. Is anything task-specific or hard-coded?
8. Cost and risk: is the gain worth it?
Write the strongest counter-argument, then decide. See [[skill.statistics-and-evaluation-hygiene]], [[skill.honest-reporting]].
