---
id: platform.prompt-library
title: "Prompt library"
kind: PLATFORM_DOC
tags: [prompts, caching]
---

# Prompt library

Prompts are versioned templates keyed by name. LLM nodes reference promptKey and are pinned to a version [[platform.genome-and-nodes]].

Seed file shape (classpath prompts/<module>.yml, imported as v1 if the key is new):
prompts: [{key, ownerAgentId?, segments: [{role: SYSTEM|USER|ASSISTANT, volatility, text}]}]

Rendering: segments are stable-sorted by volatility (low first), {{var}} substituted (missing var → VALIDATION), adjacent same-role segments merged. Identical stable segments give a byte-identical prefix, so the provider's prefix cache hits.

## Cache-friendly prompts
- Put fixed instructions, rules, schemas in low-volatility segments; per-call data (input, memories) last with high volatility.
- Do not put timestamps, ids or random content in stable segments.

## Changing prompts
propose(key, segments) is reviewed as PROMPT_CHANGE [[platform.safety-officer]] and creates version max+1 superseding the latest; concurrent proposals → CONFLICT. Existing genomes keep their pinned version; use UPDATE_PROMPT via evolution [[platform.evolution-edits]].
