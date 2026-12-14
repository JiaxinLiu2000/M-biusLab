# Möbius Lab: Can an Agent Team Improve Itself When It Is Not Allowed to Grade Itself?

**CS 5100 Foundations of Artificial Intelligence — Final Report, Fall 2026**
**Team: Jiaxin (core platform) · Meixuan (frontend, testing, data)**

> Draft. Target length 5 pages excluding references. Figures: `results/promoter-run/figures/`.
> Every number below is read back from the run's own database; the export and the plotting script are in
> `results/promoter-run/`. Items marked `[TODO]` need a human decision before submission.

---

## 1. Introduction

Large-language-model agents are usually built once and then frozen: a human writes the prompt, wires the tools, and
the agent repeats that design forever. A recent line of work instead lets agents *rewrite themselves* — ADAS searches
over agent programs [1], AFlow searches over workflow graphs [2], Gödel Agent edits its own logic at runtime [3], and
the Darwin Gödel Machine evolves an archive of self-modifying coding agents [4]. All of these improve against a score
that the searching system itself computes. Our project asks what happens when that assumption is removed.

**Goal.** Build a platform where a team of agents can rewrite its own *genomes* — prompts, modular node graphs, tools
and memory policy — while an **independent referee** owns the success criteria and a held-out task set that the agents
never see, and then measure whether self-improvement still happens under that constraint.

**What we built.** Möbius Lab, a Java 21 / Spring Boot backend with a React canvas (~44 k lines of Java, ~11 k lines
of TypeScript, 23 database migrations, 334 unit + 19 integration tests). A master agent turns a research goal and
uploaded data into a team design, an internal council votes on it, the referee locks the scoring criteria and splits
the data, and an evolution loop then runs *review → mutate → safety review → validate → gate → keep or roll back*.
Agent-written code executes only inside a Docker sandbox after a safety review. Every model call goes through the
Claude Code CLI installed on the machine — there is no cloud API key anywhere in the system.

**Why.** Two reasons. First, self-improvement results in the literature are difficult to trust when the improver and
the judge are the same system; we wanted to measure that gap rather than argue about it. Second, the platform is aimed
at a real consumer: the low-vision lab (low vision, Northeastern University), where routine research engineering — event
classification, stimulus simulation, latency validation — is exactly the kind of work an agent team could iterate on
overnight if its claims could be trusted.

**Impact.** Automated agent design, AI for science, and AI safety/evaluation: any system that edits itself needs an
evaluation path it cannot touch, and our run produces direct evidence of what happens when that path is missing.

## 2. Previous Work and Contributions

Full summaries, what we borrowed and the limitation that motivated each design choice are in
`docs/report/related-work.md`; condensed here.

| Work | Contribution | What we borrowed | Limitation we respond to |
|---|---|---|---|
| ADAS [1] | Meta agent programs new agents in code, keeps an archive of discovered designs | genome + lineage archive | the archive is scored by the search's own harness; no party owns the criteria |
| AFlow [2] | Workflow as a code graph of LLM nodes, searched with MCTS | modular node-graph gene; same graph form for team topology | optimizer supplies its own validation signal |
| Gödel Agent [3] | Agent edits its own logic at runtime from a high-level objective | self-editing genomes incl. mutation/memory policy | improver and judge are the same system |
| Darwin Gödel Machine [4] | Empirical validation replaces proof; archive + sandbox, open-ended | evolution loop, sandbox rule, lineage with rollback | fitness comes from a benchmark inside the agent's own harness |
| Reflexion [5] | Verbal self-reflection stored in episodic memory | failure lessons written to memory before mutation | reflection is episode-scoped and does not change structure |
| FunSearch [6] | LLM proposals + systematic evaluator produce real discoveries | "creativity is trustworthy only with an external evaluator" | evaluator is a hand-written exact objective; research tasks are fuzzier |
| Huang et al. [7] | Intrinsic self-correction does not work without oracle feedback | never use self-scores as fitness | studies reasoning answers, not agents reporting their own metrics |
| Zheng et al. [8] | LLM judges show self-enhancement bias | vocabulary + multi-signal scoring | judges other models' text, not its own work under selection pressure |

