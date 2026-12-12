---
id: platform.evolution-edits
title: "Evolution loop and edit operations"
kind: PLATFORM_DOC
tags: [evolution, edits, genome]
---

# Evolution loop and edit operations

Each generation: score the active genome on TRAIN and VALIDATION, reflect (lessons → GROUP memory kind LESSON), mutate (propose edits within a decaying budget max(1, round(editBudget * decay^gen))), critic check for task-specific or leaked answers, safety GENOME_CHANGE, evaluate on VALIDATION, gate. KEEP iff gain > noise threshold (0.02), no category regresses beyond tolerance, and cost ≤ maxCostMultiplier × parent. Otherwise ROLLED_BACK. Stops after maxGenerations, 3 stagnation strikes, or a FREEZE_LINEAGE advisory [[platform.referee-and-held-out]].

## Edit ops (individual)
UPDATE_PROMPT, SET_NODE_CONFIG, ADD_NODE, REMOVE_NODE (INPUT/OUTPUT protected; edges bridged), CHANGE_MODEL (allowed-models whitelist), SET_PARAM, SET_MEMORY_BACKEND, REUSE_MODULE (from the module catalog), CREATE_CODE_MODULE.

CREATE_CODE_MODULE shape: {op: CREATE_CODE_MODULE, name, description, source, afterGeneId, operation}. Reviewed as CODE_MODULE_CREATE, written to modules/<name>.py in the agent workspace, registered as lab tool <agentId>.<name>, catalogued as a reusable LAB module, and a LAB node is inserted after afterGeneId. The script is invoked as python <script> <operation> <argsJson>; print one JSON result to stdout. See [[platform.lab-tools-and-python-sandbox]].

## Team edits
SET_ACTIVATION, SET_ASYNC, ADD_EDGE, REMOVE_EDGE, SET_TRANSFORMS, SET_GROUP, SET_MANAGER, SET_MASTER_PARAM — see [[platform.team-topology]].

## Pitfalls
- Edits that hard-code expected answers are rejected by the critic.
- Repeating the same edit set counts as stagnation. Make one hypothesis per edit and state the expected gain honestly; claimed scores are checked against actual scores.
- Reusable lessons should become skills [[platform.skill-library]].
