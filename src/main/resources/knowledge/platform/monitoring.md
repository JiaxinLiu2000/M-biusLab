---
id: platform.monitoring
title: "Monitoring"
kind: PLATFORM_DOC
tags: [monitor, observability]
---

# Monitoring

Every agent, node and module reports to the monitor: TASK_START/TASK_END/TASK_FAIL spans, DATA_FLOW, TOOL_CALL, MEMORY_READ/WRITE, LLM_CALL (tokens, cost, cache hit, latency), SAFETY_VERDICT, DECISION, MESSAGE_SENT/RECEIVED, USER_ESCALATION, LOG.

REST: GET /api/monitor/stream (SSE; filters agentId, types, sourceKind), /recent?limit=, /trace/{traceId}, /agents/{agentId}?since=&limit=, /stats; GET /api/usage for cost; GET /api/agents/{id} for per-node stats; GET /api/health.

Use traces to debug a failing run node by node [[skill.robust-code-and-debugging]], and usage to watch budget. Sealed held-out runs show no payloads [[platform.referee-and-held-out]]. Related: [[platform.team-topology]].
