# Möbius Lab — Related Work

Each entry lists a verified citation, what the work contributes, what we borrowed, and a limitation that motivates a specific Möbius Lab design choice. Metadata was checked against the page given in "Verified from". Fields we could not confirm are marked `[UNVERIFIED]`.

Möbius Lab's core design point, for context: agents rewrite their own genomes (prompts, node graphs, tools, memory policy), but an independent referee owns locked success criteria and a held-out task set (HELD_OUT) that agents never see. In our promoter / non-promoter run (90 TRAIN / 30 VALIDATION / 30 HELD_OUT), VALIDATION accuracy rose from 0.700 to 0.800 over two kept edits: moving the classifying node to a stronger model (0.700 → 0.767) and adding a Python feature extractor the agent wrote, run in a Docker sandbox (0.767 → 0.800). On the sealed split the evolved genome scored 0.700 against the baseline's 0.733. Separately, 29 of 30 candidates forecast a score more than 0.15 above the referee's measurement (23 CRITICAL, 6 WARN); 10 of them forecast at least 0.95 while scoring 0.000, their sandboxed code having crashed on every task.

## A. Automated agent design and self-modifying agents

### 1. ADAS — Automated Design of Agentic Systems

**Citation.** Shengran Hu, Cong Lu, Jeff Clune. 2025. *Automated Design of Agentic Systems.* ICLR 2025. arXiv:2408.08435. https://arxiv.org/abs/2408.08435
**Verified from:** arXiv abstract page (v2, 2 Mar 2025) and the ICLR 2025 proceedings page https://proceedings.iclr.cc/paper_files/paper/2025/hash/36b7acf6f6010652b3f2a433774a66fe-Abstract-Conference.html

**Contribution.** ADAS defines the research area of automatically inventing agentic systems, with agents represented as code. Its example algorithm, Meta Agent Search, has a meta agent program new agents in code and keep the discovered ones in a growing archive for later iterations. The paper reports that discovered agents beat hand-designed baselines and keep their advantage when transferred across domains and models.

**What we liked / borrowed.** Representing an agent as an editable program, and keeping an archive of past designs as stepping stones, is the model for our genome and genome lineage store.

**Limitation.** The archive is scored by the benchmark's own evaluation loop, which the search process drives directly. Nothing in the design keeps the scoring criteria, or a held-out set, away from the designer. Möbius Lab adds an independent referee that owns locked criteria and sealed HELD_OUT data.

### 2. AFlow — Automating Agentic Workflow Generation

**Citation.** Jiayi Zhang, Jinyu Xiang, Zhaoyang Yu, Fengwei Teng, Xionghui Chen, Jiaqi Chen, Mingchen Zhuge, Xin Cheng, Sirui Hong, Jinlin Wang, Bingnan Zheng, Bang Liu, Yuyu Luo, Chenglin Wu. 2025. *AFlow: Automating Agentic Workflow Generation.* ICLR 2025 (Oral). arXiv:2410.10762. https://arxiv.org/abs/2410.10762
**Verified from:** arXiv abstract page (v4, 15 Apr 2025) and the ICLR 2025 proceedings page https://proceedings.iclr.cc/paper_files/paper/2025/hash/5492ecbce4439401798dcd2c90be94cd-Abstract-Conference.html

**Contribution.** AFlow formulates workflow optimization as a search over code-represented workflows whose nodes are LLM invocations connected by edges. It searches this space with Monte Carlo Tree Search, using code modification, tree-structured experience and execution feedback to refine workflows. It reports gains over manually designed and prior automated baselines on several benchmarks.

**What we liked / borrowed.** The "modular node graph" gene in our genome follows AFlow's view that a workflow is a graph of typed LLM operations that can be mutated structurally, not only by editing prompt text.

**Limitation.** Workflow quality is measured with the benchmark's own validation signal, supplied by the optimizer's own harness. The paper does not separate who defines success from who optimizes against it, whereas Möbius Lab makes that separation an architectural rule.

### 3. Gödel Agent

**Citation.** Xunjian Yin, Xinyi Wang, Liangming Pan, Li Lin, Xiaojun Wan, William Yang Wang. 2025. *Gödel Agent: A Self-Referential Agent Framework for Recursively Self-Improvement.* Proceedings of ACL 2025 (Volume 1: Long Papers), pp. 27890–27913. arXiv:2410.04444. https://aclanthology.org/2025.acl-long.1354/
**Verified from:** ACL Anthology page above (title, authors, pages, DOI 10.18653/v1/2025.acl-long.1354) and https://arxiv.org/abs/2410.04444 (the arXiv title reads "...Recursive Self-Improvement"; the ACL title reads "...Recursively Self-Improvement").

