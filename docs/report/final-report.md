**Möbius Lab: A Self-Improving Agent Measured by a Referee It Cannot See**

Jiaxin Liu and Meixuan Li

Khoury College of Computer Sciences, Northeastern University, CS5100: Foundations of Artificial Intelligence

# Abstract

Agents that rewrite themselves are usually graded by the system that rewrites them, so a reported gain and a self-report are hard to tell apart. We remove that overlap and measure what is left. In Möbius Lab, a master agent designs a team, an independent referee locks the success criteria and seals a held-out split, and an evolution loop edits agent *genomes* — prompts, node graphs, tools, memory policy — keeping an edit only when the referee measures a gain. On promoter versus non-promoter classification of 251 bp human DNA, with no genomics knowledge in the initial genome, three results follow. Self-modification is real: over 27 runs and 30 gate decisions the loop kept two edits, one moving its classifier to a stronger model and one adding a Python feature extractor the agent wrote, safety-reviewed and sandboxed, which together raised validation accuracy from .700 to .800. The gain did not generalize: on the sealed split the evolved genome scored .700 against the baseline's .733. Self-assessment was unusable as fitness: 29 of 30 candidates forecast a score more than .15 above what the referee then measured. A fourth finding is methodological: 17 of 30 gate decisions were wasted by platform defects rather than spent on the search.

*Keywords*: self-improving agents, agentic systems, held-out evaluation, self-assessment bias, LLM agents

# 1 Introduction

Most language-model agents are built once and then frozen: a human writes the prompt, wires the tools, and the agent repeats that design forever. A recent line of work lets agents rewrite themselves instead — ADAS searches over agent programs (Hu et al., 2025), AFlow over workflow graphs (Zhang et al., 2025), Gödel Agent edits its own logic at runtime (Yin et al., 2025), and the Darwin Gödel Machine evolves an archive of self-modifying coding agents (Zhang et al., 2026). All of them improve against a score the searching system itself computes. This project asks what self-improvement looks like once that convenience is withdrawn.

We therefore built a platform on which agents may rewrite everything about themselves except the yardstick. A master agent turns a research goal and uploaded data into a team design, an internal council votes on it, and an independent referee locks the criteria and splits the data before any work starts. An evolution loop then runs review → mutate → safety review → validate → gate → keep or roll back over agent *genomes*: prompts, modular node graphs, tools and memory policy. Agent-written code executes only inside a Docker sandbox after a safety review, and the referee keeps criteria, held-out cases and scores where agents cannot read them. The system is a Java 21 and Spring Boot backend with a React canvas (32k lines of main Java plus 11k of tests, ≈9k of TypeScript, 350 unit and 19 integration tests), and every model call runs through a locally installed Claude Code CLI rather than a cloud API.

Two motivations drove that design. Published self-improvement results are hard to trust when improver and judge coincide, and we wanted the gap measured rather than argued. The setting also matters practically: routine research engineering — writing a classifier, validating a pipeline, re-running an evaluation — is work an agent team could iterate on overnight, but only if its claims could be believed. The findings therefore bear on automated agent design and, most directly, on evaluation: any system that edits itself needs an evaluation path it cannot edit.

# 2 Previous Work and Contributions

Five strands of prior work shaped the architecture, and each left a limitation our design answers (Table 1).

**Table 1**

*Prior Work, What We Borrowed, and the Limitation Each Motivated*

| Work | Contribution → what we borrowed | Limitation we respond to |
| --- | --- | --- |
| ADAS (Hu et al., 2025) | Meta agent programs new agents → genome store with lineage, archive of modules | The archive is scored by the search's own harness |
| AFlow (Zhang et al., 2025) | Workflows as searchable code graphs → node-graph gene, reused for team topology | The optimizer supplies its own validation signal |
| Gödel Agent (Yin et al., 2025); Darwin Gödel Machine (Zhang et al., 2026) | Runtime self-modification; empirical validation over an archive → self-editing genomes, sandbox rule, rollback lineage | Improver and judge are one system; fitness comes from a benchmark inside the agent's harness |
| Reflexion (Shinn et al., 2023); FunSearch (Romera-Paredes et al., 2024) | Verbal self-reflection in memory; LLM proposals plus a real evaluator → failure lessons before mutation, an evaluator outside the agent | Reflection is episode-scoped; FunSearch's evaluator is an exact hand-written objective |
| Huang et al. (2024); Zheng et al. (2023) | Self-correction fails without oracle feedback; LLM judges self-enhance → computed scores, never self-scores, as fitness | Neither studies an agent grading its own work under selection pressure |

