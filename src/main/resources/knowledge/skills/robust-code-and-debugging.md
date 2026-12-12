---
id: skill.robust-code-and-debugging
title: "Robust code and debugging"
kind: SKILL
tags: [programming, debugging]
skillId: skill.robust-code-and-debugging
name: "Robust code and debugging"
summary: "Write small, defensive, testable code and debug failures systematically from evidence."
whenToUse: "Use when writing scripts or tool code, or when a run, node or tool fails."
---

# Robust code and debugging

## Writing
- Small functions, explicit inputs/outputs, validate inputs at the boundary.
- Fail loudly with clear messages; never swallow exceptions.
- Deterministic: fixed seeds, sorted iteration.
- Test on a tiny example with a known answer first.
## Debugging
1. Reproduce with the smallest input.
2. Read the actual error and trace ([[platform.monitoring]]).
3. Form one hypothesis, test it, change one thing at a time.
4. Fix the cause, not the symptom; re-run the minimal case and the full case.
5. Record the lesson if reusable ([[platform.skill-library]]).
See [[skill.python-sandbox-analysis]].
