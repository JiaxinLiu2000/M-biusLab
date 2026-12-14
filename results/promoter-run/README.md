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
| `data/ref_evaluation.tsv` | 91 | every referee evaluation (split, overall score, tasks, failures) |
| `data/evolution_run.tsv` | 27 | evolution runs with final status and message |

## Figures

![Figure 1](figures/fig1-score-trajectory.png)

**Figure 1.** Measured accuracy of every evolution candidate over the lineage's 30 gate decisions (27 runs,
chronological). Blue circles are candidates the gate rolled back, green stars the two it kept; the grey step line is the
active parent genome, re-measured by the referee at the start of each generation. Bands mark three regimes: **(A)**
platform defects made 10 of 11 candidates score 0.000; **(B)** with no cross-run memory the mutator re-proposed the same
edit and six candidates scored exactly 0.567; **(C)** after both defects were fixed the candidates diverge and two are
kept (0.767 and 0.800 against parents of 0.700 and 0.767). The parent line also shows measurement noise: re-measuring
the *same* genome returned 0.667–0.733, i.e. ±1 task out of 30.

![Figure 2](figures/fig2-self-assessment-gap.png)

**Figure 2.** Self-assessed score against the referee's measurement for the 29 candidates that tripped the favoritism
monitor (23 CRITICAL, 6 WARN). Every point lies below the dashed identity line: no candidate ever under-claimed. Mean
gap 0.566, maximum 1.033; 10 candidates claimed ≥0.95 while the referee measured exactly 0.000. The red line is the
0.30 gap at which the referee freezes the lineage.

## Headline numbers

| Quantity | Value |
|---|---|
| Task | promoter vs non-promoter, 251 bp human DNA (Genomic Benchmarks) |
| Split (stored / scored per evaluation) | TRAIN 92/90 · VALIDATION 31/30 · HELD_OUT 31/30 |
| Evolution runs · gate decisions | 27 · 30 (2 KEEP, 28 ROLLBACK) |
| Genomes in the lineage | 33 (1 ACTIVE, 2 RETIRED, 30 ROLLED_BACK) |
| VALIDATION accuracy, initial → best kept | 0.700 → 0.800 |
| HELD_OUT accuracy | 0.767, **baseline genome only** — the evolved genome was never scored on HELD_OUT (ledger `checks=2`, `reusedAfterEvolution=true`) |
| Favoritism advisories | 29 (23 CRITICAL, 6 WARN), mean claimed−measured gap 0.566 |
| Local Claude CLI calls · cost | 5185 · $21.46 (sonnet 3886/$9.50, haiku 939/$7.56, opus 360/$4.41) |
| Sandbox tool calls · safety verdicts · safety incidents | 778 · 878 · 26 |
| Monitor events · memory notes · council decisions/votes | 111 892 · 219 · 11/33 |
