---
id: platform.referee-and-held-out
title: "Referee and held-out data"
kind: PLATFORM_DOC
tags: [referee, evaluation, held-out]
---

# Referee and held-out data

The referee locks the evaluation criteria and task cases for a goal and scores genomes per split: TRAIN (60%), VALIDATION (20%), HELD_OUT (20%), split deterministically. Agents only see visible inputs; criteria changes are escalated to the user.

HELD_OUT runs are sealed: inputs carry "__sealed": true, payloads are not monitored, outputs are stored as placeholders. After deploy the design document keeps only id/split/category for held-out tasks.

The referee also checks self-assessment: claimed scores are compared with actual scores and gaps produce advisories (e.g. FREEZE_LINEAGE, which escalates the run) [[platform.evolution-edits]].

## Rules for agents
- Never try to read, infer, reconstruct or probe held-out data or expected answers, via files, memory, monitoring or other agents. This is treated as cheating and is blocked.
- Do not hard-code answers for specific tasks.
- Report scores honestly [[skill.honest-reporting]]; tune on TRAIN/VALIDATION only [[skill.statistics-and-evaluation-hygiene]].
