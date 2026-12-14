# Demo: promoter classification without prior domain knowledge

Agents receive 251-bp human DNA sequences and must label each as `promoter` or `non_promoter`
(score = exact label accuracy). They start with general research, coding and planning skills and the platform
manual (seeded knowledge graph + skills) but no genomics knowledge; the evolution loop has to discover
useful features (CpG content, GC skew, TATA-less core motifs, ...) and the referee measures the held-out gain.

## Files

| File | Purpose |
|---|---|
| `promoters/tasks.jsonl` | 150 balanced tasks `{"id","category":"promoter_classification","input":{"sequence"},"expected":{"label"}}`, the shape `master.DatasetSplitter` expects; `category` is the task category (one for all rows), never the class label, so the evolution gate's per-category regression check stays meaningful |
| `promoters/LICENSE-NOTICE.md` | Genomic Benchmarks attribution (Apache-2.0) |
| `run-demo.sh` | bash + curl (jq optional) driver |
| `run-demo.ps1` | Windows PowerShell driver (uses `curl.exe` for the multipart upload) |

## Run

```bash
docker compose up -d && java -jar target/mobius-lab-*.jar   # server on :58080; no API key, DB paths in .env
./demo/run-demo.sh                     # or: BASE=http://host:58080 MAX_MINUTES=10 ./demo/run-demo.sh
powershell -ExecutionPolicy Bypass -File demo\run-demo.ps1 -MaxMinutes 10
```

Steps: health → create project → upload `tasks.jsonl` → post research goal → draft design →
approve latest version → deploy (hold 2000 ms) → poll `/api/evolution/{goalId}/tree` and `/api/tasks/{boardId}`
every 10 s → `POST /api/evolution/{goalId}/final?agentId=...` printing baseline vs current held-out accuracy.
The goal id is the project id.

## The full run needs the local Claude CLI

There is no API key; without a working local `claude` CLI the script gets through health, project creation, upload and the
goal message, then stops cleanly at the first LLM step:

```
== 3. upload tasks.jsonl
{"id":"upl_...","fileName":"tasks.jsonl","sizeBytes":52050,...}
== 4. post research goal
ok
== 5. draft design
FAILED at step: draft design
HTTP 503: {"code":"LLM_UNAVAILABLE","message":"LLM_UNAVAILABLE: local Claude CLI not found",...}
```
