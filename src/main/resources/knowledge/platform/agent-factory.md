---
id: platform.agent-factory
title: "Agent factory (master only)"
kind: PLATFORM_DOC
tags: [agents, master, factory]
---

# Agent factory (master only)

Only the per-project master agent holds the unforgeable FactoryCapability. Sub-agents cannot create, edit or delete agents; they ask the master (chat/inbox) or improve themselves through evolution [[platform.evolution-edits]].

Operations: create, edit (new genome version, not activated), delete (soft: RETIRED), selfEdit, list, get. Every mutation passes the safety gate (AGENT_CREATE, GENOME_CHANGE, AGENT_DELETE, plus PERMISSION_CHANGE when permissions differ) [[platform.safety-officer]], is written to the revision log and reported to the monitor [[platform.monitoring]].

The master decides through a council (planner, coordinator, committee pragmatist/strict/redteam) with rule MAJORITY, UNANIMOUS or WEIGHTED. Master self-edits activate only after a referee comparison [[platform.referee-and-held-out]]; otherwise they are rolled back.

Defaults for generated sub-agents: labs [python-runner, dataset-store] unioned with the template labs; project-read grant; prompts pinned to the version current at creation; an output contract asking for ONLY a JSON object with the fields the referee reads.

Pitfall: a request for a new permission (e.g. a device) must name the exact tool id so the master can add it to permissions.labs.