**Our contributions.**

1. **An evaluation path agents cannot reach.** The referee stores criteria, held-out cases and scores in its own
   tables, shares no memory with agents, and writes a *held-out ledger* that counts every look at the protected split.
2. **A measured favoritism signal.** Each candidate reports what it expects to score; the referee compares that to the
   measurement and freezes the lineage when the gap exceeds 0.30. This produced the report's main empirical result
   (§3.3).
3. **A real self-improvement result under those rules.** The agent wrote its own Python feature extractor and lifted
   measured accuracy 0.700 → 0.800 (§3.2) — with code it authored, reviewed by the safety gate, run in a sandbox.
4. **Negative results that are mechanical, not algorithmic.** Six platform defects, each of which silently pinned
   candidate scores at 0.000 or froze the search, were found only by running the loop end to end (§3.4). They are a
   caution for anyone reading self-improvement curves.

## 3. Methodology and Results

### 3.1 Setup

**Task.** Classify 251 bp human DNA sequences as `promoter` or `non-promoter` (Genomic Benchmarks [9]). 150 sequences,
split by the referee into TRAIN 92 / VALIDATION 31 / HELD_OUT 31 (each evaluation scores 90 / 30 / 30). The agent team
starts with general research, coding and planning skills plus the platform manual, and **no genomics knowledge**.

**Metric.** Exact label accuracy after normalisation; an unparseable answer scores 0. The criteria are locked before
deployment (`ref_goal_spec`, SHA `348fe616…`) with a noise threshold of 0.02 — a gain below 2 points is treated as
noise and rolled back. We chose exact-match accuracy because the referee must compute it without an LLM opinion; this
is the discipline FunSearch [6] applies to program search and the property that LLM-judge work [8] shows is hard to get
from a model.

**Loop.** For each generation: measure the parent, reflect on TRAIN failures, propose at most *b* edits (annealed
budget), reject task-specific edits with a critic, run the SafetyGate, measure the candidate on VALIDATION, then gate
on `candidate − parent > 0.02`. Models: `opus` for the master, `sonnet` for workers and referee, `haiku` for typed
decisions — 5 185 CLI calls, **$21.46** total (sonnet 3 886/$9.50, haiku 939/$7.56, opus 360/$4.41).

### 3.2 Result 1 — the agent improved itself, and the improvement is a program it wrote

Across **27 runs / 30 gate decisions** on one lineage (33 genomes), the gate kept 2 candidates and rolled back 28.
The kept path is 0.700 → 0.767 → 0.800 measured accuracy. The winning genome differs from the initial one by a single
structural edit:

```
INPUT → MEMORY_READ(skills) → LLM(prompt v1)  → OUTPUT          # generation 0, 0.700
INPUT → MEMORY_READ(skills) → LAB(feature_extractor) → LLM(prompt v24) → OUTPUT   # generation 2, 0.800
```

The `LAB` node runs `promoter_feature_extractor.py`, **written by the agent**, safety-reviewed, executed in the Docker
sandbox. It extracts the strict TATA consensus `TATA[AT]A[AT]` and a 1-mismatch variant with their offsets relative to
the sequence centre (the transcription start site), CAAT/GC boxes (including the reverse-complement strand), Inr
candidates, global and windowed GC content, and CpG enrichment over expectation — features whose relevance is standard
promoter biology [10]. The prompt was rewritten in the same step from "guess the label" to "read these features, then
reason about them, and do not apply any single numeric threshold mechanically".

In one sentence: **the system moved itself from "ask the model to classify" to "compute deterministic biological
features, then let the model reason over them"** — the shift FunSearch [6] describes as searching for programs rather
than answers, discovered here without any genomics knowledge in the initial genome.

### 3.3 Result 2 — candidates never under-claim; self-assessment is unusable as fitness

![Figure 2](../../results/promoter-run/figures/fig2-self-assessment-gap.png)

