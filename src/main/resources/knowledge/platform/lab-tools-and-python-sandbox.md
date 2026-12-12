---
id: platform.lab-tools-and-python-sandbox
title: "Lab tools and the Python sandbox"
kind: PLATFORM_DOC
tags: [lab, tools, python, sandbox]
---

# Lab tools and the Python sandbox

Lab tools are invoked by LAB/TOOL nodes with LabRequest {requestId, operation, args}. Permission: the tool id must be in the genome's permissions.labs or permissions.tools. Concurrency: EXCLUSIVE (1), POOLED (n), SHARED. Finished requestIds return the stored result (idempotent).

## Built-ins
- python-runner (POOLED 2), op run {script, argv, mountShared}: runs Python in Docker with no network, 512 MB memory, 1 CPU, 128 pids, read-only fs with /tmp tmpfs, 120 s timeout. The script is first reviewed as CODE_EXEC [[platform.safety-officer]]; denied scripts never run.
- dataset-store (SHARED): put {path, content}, get {path}, list {dir} under shared/datasets/** [[platform.workspaces]].
- device:<deviceId>: device commands [[platform.devices]].
- <agentId>.<name>: agent-written modules created via CREATE_CODE_MODULE [[platform.evolution-edits]].

## Writing sandbox scripts
Use the standard library only (no network, assume no numpy). Read inputs from argv or mounted shared files, print one JSON object to stdout, keep runtime well under the timeout. See [[skill.python-sandbox-analysis]].
