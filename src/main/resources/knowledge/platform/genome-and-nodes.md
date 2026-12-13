---
id: platform.genome-and-nodes
title: "Genomes and node kinds"
kind: PLATFORM_DOC
tags: [genome, nodes, runtime]
---

# Genomes and node kinds

A genome is the versioned, immutable definition of an agent: a DAG of node genes, edges, a permission set and params. Saving creates a new version (deduplicated by content hash); only the ACTIVE version runs. Changes go through evolution edits [[platform.evolution-edits]] or the master's factory [[platform.agent-factory]].

## Node kinds (NodeKind)
- INPUT / OUTPUT: pass the merged input through; OUTPUT values become the run output. Protected: cannot be removed.
- LLM: renders the gene's promptKey (pinned promptVersion, see [[platform.prompt-library]]) and calls the model. Default vars: role, description, input (JSON of node input) unless config.vars overrides. config.jsonSchema → structured output with validation + retries; the last LLM before OUTPUT also uses genome params.outputSchema. Plain replies give {outputKey|text: content}.
- DECISION: asks Decision yes/no style questions; flattened answers drive conditional edges.
- CODE: calls a registered Java function: text.template, json.pick, collect.merge, score.threshold.
- TOOL / LAB: invoke a lab tool; the tool id must be in permissions.tools / permissions.labs, otherwise FORBIDDEN (fail closed). See [[platform.lab-tools-and-python-sandbox]].
- MEMORY_READ: searches memory. Config: queryKey (input key holding the query, default "query"), text (fixed query used when the input key is absent), scopes (PRIVATE/GROUP/PUBLIC), groupIds, kinds (e.g. [SKILL, PLATFORM_DOC], LESSON, SOURCE), limit (default 5), outputKey (default "memories"), compact (return short bodies). Output: {memories: [{id,title,body,scope,score}]}.
- MEMORY_WRITE: writes a note (see [[platform.memory]]).
- SUBAGENT_CALL: runs another agent with depth limiting.

## Edges and execution
Edges may be conditional: key == value or key != value; inactive branches are skipped. Cycles are rejected (VALIDATION). Each node runs on its own virtual thread with config.timeoutMs (default 120000). Runs are idempotent per invocationId: replaying returns the stored result.

## Pitfalls
- Adding a LAB node without the matching permission makes every call fail.
- A TOOL / LAB node's output is the tool's result object merged into the node input, so each of its fields becomes a
  prompt variable of its own (`{{label}}`, `{{score}}`); nothing is keyed under the tool or module name, and an LLM
  prompt referring to a variable no upstream node produced fails the run with VALIDATION.
- Keep node outputs as small JSON maps with explicit keys; downstream nodes merge inputs.