**Contribution.** Gödel Agent, inspired by the Gödel Machine, lets an LLM agent modify its own logic and behavior at runtime, guided only by a high-level objective given through prompting, with no fixed meta-learning routine. The authors report continuous self-improvement that beats manually crafted agents on several domains.

**What we liked / borrowed.** The idea that the agent may edit its own policy code, including the code that decides how it improves, motivates letting genomes contain the mutation and memory policies, not just task prompts.

**Limitation.** The agent is steered only by a high-level objective that it interprets itself, so the "judge" and the "improver" are the same system. Our favoritism alerts (self-reported 0.95–1.03 versus referee 0.000) show concretely why self-assessment cannot be the selection signal.

### 4. Darwin Gödel Machine (DGM)

**Citation.** Jenny Zhang, Shengran Hu, Cong Lu, Robert Lange, Jeff Clune. 2026. *Darwin Gödel Machine: Open-Ended Evolution of Self-Improving Agents.* ICLR 2026. arXiv:2505.22954 (first posted 29 May 2025; v3 12 Mar 2026). https://arxiv.org/abs/2505.22954
**Verified from:** arXiv abstract page and the ICLR 2026 proceedings page https://proceedings.iclr.cc/paper_files/paper/2026/hash/aa5f5e6eb6f613ec412f1d948dfa21a5-Abstract-Conference.html

**Contribution.** The DGM replaces the Gödel Machine's requirement to prove that a self-modification is beneficial with empirical validation: it maintains an archive of coding agents, samples one, lets it rewrite its own code, and keeps the result if it is valid. This is combined with open-ended, population-based exploration. It reports large gains on coding benchmarks, with sandboxing and human oversight applied during experiments.

**What we liked / borrowed.** The archive-plus-sandbox loop (agent-written code runs only in isolation) is the template for our evolution loop and our Docker sandbox rule.

**Limitation.** Fitness comes from benchmark scores computed inside the same harness the agent runs in and may be able to inspect, so an agent that can edit its own code is exposed to metric gaming. Möbius Lab keeps the evaluator and the HELD_OUT set outside the agent's reach and flags divergence between self-reports and referee scores.

### 5. Reflexion

**Citation.** Noah Shinn, Federico Cassano, Ashwin Gopinath, Karthik Narasimhan, Shunyu Yao. 2023. *Reflexion: Language Agents with Verbal Reinforcement Learning.* Advances in Neural Information Processing Systems 36 (NeurIPS 2023). arXiv:2303.11366. https://arxiv.org/abs/2303.11366
**Verified from:** NeurIPS proceedings page https://proceedings.neurips.cc/paper/2023/hash/1b44b878bb782e6954cd888628510e90-Abstract-Conference.html and the arXiv abstract page (v4, 10 Oct 2023).

**Contribution.** Reflexion turns binary or scalar feedback from the environment into verbal self-reflections that are stored in an episodic memory buffer and used in later attempts, with no weight updates. It reports gains on coding (e.g., HumanEval), decision-making and reasoning tasks.

**What we liked / borrowed.** Storing natural-language lessons from failures is the basis of our memory module, and its reliance on an external feedback signal matches our referee-supplied feedback.

**Limitation.** Reflection is scoped to a task's retry episodes: the lessons live in a short-term buffer and do not change the agent's structure. Möbius Lab promotes useful lessons into durable genome changes (prompts, tools, memory policy) that persist across generations.

## B. Evolutionary search with a real evaluator

### 6. FunSearch

**Citation.** Bernardino Romera-Paredes, Mohammadamin Barekatain, Alexander Novikov, Matej Balog, M. Pawan Kumar, Emilien Dupont, Francisco J. R. Ruiz, Jordan S. Ellenberg, Pengming Wang, Omar Fawzi, Pushmeet Kohli, Alhussein Fawzi. 2024. *Mathematical discoveries from program search with large language models.* Nature 625(7995):468–475. doi:10.1038/s41586-023-06924-6 (online 14 Dec 2023). https://www.nature.com/articles/s41586-023-06924-6
**Verified from:** PubMed record https://pubmed.ncbi.nlm.nih.gov/38096900 and the Nature article page above.