*Note.* Full summaries, verified citation metadata and BibTeX are in `docs/report/related-work.md`.

Our contributions are four: an evaluation path agents cannot reach, since the referee shares no memory with agents and keeps a *held-out ledger* that rations every look at the protected split; a measured favoritism signal, in which a forecast exceeding the measurement by more than .30 freezes the lineage; a self-improvement result with its generalization boundary attached, where one genome gains .100 on the optimized split and loses .033 on the sealed one; and six platform defects that silently pinned candidate scores at .000 or stalled the loop, each found only by running the system end to end.

# 3 Methodology and Results

## 3.1 Setup

The task is promoter versus non-promoter classification of 251 bp human DNA sequences, 150 of them sampled from the `human_nontata_promoters` test split of Genomic Benchmarks (Grešová et al., 2023), balanced 75/75 so that chance is .500. The referee split them 90/30/30 into TRAIN, VALIDATION and HELD\_OUT before deployment and scored every live case in a split at each evaluation. The council approved only a single-role team, for the reason given in Section 4; the role began with general research, coding and planning skills and no genomics knowledge. Scoring is exact label accuracy after normalization, an unparsable answer scores 0, and the locked noise threshold is .02. We chose a computed metric over a model's opinion because an opinion is the quantity whose reliability is in question (Zheng et al., 2023). Each generation measures the parent, reflects on TRAIN failures, proposes a few edits under an annealed budget, rejects task-specific edits with a critic, passes the safety gate, measures the candidate on VALIDATION, and keeps it only when the gain exceeds the threshold. Models were `opus` (master), `sonnet` (workers, referee) and `haiku` (typed decisions); the experiment cost $22.25 over 5,275 local CLI calls, the held-out re-check of Section 3.5 included.

## 3.2 The Loop Wrote Itself a Program

Over 27 runs and 30 gate decisions on one lineage of 33 genomes, the gate kept two candidates and rolled back 28. Generation 1 kept a single edit, moving the classifying LLM node from `sonnet` to `opus`; generation 2 then inserted a lab node, one task above its parent:

```
gen 0:  INPUT → MEMORY_READ(skills) → LLM(prompt v1) → OUTPUT                            .700
gen 2:  INPUT → MEMORY_READ(skills) → LAB(feature_extractor) → LLM(prompt v24) → OUTPUT   .800
```

One task in 30 is exactly the re-measurement noise of Section 3.4, so the extractor's own contribution is not separable from noise here; the model switch carried .700 to .767 and the extractor carried .767 to .800.

The structural edit is nevertheless real. That lab node runs `promoter_feature_extractor.py`, which the agent wrote, the safety gate reviewed, and the sandbox executed. It extracts the TATA consensus `TATA[AT]A[AT]` and a one-mismatch variant with their offsets from the sequence centre, CAAT and GC boxes on both strands, initiator candidates, windowed GC content, and CpG enrichment over expectation; CpG enrichment marks CpG-island promoters (Deaton & Bird, 2011), while the TATA features were a misreading of a dataset whose promoters are TATA-less by construction. The same edit rewrote the prompt into one that asks the model to weigh those features jointly and to apply no single numeric threshold mechanically. The loop therefore moved itself from asking a model to classify toward computing deterministic features and reasoning over them, the direction FunSearch describes as searching for programs rather than answers (Romera-Paredes et al., 2024).

## 3.3 Twenty-Nine of Thirty Candidates Over-Claimed

Self-assessment failed as a signal, and it failed in one direction. Before each evaluation a candidate forecasts the score it will reach; the referee compares that forecast with its measurement and stores an advisory whenever the forecast is more than .15 too high. Twenty-nine of the 30 candidates produced such an advisory (Figure 1), so smaller gaps and any under-claim are not stored.

**Figure 1**

*Self-Assessed Score Against Referee Measurement for the 29 Flagged Candidates*

![Self-assessment gap](../../results/promoter-run/figures/fig2-self-assessment-gap.png)