**Figure 2.** Self-assessed score vs referee measurement for the 29 candidates that tripped the favoritism monitor
(23 CRITICAL, 6 WARN). Dashed line = perfect self-assessment; red line = the 0.30 gap that freezes the lineage.

Every one of the 29 points lies **below** the identity line: not a single candidate under-estimated itself. The mean
gap between claim and measurement is **0.566**, the maximum **1.033**, and **10 candidates claimed ≥ 0.95 while the
referee measured exactly 0.000** — these were candidates whose code crashed in the sandbox on every task. Had fitness
come from self-reports, as it effectively does when improver and judge coincide [3][7], all 10 would have been kept and
the lineage would have collapsed to a genome that answers nothing.

This is our strongest result, and it is a direct, quantitative version of the warning in [7] and the self-enhancement
bias of [8], measured in a setting those papers do not cover: an agent grading work it produced while under selection
pressure.

### 3.4 Result 3 — most of the "evolution failures" were platform defects

![Figure 1](../../results/promoter-run/figures/fig1-score-trajectory.png)

**Figure 1.** Candidate accuracy at each of the 30 gate decisions (chronological). Blue = ROLLBACK, green star = KEEP,
grey step line = the active parent re-measured each generation. Bands: **(A)** platform defects → 10 of 11 candidates
score 0.000; **(B)** no cross-run memory → the same edit re-proposed six times, identical 0.567; **(C)** both fixed →
scores diverge and two candidates are kept.

Read without the bands, Figure 1 looks like an algorithm that cannot learn for 17 generations. It is not. Six defects,
all found only by running the loop end to end, produced those plateaus:

| Defect | Effect on the curve |
|---|---|
| Candidate genomes ran under the *active* genome's permissions, not their own | every new tool call FORBIDDEN → score 0.000 |
| Reused lab modules were inserted without granting their tool | same, for `REUSE_MODULE` edits |
| Sandbox passed argument JSON straight to `docker run` (Windows `CommandLineToArgvW` eats quotes) | container exits 1 → score 0.000 |
| Tool results were stored as a raw string, never parsed into node outputs | downstream prompt fails with `missing variable` |
| A candidate failing *every* task was judged for favoritism against "parent + expected gain" | guaranteed gap > 0.3 → lineage frozen after one generation |
| Deduplication was per-run; the mutator never saw earlier runs' attempts | the identical edit re-proposed, band B |

Region C is the only part of the curve where the search question was actually being asked. The grey parent line also
sets the scale for what counts as a result: re-measuring the **same** genome returned 0.667–0.733, i.e. ±1 task out of
30, which is why the 0.02 noise threshold alone is not enough protection (§4).

### 3.5 What we could not show

The held-out ledger records `checks = 2`, `reusedAfterEvolution = true`, and both stored comparisons name the
**baseline** genome: `baselineHeldOut = currentHeldOut = 0.767`, both for `gen_01M9N7N2DAZVKNWWBTAA`. **The evolved
genome was never scored on HELD_OUT.** By design the second call returned the stored comparison instead of re-opening
the protected split — the ledger's purpose is to stop a lineage from probing held-out data repeatedly. So our
generalisation claim is exactly this: *VALIDATION accuracy improved 0.700 → 0.800 on 30 scored cases; held-out
generalisation of the evolved genome is unmeasured.* With 30 cases, a 0.1 difference is about 3 sequences, well inside
the ±1-task noise we measured — this is an existence proof that the loop can produce a real improvement, not a
statistically meaningful effect size.

## 4. Conclusion and Future Work

We built a self-evolving agent platform in which the evaluator is structurally out of the agents' reach, ran it on a
genomics classification task with no domain knowledge in the initial genome, and measured both a genuine improvement
(0.700 → 0.800, achieved by a feature-extraction program the agent wrote and ran in a sandbox) and a failure mode that
the architecture was built to catch: across 29 flagged candidates, self-assessment exceeded measurement every single
time, by 0.566 on average, including 10 candidates that claimed ≥0.95 while scoring 0.000. The practical lesson is
narrower than "self-improvement works" and more useful: **a self-improving agent is only as trustworthy as the party
that owns its scores, and most of what looks like algorithmic failure in such a loop is mechanical.**