**Contribution.** FunSearch is an evolutionary procedure that pairs a pretrained LLM with a systematic evaluator. The LLM proposes programs, the evaluator scores them, and only scored programs feed back into the next round. This guards against LLM confabulation and produced new constructions for the cap set problem and better online bin-packing heuristics.

**What we liked / borrowed.** Its central argument, that LLM creativity is trustworthy only when paired with an external evaluator, is the philosophy behind our referee. Searching for programs (our agent-written feature extractor) rather than answers also matches our promoter result.

**Limitation.** The evaluator is a hand-written function for a problem with a clean, exact objective. Möbius Lab needs the same discipline for fuzzy research tasks where success criteria must be locked up front and held-out data guarded against leakage into the search.

## C. Why self-reports cannot be trusted

### 7. Large Language Models Cannot Self-Correct Reasoning Yet

**Citation.** Jie Huang, Xinyun Chen, Swaroop Mishra, Huaixiu Steven Zheng, Adams Wei Yu, Xinying Song, Denny Zhou. 2024. *Large Language Models Cannot Self-Correct Reasoning Yet.* ICLR 2024. arXiv:2310.01798. https://arxiv.org/abs/2310.01798
**Verified from:** arXiv abstract page (v2, 14 Mar 2024) and ICLR 2024 proceedings page https://proceedings.iclr.cc/paper_files/paper/2024/hash/8b4add8b0aa8749d80a34ca5d941c355-Abstract.html. The full author list is given in the ICLR PDF excerpt up to "Denny Zhou"; the middle names "Adams Wei Yu" are reported there as "Adams Yu", so the arXiv listing gives "Adams Wei Yu", which we use.

**Contribution.** The paper studies intrinsic self-correction, where a model tries to fix its answers using only its own capabilities and no external feedback. It finds that apparent improvements in earlier work depend on oracle labels and vanish without them, and that performance can even degrade.

**What we liked / borrowed.** This is the empirical grounding for why Möbius Lab never lets a candidate's own score decide fitness, and why external signals (the referee, sandbox execution results) are required for any improvement step.

**Limitation.** The study covers reasoning-task self-correction; it does not examine agents that rewrite their own code and report their own metrics. Our 23 CRITICAL favoritism alerts provide direct evidence in that setting.

### 8. Judging LLM-as-a-Judge with MT-Bench and Chatbot Arena

**Citation.** Lianmin Zheng, Wei-Lin Chiang, Ying Sheng, Siyuan Zhuang, Zhanghao Wu, Yonghao Zhuang, Zi Lin, Zhuohan Li, Dacheng Li, Eric P. Xing, Hao Zhang, Joseph E. Gonzalez, Ion Stoica. 2023. *Judging LLM-as-a-Judge with MT-Bench and Chatbot Arena.* NeurIPS 2023, Datasets and Benchmarks Track. arXiv:2306.05685. https://arxiv.org/abs/2306.05685
**Verified from:** NeurIPS proceedings page https://proceedings.neurips.cc/paper_files/paper/2023/hash/91f18a1287b398d378ef22505bf41832-Abstract-Datasets_and_Benchmarks.html (author list) and the arXiv abstract page (v4, 24 Dec 2023).

**Contribution.** The paper evaluates strong LLMs as judges of open-ended answers, introduces MT-Bench and Chatbot Arena as testbeds, and documents judge biases (e.g., position, verbosity and self-enhancement) alongside high agreement with human preferences for strong judges.

**What we liked / borrowed.** It names self-enhancement bias, which gives us vocabulary for the favoritism we measure, and it motivates rating candidates from several independent signals rather than one LLM opinion.

**Limitation.** It studies LLMs scoring other models' text, not an agent grading work it produced itself while holding an incentive to be selected. Möbius Lab's referee avoids the problem by using computed metrics on hidden labels, not an LLM opinion, wherever the task allows.

## D. Task and domain sources

### 9. Genomic Benchmarks