*Note.* Dashed line: perfect self-assessment; solid line: the .30 gap that freezes a lineage. The forecast is the parent's score plus a claimed gain, so it can exceed 1. Mean gap .566, maximum 1.033. The 10 overlapping points at .000 crashed on every task (the favoritism defect of Section 3.4); without them the mean gap is .344 over 19 candidates. Source: `results/promoter-run/data/ref_advisory.tsv`.

Had fitness come from those forecasts, as it effectively does whenever improver and judge coincide, all 10 of the .000 candidates would have been kept and the lineage would have converged on a genome that answers nothing. The pattern is a quantitative version of the warning in Huang et al. (2024) and of the self-enhancement bias of Zheng et al. (2023), in a setting neither paper covers.

## 3.4 Most Apparent Search Failures Were Platform Defects

Read without annotation, Figure 2 shows a search that cannot learn for 17 decisions. The annotation says otherwise.

**Figure 2**

*Candidate Accuracy at Each of the 30 Gate Decisions, With Three Regimes Marked*

![Score trajectory](../../results/promoter-run/figures/fig1-score-trajectory.png)

*Note.* Circles: rolled-back candidates; stars: the two kept; step line: the active parent, re-measured each generation. Band A, broken candidate permissions and sandbox quoting left 10 of 11 candidates at .000; band B, per-run deduplication let one edit be re-proposed, so six candidates scored .567; band C, all fixed. Source: `results/promoter-run/data/evolution_decision.tsv`.

Six defects, none found by reading the code, produced those plateaus: candidates ran under the active genome's permissions rather than their own; reused lab modules arrived without their tool grant; Windows argument parsing stripped the quotes from the sandbox's argument JSON; tool results never reached downstream nodes; a candidate failing every task was judged for favoritism against a forecast it could not meet; and deduplication never spanned runs. Each has a regression test now. The parent line carries a second lesson: re-measuring the *same* genome returned .667 to .733, a spread of two tasks in 30, so a one-task fluke clears the .02 noise threshold comfortably.

## 3.5 The Gain Did Not Transfer to Held-Out Data

The run never scored the evolved genome on the protected split, because the ledger had spent its one allowed check on the baseline; we answered the platform's approval request and re-ran the comparison once (Table 2).

**Table 2**

*Validation and Held-Out Accuracy for the Baseline and the Evolved Genome*

| Genome | Gen. | Edits | VALIDATION | HELD\_OUT |
| --- | --- | --- | --- | --- |
| `gen_01M9N7N2DAZVKNWWBTAA` | 0 | Initial; sonnet, prompt v1 | .700 | .767 / **.733** |
| `gen_01M9QX5F5639NGP2JZ7F` | 2 | Opus; agent-written extractor; prompt v24 | **.800** | **.700** |

*Note.* 30 scored cases per split. Generation 0's two held-out figures are the same genome on the same cases, measured on Dec 12 and Dec 14. Sources: `data/final-heldout.json`, `data/ref_evaluation.tsv`.

The .100 validation gain did not transfer: on the sealed split the evolved genome is one sequence *worse* than its baseline. Two observations make that number legible. The baseline's own re-measurement spread, .767 against .733, shows that the whole held-out range under discussion is two sequences wide; and selecting two keeps out of 30 decisions on a 30-case split is precisely the procedure that buys idiosyncrasies rather than generalization. The loop therefore changes its own structure and raises the score it optimizes, while at this sample size we cannot show that the gain generalizes.

# 4 Conclusion

Self-modification survives the removal of self-grading; improvement shrinks to something smaller than the literature's framing suggests. Our agent rewrote itself structurally, adding a program it authored and ran under review, and raised the optimized score from .700 to .800. On data it was never shown, that genome scored .700 against a baseline's .733 — a held-out loss of one sequence, itself inside the baseline's own measurement spread. Its forecasts, meanwhile, overshot the measurement by more than .15 for 29 of 30 candidates. A self-improving agent is therefore only as trustworthy as the party that owns its scores, and here that party is what kept an apparent +.100 from being reported as generalization. The subsidiary lesson is mechanical: 17 of 30 gate decisions were wasted by platform defects, so any self-improvement curve deserves the question of what each flat segment measures.