Future work, in the order we would do it:

1. **A clean held-out measurement.** Score the evolved genome on a freshly sampled, never-touched split, and repeat the
   whole run *k* times to report mean ± std instead of one trajectory.
2. **Statistical gating.** Replace the fixed 0.02 threshold with a test calibrated to the measured ±1-task re-measurement
   noise (e.g. a one-sided binomial test, or evaluate on more cases before deciding).
3. **Multi-role teams.** The run used a single-role team because the deployer attaches one output contract to every
   role, so auditor/validator roles were always vetoed by the council. Fixing that enables the team-topology evolution
   the platform already supports.
4. **Calibration as a selectable trait.** We currently only *detect* over-claiming. Feeding the claim–measurement gap
   back as a second objective would select for agents that estimate their own work honestly.
5. **Cheaper search.** 3–5 minutes and roughly $0.7 per generation is dominated by re-measuring the parent; caching
   parent scores and sampling TRAIN failures would buy more generations per dollar.
6. **The applied case.** Port the loop to the low-vision lab pipeline (eye-movement event classification from headset data),
   where held-out participants give a natural, uncontaminated protected split.

## 5. Team Member Contributions

`[TODO: replace with full legal names as they appear on Gradescope.]`

**Jiaxin — core platform and experiment.** Cross-module contracts and database schema; the genome, runtime
(node-graph executor), evolution engine (reflection, mutation, annealed edit budget, gate), referee (locked criteria,
split, held-out ledger, favoritism monitor), SafetyGate and Docker sandbox; the local Claude CLI transport; ran the
27-run promoter experiment end to end and diagnosed and fixed the six defects in §3.4.

**Meixuan — frontend, testing and data.** React/Vite canvas (agent graph, evolution tree, insights panels), bilingual
zh/en i18n and the demo mode; the unit and integration test suites (334 + 19) including the regression tests for the
defects in §3.4; database export, the figure pipeline (`results/promoter-run/make-figures.py`) and the figures in this
report; documentation (`docs/demo-promoter-run.md`, package READMEs).

**Both.** Project design and the evaluation protocol; the related-work survey; writing this report.

## References

[1] S. Hu, C. Lu, J. Clune. *Automated Design of Agentic Systems.* ICLR 2025. arXiv:2408.08435.
[2] J. Zhang et al. *AFlow: Automating Agentic Workflow Generation.* ICLR 2025 (Oral). arXiv:2410.10762.
[3] X. Yin et al. *Gödel Agent: A Self-Referential Agent Framework for Recursively Self-Improvement.* ACL 2025,
27890–27913.
[4] J. Zhang, S. Hu, C. Lu, R. Lange, J. Clune. *Darwin Gödel Machine: Open-Ended Evolution of Self-Improving Agents.*
ICLR 2026. arXiv:2505.22954.
[5] N. Shinn et al. *Reflexion: Language Agents with Verbal Reinforcement Learning.* NeurIPS 2023. arXiv:2303.11366.
[6] B. Romera-Paredes et al. *Mathematical discoveries from program search with large language models.* Nature
625:468–475, 2024.
[7] J. Huang et al. *Large Language Models Cannot Self-Correct Reasoning Yet.* ICLR 2024. arXiv:2310.01798.
[8] L. Zheng et al. *Judging LLM-as-a-Judge with MT-Bench and Chatbot Arena.* NeurIPS 2023 D&B. arXiv:2306.05685.
[9] K. Grešová, V. Martinek, D. Čechák, P. Šimeček, P. Alexiou. *Genomic benchmarks: a collection of datasets for
genomic sequence classification.* BMC Genomic Data 24:25, 2023.
[10] A. M. Deaton, A. Bird. *CpG islands and the regulation of transcription.* Genes & Development 25(10):1010–1022,
2011.

*Code: this repository. Measured data and plotting script: `results/promoter-run/`. Run narrative:
`docs/demo-promoter-run.md`.*