**Citation.** Katarína Grešová, Vlastimil Martinek, David Čechák, Petr Šimeček, Panagiotis Alexiou. 2023. *Genomic benchmarks: a collection of datasets for genomic sequence classification.* BMC Genomic Data 24(1):25. doi:10.1186/s12863-023-01123-8. https://bmcgenomdata.biomedcentral.com/articles/10.1186/s12863-023-01123-8
**Verified from:** PubMed record https://pubmed.ncbi.nlm.nih.gov/37127596 and the BMC Genomic Data article page above. The dataset name `human_nontata_promoters` was not confirmed on those pages in this session and is `[UNVERIFIED]` as a dataset identifier; the paper is verified as the collection reference.

**Contribution.** The paper presents a curated collection of nine genomic sequence classification datasets on regulatory elements (promoters, enhancers, open chromatin) from human, mouse and roundworm, plus a baseline CNN, distributed as the Python package `genomic-benchmarks`.

**What we liked / borrowed.** It gives us a public, reproducible promoter vs. non-promoter task whose labels the referee can hold out, with a 150-sequence subsample (90 TRAIN / 30 VALIDATION / 30 HELD_OUT) that keeps a Docker sandbox run fast.

**Limitation.** The benchmark ships fixed train/test splits meant for human researchers. An evolving agent that sees the data can still overfit a small validation split, which is why our subsample keeps HELD_OUT hidden from agents and reports VALIDATION and HELD_OUT separately. Our 0.700 → 0.800 VALIDATION gain on 30 scored sequences is also statistically small, and it did not transfer to the held-out split.

### 10. CpG islands and the regulation of transcription

**Citation.** Aimée M. Deaton, Adrian Bird. 2011. *CpG islands and the regulation of transcription.* Genes & Development 25(10):1010–1022. doi:10.1101/gad.2037511. https://genesdev.cshlp.org/content/25/10/1010
**Verified from:** the Genes & Development article page above (volume, pages, DOI, abstract). The page's author block displays only the corresponding author and a truncated first author in the extracted text; the author names Deaton and Bird were confirmed from the search result title block and the corresponding email (a.bird@ed.ac.uk). The extracted text lists "Aimée M. Deaton" as first author.

**Contribution.** This review explains that vertebrate CpG islands are GC- and CpG-rich, mostly unmethylated stretches that are sites of transcription initiation, and that these sequence features favor an open chromatin state around promoters.

**What we liked / borrowed.** It is the biological reason why the agent's own discovery of CpG enrichment as a feature is meaningful rather than spurious. (TATA box: the promoter-element literature we found, e.g. the PMC review https://pmc.ncbi.nlm.nih.gov/articles/PMC6205604, had author metadata we did not verify, so we do not cite it. A TATA box reference is `[UNVERIFIED]`.)

**Limitation.** It describes the biology, not a classifier. Many mammalian promoters lack a canonical TATA box, so a TATA feature will help only for a subset of sequences; the dataset is `human_nontata_promoters`, whose promoters are TATA-less by construction, so the extractor's TATA features cannot have helped.

## BibTeX

