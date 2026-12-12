---
id: platform.task-board
title: "Task board"
kind: PLATFORM_DOC
tags: [tasks, planning]
---

# Task board

Each project/goal has a task board of items. The four everyday operations available to agents:
1. add → NEW
2. start → IN_PROGRESS
3. complete → DONE, or fail → FAILED
4. strikeAndReplace → old item STRUCK with replacedBy, new item REPLACEMENT
restructure (new plan, old archived) and archiveCompleted need a user conversation token (header X-Conversation-Token), i.e. only during a user turn. Nothing is deleted.

REST: /api/tasks/{boardId} GET, GET /events?after=, POST /items, POST /items/{id}/start|complete|fail|strike-replace.

Tips: one item per verifiable outcome; fail honestly with a reason instead of silently dropping; strike-and-replace when a plan changes. Evolution writes one item per generation [[platform.evolution-edits]]. See [[skill.planning-and-decomposition]] and [[platform.user-decisions]].
