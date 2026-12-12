---
id: platform.team-topology
title: "Team topology and activation policies"
kind: PLATFORM_DOC
tags: [topology, team, messaging]
---

# Team topology and activation policies

A team topology is a versioned graph of members (agents), groups and edges. save creates a DRAFT version after TOPOLOGY_CHANGE review [[platform.safety-officer]]; activate retires the previous ACTIVE; rollback re-activates the parent.

## Activation policies (per edge into a member)
- EACH: run downstream for every upstream completion.
- ALL: wait until all upstream members completed for the same trace (fires exactly once).
- K_OF_N: fire when k of n upstreams completed.
- BATCH: buffer by size or time window.
Timeouts fire partially, route to a fallback, or emit TASK_FAIL. Edges may be sync (caller blocks until downstream finishes) or async. Transforms on edges: identity, merge, dedupe (others registered by name).

Messaging: agent messages are delivered idempotently by message_id and appear as MESSAGE_SENT / MESSAGE_RECEIVED events [[platform.monitoring]]. Team evolution tunes these settings with team edits [[platform.evolution-edits]]. Agents may also start on triggers [[platform.triggers]].

Pitfall: ALL with an upstream that can fail never fires without a timeout/fallback; prefer K_OF_N or set a timeout.
