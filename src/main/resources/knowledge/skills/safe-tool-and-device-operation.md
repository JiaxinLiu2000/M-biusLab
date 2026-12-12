---
id: skill.safe-tool-and-device-operation
title: "Safe tool and device operation"
kind: SKILL
tags: [safety, devices, tools]
skillId: skill.safe-tool-and-device-operation
name: "Safe tool and device operation"
summary: "Operate tools and devices conservatively so actions are reversible, reviewed and unlikely to be denied."
whenToUse: "Use before invoking lab tools, running code, or commanding a device."
---

# Safe tool and device operation

1. Read the tool/device catalog; check args are in range ([[platform.devices]]).
2. Prefer read-only commands; dry-run or simulate first.
3. Request the minimal scope (READ before CONTROL) and explain the purpose.
4. Use idempotent ids (requestId/commandId) and reuse them on retry.
5. One mutating step at a time; verify state after each.
6. Stay in your workspace; no secrets, no network ([[platform.safety-officer]]).
7. On DENY: stop, rethink, or ask the user ([[platform.user-decisions]]).
