---
id: platform.skill-library
title: "Skill library"
kind: PLATFORM_DOC
tags: [skills, knowledge]
---

# Skill library

Skills are reusable how-to notes (kind SKILL) stored in public memory alongside platform docs (kind PLATFORM_DOC). Start at [[skill.index]] and [[platform.index]].

## Finding skills
Add a MEMORY_READ node with kinds [SKILL, PLATFORM_DOC], scopes [PUBLIC], a queryKey pointing at the task description, limit 3-5 [[platform.genome-and-nodes]]. Programmatically: SkillLibrary.find(agentId, query, limit), get(skillId). REST: GET /api/knowledge/skills, GET /api/knowledge/skills/{id}.

## Proposing skills
SkillLibrary.propose(actor, agentId, draft, reason) or POST /api/knowledge/skills with body:
{agentId, draft: {skillId | null, name, summary, whenToUse, body}, reason}
skillId null creates a new skill; an existing id creates a new version that supersedes the old one (append-only [[platform.memory]]). Proposals pass safety review as MEMORY_SHARED_WRITE [[platform.safety-officer]]: keep them general, concrete, free of task answers and secrets.

## Outcomes
Record whether a skill helped (recordUse(skillId, agentId, success)) so useful skills rank higher.

## From lessons to skills
Evolution writes LESSON notes [[platform.evolution-edits]]. When a lesson is reusable beyond one task, turn it into a skill: name, one-sentence whenToUse, numbered steps, pitfalls.
