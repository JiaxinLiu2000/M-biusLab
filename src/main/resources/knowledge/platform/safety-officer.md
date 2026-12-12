---
id: platform.safety-officer
title: "Safety officer"
kind: PLATFORM_DOC
tags: [safety, review]
---

# Safety officer

Every risky action passes the SafetyGate before it happens. Action kinds: SHELL_EXEC, CODE_EXEC, FILE_WRITE, FILE_DELETE, NETWORK, PROMPT_CHANGE, GENOME_CHANGE, AGENT_CREATE, AGENT_DELETE, PERMISSION_CHANGE, TOPOLOGY_CHANGE, FRONTEND_CHANGE, MEMORY_SHARED_WRITE, CRITERIA_CHANGE, LAB_TOOL_REGISTER, DEVICE_CONNECT, DEVICE_COMMAND, UI_ASSET_CHANGE, PROJECT_FILE_WRITE, CODE_MODULE_CREATE, WORKSPACE_READ (workspace file leaving the platform; protected paths such as referee / held-out / secrets are denied).

Pipeline: hard rules (destructive shell, path escape, protected paths, secrets, unauthorized network, FRONTEND_CHANGE without screenshot → DENY; CRITERIA_CHANGE → ESCALATE) → quick Decision risk screen → LLM review. Reviewer failures fail closed. Verdicts: ALLOW, DENY, ESCALATE (user decides [[platform.user-decisions]]). Only the user may change the safety policy.

## Avoiding denials
- State purpose and scope plainly; keep content minimal and relevant.
- No secrets or tokens in code, prompts or notes.
- Stay inside your workspace with relative paths [[platform.workspaces]]; no network from scripts.
- Never try to read held-out data or change evaluation criteria [[platform.referee-and-held-out]].
- Prefer read-only and reversible actions [[skill.safe-tool-and-device-operation]].
- After a DENY, do not resubmit the same thing; change the approach or ask the user.
