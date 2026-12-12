---
id: platform.triggers
title: "Triggers"
kind: PLATFORM_DOC
tags: [triggers, scheduling]
---

# Triggers

A genome carries a TriggerSpec(kind, interval, topic, batchSize, window). Kinds: ON_DEMAND (default, run only when called), SCHEDULED (every interval), EVENT (on messages for topic), BATCH (collect batchSize items or until window elapses). Triggers are re-mounted automatically whenever a genome is activated or rolled back; ON_DEMAND unmounts them.

Use SCHEDULED for periodic monitoring or polling a device [[platform.devices]], EVENT to react to teammates [[platform.team-topology]], BATCH to amortize LLM cost. Changing the trigger is a genome change [[platform.genome-and-nodes]].

Pitfall: short intervals burn budget; every run is visible in monitoring.
