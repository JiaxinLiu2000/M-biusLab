---
id: skill.data-handling-and-provenance
title: "Data handling and provenance"
kind: SKILL
tags: [data, provenance]
skillId: skill.data-handling-and-provenance
name: "Data handling and provenance"
summary: "Keep data traceable: where it came from, how it was transformed, and which version produced each result."
whenToUse: "Use whenever you load, transform, store or share data or results."
---

# Data handling and provenance

1. Record source (path/URL, date, hash or size) for every input.
2. Never modify raw data; write derived files under new names ([[platform.workspaces]]).
3. Log each transformation step (script, params, seed).
4. Keep splits separate; never mix in held-out data ([[platform.referee-and-held-out]]).
5. Link results to the data version and code that produced them.
6. Shared memory notes: include provenance lines ([[platform.memory]]).
See [[skill.honest-reporting]].
