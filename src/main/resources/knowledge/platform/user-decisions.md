---
id: platform.user-decisions
title: "User decisions"
kind: PLATFORM_DOC
tags: [decisions, user, escalation]
---

# User decisions

When an action needs a human (safety ESCALATE, device consent, stuck evolution), a decision is requested with a question, options and context. It emits USER_ESCALATION and appears in the UI. GET /api/decisions/open lists them; POST /api/decisions/{id}/answer answers. Waiters block until answered or timeout.

Use for: genuinely ambiguous goals, irreversible actions, consent [[platform.devices]], safety escalations [[platform.safety-officer]]. Do not use for questions your tools can answer.

Good request: one clear question, 2-4 concrete options, the consequence of each, and the default if unanswered. Track the blocked work on the task board [[platform.task-board]].
