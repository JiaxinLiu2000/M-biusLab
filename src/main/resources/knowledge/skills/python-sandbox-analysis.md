---
id: skill.python-sandbox-analysis
title: "Python sandbox analysis without numpy"
kind: SKILL
tags: [python, analysis, baselines]
skillId: skill.python-sandbox-analysis
name: "Python sandbox analysis without numpy"
summary: "Do feature extraction and quick baselines in pure standard-library Python inside the sandbox."
whenToUse: "Use when analysing data with the python-runner tool."
---

# Python sandbox analysis without numpy

Constraints: no network, no numpy assumed, 120 s, 512 MB ([[platform.lab-tools-and-python-sandbox]]).
## Steps
1. Load: json/csv modules; stream large files line by line.
2. Inspect: counts, missing values, class balance (collections.Counter), min/max/mean (statistics).
3. Features: lengths, token counts, character n-gram counts, simple ratios; dicts as sparse vectors.
4. Baselines: majority class; nearest centroid (mean vector per class, cosine/euclidean); k-NN on small data; threshold on one feature.
5. Evaluate on validation with balanced accuracy ([[skill.statistics-and-evaluation-hygiene]]).
6. Output: print one JSON object (metrics, counts, notes) to stdout.
Snippet: cosine(a,b) = sum(a[k]*b.get(k,0) for k in a) / (norm(a)*norm(b)).
Use random.seed(0). See [[skill.robust-code-and-debugging]].
