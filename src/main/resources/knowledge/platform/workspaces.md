---
id: platform.workspaces
title: "Workspaces and file locks"
kind: PLATFORM_DOC
tags: [workspace, files]
---

# Workspaces and file locks

Areas: PRIVATE (workspaces/agents/<id>, per agent), SHARED (workspaces/shared, all agents, locked), PROJECT (the user's project root folder; masters always, sub-agents need the project-read grant; writing is reviewed as PROJECT_FILE_WRITE).

Paths are relative. Absolute paths, .. escapes and symlinks leaving the root are FORBIDDEN. Shared access uses per-path read/write locks (parents read-locked, acquired in sorted order); timeouts → TIMEOUT. A genome may share another agent's workspace (SHARED_WITH).

Datasets live under shared/datasets/** via the dataset-store tool [[platform.lab-tools-and-python-sandbox]]. Shared writes emit DATA_FLOW events [[platform.monitoring]]. Uploads land in projects/<id>/uploads/.

Pitfalls: keep shared writes short; write to a new file then reference it rather than editing large shared files concurrently.
