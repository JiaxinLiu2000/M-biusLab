# training

Exports the platform's own evolution traces as fine-tuning JSONL.

`GET /api/training/export?goalId=<goal>&format=sft|preference` → `application/x-ndjson` stream (attachment).

| Class | Role |
|---|---|
| `TrainingExportService` | Safety check (`ActionKind.DATA_EXPORT`, fails closed without a gate), JSONL streaming, `RevisionLog` entry (`training_export` / goal / `EXPORT`), `DECISION` monitor event from `training.export`. |
| `TraceRepository` | Reads `evolution_decision` ⋈ `evolution_candidate`, TRAIN task **ids** from `ref_task_case`, and the matching `agent_run` rows (ids recomputed with `DefaultEvolutionEngine.refereeInvocationId`, generations 0..candidate generation). |
| `TraceSanitizer` | Redacts the `safety/default-rules.yml` secret patterns plus whole PEM private-key blocks; detects sealed runs. |
| `web.TrainingController` | REST endpoint. |

Rows:
- `sft`: `{"messages":[{"role":"user","content":<run input JSON>},{"role":"assistant","content":<run output JSON>}],"meta":{decisionId,runId,candidateId,generation,decision,taskId,genomeId}}` — one per TRAIN task run of each KEEP candidate genome.
- `preference`: `{"prompt":[user],"chosen":[assistant],"rejected":[assistant],"scoreDelta":<chosen − rejected decision score>,"meta":{…,rejectedGenomeId}}` — KEEP: candidate chosen over parent; ROLLBACK: parent chosen over candidate; only tasks where both sides have a run.

Exclusions: VALIDATION / HELD_OUT tasks are never addressed (HELD_OUT ids also carry a nonce), sealed runs (`{"sealed":true}` / `__sealed`) and non-OK runs are skipped, and no referee data (expectations, per-task scores, criteria) is exported.

Gap: individual LLM prompt/response bodies are not persisted (`llm_call` holds usage only), so rows are agent-level (task input → agent output), not per-LLM-call chat turns, and the genome system prompt is not included. Team-evolution decisions are not exported.
