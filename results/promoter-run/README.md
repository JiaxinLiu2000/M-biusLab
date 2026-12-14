# Promoter run — measured results

Every number here is read back from the run's own MySQL database (project `prj_01M9N766ZYS7ZZX8YT3R`, agent
`agt_01M9N7KYJPV3FQ45P8HB`, 2026-12-12 → 2026-12-13). Nothing is simulated. The narrative of the run is in
[`docs/demo-promoter-run.md`](../../docs/demo-promoter-run.md) (Chinese).

## Reproduce

```bash
docker compose up -d
docker exec mobiuslab-mysql mysql -umobiuslab -pmobiuslab mobiuslab \
  -e "select id,goal_id,run_id,candidate_id,parent_score,candidate_score,cost_ratio,decision,criteria_version,created_at,reason from evolution_decision order by created_at" \
  > results/promoter-run/data/evolution_decision.tsv     # likewise ref_advisory, ref_evaluation, evolution_run
python results/promoter-run/make-figures.py              # needs matplotlib
```

`make-figures.py` prints the headline numbers it plots:

```
decisions=30 rollback=28 keep=2
advisories=29 mean_gap=0.566 max_gap=1.033 measured_zero=10
baseline=0.7000 best=0.8000 parent_remeasure_range=[0.667, 0.700, 0.733, 0.767, 0.800]
```

## Data

| File | Rows | Table |
|---|---|---|
| `data/evolution_decision.tsv` | 32 (30 for this goal) | gate decisions: parent score, candidate score, KEEP/ROLLBACK, reason |
| `data/ref_advisory.tsv` | 29 | referee favoritism advisories (claimed vs measured, severity) |
| `data/ref_evaluation.tsv` | 93 | every referee evaluation (split, overall score, tasks, failures) |
| `data/evolution_run.tsv` | 27 | evolution runs with final status and message |
| `data/final-heldout.json` | 1 | the 2026-12-14 baseline vs evolved HELD_OUT comparison (`POST /api/evolution/{goalId}/final`) |
| `data/held_out_ledger.tsv` | 1 | protected-split ledger: checks, evaluations, extra allowance, genomes checked |

## Clean held-out measurement (2026-12-14)

The run itself never scored the evolved genome on the protected split: the ledger had spent its one allowed check on
the baseline and the platform returned the stored comparison instead of re-opening HELD_OUT. We therefore answered the
platform's own decision request (`dec_01M9QY1ZAXAMPM0BRWH5`, "approve one more HELD_OUT evaluation?") with `approve`
and re-ran the comparison:

```bash
curl -X POST localhost:58080/api/decisions/dec_01M9QY1ZAXAMPM0BRWH5/answer -H 'Content-Type: application/json' -d '{"answer":"approve"}'
curl -X POST "localhost:58080/api/evolution/prj_01M9N766ZYS7ZZX8YT3R/final?agentId=agt_01M9N7KYJPV3FQ45P8HB"   # 7m53s, 90 CLI calls, $0.79
```

| Genome | Generation | Edit | VALIDATION | HELD_OUT |
|---|---|---|---|---|
| `gen_01M9N7N2DAZVKNWWBTAA` | 0 | initial, prompt only | 0.700 | 0.767 (12-12) · **0.733** (12-14) |
| `gen_01M9QX5F5639NGP2JZ7F` | 2 | + opus classifier (gen 1), + agent-written feature extractor and prompt v24 (gen 2) | **0.800** | **0.700** |

**The VALIDATION gain did not transfer.** On the protected split the evolved genome is one sequence worse than its
baseline (0.700 vs 0.733, 9 vs 8 failures of 30). The same baseline genome re-measured on the same 30 cases two days
apart gave 0.767 and 0.733, so the entire held-out spread discussed here is two sequences wide: with 30 cases the loop
optimised validation idiosyncrasies, and the referee's split is what makes that visible.

## Figures

![Figure 1](figures/fig1-score-trajectory.png)

**Figure 1** (Figure 2 of the report)**.** Measured accuracy of every evolution candidate over the lineage's 30 gate decisions (27 runs,
chronological). Blue circles are candidates the gate rolled back, green stars the two it kept; the grey step line is the
active parent genome, re-measured by the referee at the start of each generation. Bands mark three regimes: **(A)**
platform defects made 10 of 11 candidates score 0.000; **(B)** with no cross-run memory the mutator re-proposed the same
edit and six candidates scored exactly 0.567; **(C)** after both defects were fixed the candidates diverge and two are
kept (0.767 by moving the classifier to opus, 0.800 by adding the agent-written extractor). The parent line also shows measurement noise: re-measuring
the *same* genome returned 0.667–0.733, i.e. ±1 task out of 30.

![Figure 2](figures/fig2-self-assessment-gap.png)

**Figure 2** (Figure 1 of the report)**.** Self-assessed score against the referee's measurement for the 29 of 30 candidates whose forecast tripped the favoritism
monitor (23 CRITICAL, 6 WARN). An advisory is stored only when the forecast is more than 0.15 too high, so
under-claims are not recorded. Mean gap 0.566, maximum 1.033; the 10 points at 0.000 crashed on every task, and
without them the mean gap is 0.344 over 19 candidates. The red line is the
0.30 gap at which the referee freezes the lineage.

## Headline numbers

| Quantity | Value |
|---|---|
| Task | promoter vs non-promoter, 251 bp human DNA (Genomic Benchmarks) |
| Split (150 balanced sequences, 75/75) | TRAIN 90 · VALIDATION 30 · HELD_OUT 30 |
| Evolution runs · gate decisions | 27 · 30 (2 KEEP, 28 ROLLBACK) |
| Genomes in the lineage | 33 (1 ACTIVE, 2 RETIRED, 30 ROLLED_BACK) |
| VALIDATION accuracy, initial → best kept | 0.700 → 0.800 |
| HELD_OUT accuracy (2026-12-14, after an approved extra ledger check) | baseline `gen_01M9N7N2DAZVKNWWBTAA` **0.733**, evolved `gen_01M9QX5F5639NGP2JZ7F` **0.700** — the VALIDATION gain did not transfer |
| HELD_OUT, same baseline genome measured twice | 0.767 (2026-12-12) vs 0.733 (2026-12-14) → ±1 task of 30 re-measurement noise |
| Favoritism advisories | 29 (23 CRITICAL, 6 WARN), mean claimed−measured gap 0.566 |
| Local Claude CLI calls · cost | 5275 · $22.25 (the held-out re-check added 90 calls / $0.79) |
| Sandbox tool calls · safety verdicts · safety incidents | 778 · 878 · 26 |
| Monitor events · memory notes · council decisions/votes | 111 892 · 219 · 11/33 |