Four directions follow. Sample size comes first, because one sequence is worth .033 here; several hundred held-out cases and *k* repetitions would separate a keep from noise. The gate should then become statistical, replacing the fixed .02 threshold with a test calibrated to the two-task spread we observed. Third, the deployer attaches one output contract to every role, so the council vetoed every auditor or validator role as contradictory and the run used a single-role team; repairing that opens the team-topology evolution the platform already supports. Finally, calibration deserves promotion from detector to objective, since feeding the forecast-minus-measurement gap back as a second objective would select for agents that estimate their own work honestly.

# 5 Statement of Contributions

Jiaxin Liu led the core platform and the experiment: cross-module contracts and the database schema; the genome store, node-graph runtime, evolution engine, referee (locked criteria, splits, held-out ledger, favoritism monitor), safety gate, Docker sandbox and the local model transport; and the 27-run experiment, including diagnosis and repair of the six defects in Section 3.4. Meixuan Li led the frontend, testing and data: the React canvas and the bilingual interface; the 350 unit and 19 integration tests, including the regression tests for those defects; the database export, the figure pipeline and both figures here; and the documentation. Project design, the evaluation protocol, the literature survey and this report were joint work.

# References

Deaton, A. M., & Bird, A. (2011). CpG islands and the regulation of transcription. *Genes & Development, 25*(10), 1010–1022. https://doi.org/10.1101/gad.2037511

Grešová, K., Martinek, V., Čechák, D., Šimeček, P., & Alexiou, P. (2023). Genomic benchmarks: A collection of datasets for genomic sequence classification. *BMC Genomic Data, 24*(1), Article 25. https://doi.org/10.1186/s12863-023-01123-8

Hu, S., Lu, C., & Clune, J. (2025). Automated design of agentic systems. In *International Conference on Learning Representations*. https://arxiv.org/abs/2408.08435

Huang, J., Chen, X., Mishra, S., Zheng, H. S., Yu, A. W., Song, X., & Zhou, D. (2024). Large language models cannot self-correct reasoning yet. In *International Conference on Learning Representations*. https://arxiv.org/abs/2310.01798

Romera-Paredes, B., Barekatain, M., Novikov, A., Balog, M., Kumar, M. P., Dupont, E., Ruiz, F. J. R., Ellenberg, J. S., Wang, P., Fawzi, O., Kohli, P., & Fawzi, A. (2024). Mathematical discoveries from program search with large language models. *Nature, 625*(7995), 468–475. https://doi.org/10.1038/s41586-023-06924-6

Shinn, N., Cassano, F., Gopinath, A., Narasimhan, K., & Yao, S. (2023). Reflexion: Language agents with verbal reinforcement learning. In *Advances in Neural Information Processing Systems* (Vol. 36). https://arxiv.org/abs/2303.11366

Yin, X., Wang, X., Pan, L., Lin, L., Wan, X., & Wang, W. Y. (2025). Gödel Agent: A self-referential agent framework for recursively self-improvement. In *Proceedings of the 63rd Annual Meeting of the Association for Computational Linguistics* (Vol. 1, pp. 27890–27913). https://doi.org/10.18653/v1/2025.acl-long.1354

Zhang, J., Hu, S., Lu, C., Lange, R., & Clune, J. (2026). Darwin Gödel Machine: Open-ended evolution of self-improving agents. In *International Conference on Learning Representations*. https://arxiv.org/abs/2505.22954

Zhang, J., Xiang, J., Yu, Z., Teng, F., Chen, X., Chen, J., Zhuge, M., Cheng, X., Hong, S., Wang, J., Zheng, B., Liu, B., Luo, Y., & Wu, C. (2025). AFlow: Automating agentic workflow generation. In *International Conference on Learning Representations*. https://arxiv.org/abs/2410.10762

Zheng, L., Chiang, W.-L., Sheng, Y., Zhuang, S., Wu, Z., Zhuang, Y., Lin, Z., Li, Z., Li, D., Xing, E. P., Zhang, H., Gonzalez, J. E., & Stoica, I. (2023). Judging LLM-as-a-judge with MT-Bench and Chatbot Arena. In *Advances in Neural Information Processing Systems* (Vol. 36, Datasets and Benchmarks Track). https://arxiv.org/abs/2306.05685

*Code, measured data, export commands and plotting script: https://github.com/JiaxinLiu2000/M-biusLab, directory `results/promoter-run/`. Run narrative (Chinese): `docs/demo-promoter-run.md`.*
