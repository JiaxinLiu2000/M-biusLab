---
id: platform.memory
title: "Memory: scopes, groups, backends"
kind: PLATFORM_DOC
tags: [memory, notes]
---

# Memory: scopes, groups, backends

Memory notes have a scope: PRIVATE (owner only, always read/write), GROUP (members of groupId; default read), PUBLIC (everyone; master default read/write). Explicit permissions in the genome win. Unauthorized access → FORBIDDEN.

Backends: "obsidian" (Markdown vault + MySQL metadata + Qdrant vectors, keyword fallback when vectors are degraded) and "episodic-log" (per-agent JSONL timeline, recency-weighted). Switch with the SET_MEMORY_BACKEND edit [[platform.evolution-edits]].

Note kinds include LESSON (evolution reflections), SOURCE (web research), SUMMARY (compaction), SKILL and PLATFORM_DOC [[platform.skill-library]].

## Append-only
Never overwrite. To correct a note, write the corrected note, then invalidate the old one with a reason and supersededBy = new note id. Identical content is deduplicated. Compaction merges similar notes into a SUMMARY and invalidates originals.

## Read/write in graphs
Use MEMORY_READ / MEMORY_WRITE nodes [[platform.genome-and-nodes]]. Writing to shared scopes is reviewed as MEMORY_SHARED_WRITE [[platform.safety-officer]].

Tips: give notes specific titles and concrete bodies; record provenance [[skill.data-handling-and-provenance]].