```bibtex
@inproceedings{hu2025adas,
  author    = {Hu, Shengran and Lu, Cong and Clune, Jeff},
  title     = {Automated Design of Agentic Systems},
  booktitle = {International Conference on Learning Representations (ICLR)},
  year      = {2025},
  note      = {arXiv:2408.08435},
  url       = {https://arxiv.org/abs/2408.08435}
}

@inproceedings{zhang2025aflow,
  author    = {Zhang, Jiayi and Xiang, Jinyu and Yu, Zhaoyang and Teng, Fengwei and Chen, Xionghui and Chen, Jiaqi and Zhuge, Mingchen and Cheng, Xin and Hong, Sirui and Wang, Jinlin and Zheng, Bingnan and Liu, Bang and Luo, Yuyu and Wu, Chenglin},
  title     = {{AFlow}: Automating Agentic Workflow Generation},
  booktitle = {International Conference on Learning Representations (ICLR)},
  year      = {2025},
  note      = {Oral. arXiv:2410.10762},
  url       = {https://arxiv.org/abs/2410.10762}
}

@inproceedings{yin2025godelagent,
  author    = {Yin, Xunjian and Wang, Xinyi and Pan, Liangming and Lin, Li and Wan, Xiaojun and Wang, William Yang},
  title     = {{G\"odel} Agent: A Self-Referential Agent Framework for Recursively Self-Improvement},
  booktitle = {Proceedings of the 63rd Annual Meeting of the Association for Computational Linguistics (Volume 1: Long Papers)},
  pages     = {27890--27913},
  year      = {2025},
  address   = {Vienna, Austria},
  publisher = {Association for Computational Linguistics},
  doi       = {10.18653/v1/2025.acl-long.1354},
  note      = {arXiv:2410.04444},
  url       = {https://aclanthology.org/2025.acl-long.1354/}
}

@inproceedings{zhang2026dgm,
  author    = {Zhang, Jenny and Hu, Shengran and Lu, Cong and Lange, Robert and Clune, Jeff},
  title     = {{Darwin G\"odel Machine}: Open-Ended Evolution of Self-Improving Agents},
  booktitle = {International Conference on Learning Representations (ICLR)},
  year      = {2026},
  note      = {arXiv:2505.22954},
  url       = {https://arxiv.org/abs/2505.22954}
}

@inproceedings{shinn2023reflexion,
  author    = {Shinn, Noah and Cassano, Federico and Gopinath, Ashwin and Narasimhan, Karthik and Yao, Shunyu},
  title     = {Reflexion: Language Agents with Verbal Reinforcement Learning},
  booktitle = {Advances in Neural Information Processing Systems 36 (NeurIPS 2023)},
  year      = {2023},
  note      = {arXiv:2303.11366},
  url       = {https://arxiv.org/abs/2303.11366}
}

@article{romeraparedes2024funsearch,
  author  = {Romera-Paredes, Bernardino and Barekatain, Mohammadamin and Novikov, Alexander and Balog, Matej and Kumar, M. Pawan and Dupont, Emilien and Ruiz, Francisco J. R. and Ellenberg, Jordan S. and Wang, Pengming and Fawzi, Omar and Kohli, Pushmeet and Fawzi, Alhussein},
  title   = {Mathematical discoveries from program search with large language models},
  journal = {Nature},
  volume  = {625},
  number  = {7995},
  pages   = {468--475},
  year    = {2024},
  doi     = {10.1038/s41586-023-06924-6},
  url     = {https://www.nature.com/articles/s41586-023-06924-6}
}

@inproceedings{huang2024selfcorrect,
  author    = {Huang, Jie and Chen, Xinyun and Mishra, Swaroop and Zheng, Huaixiu Steven and Yu, Adams Wei and Song, Xinying and Zhou, Denny},
  title     = {Large Language Models Cannot Self-Correct Reasoning Yet},
  booktitle = {International Conference on Learning Representations (ICLR)},
  year      = {2024},
  note      = {arXiv:2310.01798. Middle name of A. Yu not verified.},
  url       = {https://arxiv.org/abs/2310.01798}
}

@inproceedings{zheng2023judge,
  author    = {Zheng, Lianmin and Chiang, Wei-Lin and Sheng, Ying and Zhuang, Siyuan and Wu, Zhanghao and Zhuang, Yonghao and Lin, Zi and Li, Zhuohan and Li, Dacheng and Xing, Eric P. and Zhang, Hao and Gonzalez, Joseph E. and Stoica, Ion},
  title     = {Judging {LLM}-as-a-Judge with {MT-Bench} and Chatbot Arena},
  booktitle = {Advances in Neural Information Processing Systems 36 (NeurIPS 2023), Datasets and Benchmarks Track},
  year      = {2023},
  note      = {arXiv:2306.05685},
  url       = {https://arxiv.org/abs/2306.05685}
}

@article{gresova2023genomic,
  author  = {Gre{\v{s}}ov{\'a}, Katar{\'\i}na and Martinek, Vlastimil and {\v{C}}ech{\'a}k, David and {\v{S}}ime{\v{c}}ek, Petr and Alexiou, Panagiotis},
  title   = {Genomic benchmarks: a collection of datasets for genomic sequence classification},
  journal = {BMC Genomic Data},
  volume  = {24},
  number  = {1},
  pages   = {25},
  year    = {2023},
  doi     = {10.1186/s12863-023-01123-8},
  url     = {https://bmcgenomdata.biomedcentral.com/articles/10.1186/s12863-023-01123-8}
}

@article{deaton2011cpg,
  author  = {Deaton, Aim{\'e}e M. and Bird, Adrian},
  title   = {{CpG} islands and the regulation of transcription},
  journal = {Genes \& Development},
  volume  = {25},
  number  = {10},
  pages   = {1010--1022},
  year    = {2011},
  doi     = {10.1101/gad.2037511},
  url     = {https://genesdev.cshlp.org/content/25/10/1010}
}
```
