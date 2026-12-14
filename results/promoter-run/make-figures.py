"""Build the two report figures from the promoter run's exported database rows."""
import csv
import os
import re
from datetime import datetime

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt

HERE = os.path.dirname(os.path.abspath(__file__))
DATA = os.path.join(HERE, "data")
FIGS = os.path.join(HERE, "figures")
GOAL = "prj_01M9N766ZYS7ZZX8YT3R"  # the promoter-classification project
NOISE = 0.02  # evolution gate: a gain below this counts as noise
GAP = 0.30  # referee favoritism threshold on (claimed - measured)

plt.rcParams.update({"font.size": 12, "figure.dpi": 220, "axes.grid": True,
                     "grid.alpha": 0.25, "axes.spines.top": False, "axes.spines.right": False})


def rows(name):
    """Read one exported TSV table."""
    with open(os.path.join(DATA, name), encoding="utf-8") as fh:
        return list(csv.DictReader(fh, delimiter="\t"))


def ts(value):
    """Parse a MySQL datetime(3) string."""
    return datetime.strptime(value, "%Y-%m-%d %H:%M:%S.%f")


def decisions():
    """Gate decisions for the promoter goal, oldest first."""
    out = [d for d in rows("evolution_decision.tsv") if d["goal_id"] == GOAL]
    out.sort(key=lambda d: ts(d["created_at"]))
    return out


def advisories():
    """Referee favoritism advisories with their claimed/measured pair."""
    pattern = re.compile(r"claimed ([0-9.]+), referee measured ([0-9.]+)")
    out = []
    for a in rows("ref_advisory.tsv"):
        if a["goal_id"] != GOAL:
            continue
        m = pattern.search(a["message"])
        if m:
            out.append({"severity": a["severity"], "claimed": float(m.group(1)),
                        "measured": float(m.group(2)), "at": ts(a["advised_at"])})
    out.sort(key=lambda a: a["at"])
    return out


def figure_one(dec):
    """Candidate score per gate decision, with the active parent drawn as a step line."""
    xs = list(range(1, len(dec) + 1))
    cand = [float(d["candidate_score"]) for d in dec]
    parent = [float(d["parent_score"]) for d in dec]
    kept = [i for i, d in enumerate(dec) if d["decision"] == "KEEP"]

    fig, ax = plt.subplots(figsize=(8.0, 3.4))
    fig.subplots_adjust(left=0.10, right=0.985, top=0.99, bottom=0.27)
    # Regime bands: platform defects -> no cross-run memory -> both fixed.
    bands = [(0.5, 11.5, "#fdecec", "A. platform defects\n10 of 11 score 0.000"),
             (11.5, 17.5, "#fff6e0", "B. no cross-run memory\nsame edit, 0.567 x6"),
             (17.5, len(dec) + 0.5, "#eaf5ee", "C. all fixed\nscores diverge, 2 KEEP")]
    for lo, hi, colour, text in bands:
        ax.axvspan(lo, hi, color=colour, zorder=0)
        ax.text((lo + hi) / 2, 1.06, text, ha="center", va="bottom", fontsize=10.5, color="#444")

    ax.step(xs, parent, where="mid", color="#6b7280", lw=1.6, zorder=2,
            label="Active parent genome (re-measured)")
    ax.plot(xs, cand, color="#b9bec6", lw=1.0, zorder=1)
    rolled = [(x, c) for x, c, d in zip(xs, cand, dec) if d["decision"] != "KEEP"]
    ax.scatter(*zip(*rolled), s=38, color="#3b62ff", marker="o", zorder=3,
               label="Candidate, ROLLBACK (n=%d)" % len(rolled))
    ax.scatter([xs[i] for i in kept], [cand[i] for i in kept], s=120, color="#0a8f4e",
               marker="*", zorder=4, label="Candidate, KEEP (n=%d)" % len(kept))
    for i, dx in zip(kept, (-20, -4)):
        ax.annotate("%.3f" % cand[i], (xs[i], cand[i]), textcoords="offset points",
                    xytext=(dx, 5), ha="center", fontsize=10.5, color="#0a8f4e")

    ax.set_xlabel("Gate decision (chronological; 27 evolution runs over one lineage)", labelpad=2)
    ax.set_ylabel("Exact-label accuracy\n(VALIDATION, 30 tasks)", labelpad=2)
    ax.set_ylim(-0.05, 1.34)
    ax.set_xlim(0.5, len(dec) + 0.5)
    ax.set_yticks([0, 0.2, 0.4, 0.6, 0.8, 1.0])
    ax.legend(loc="upper center", bbox_to_anchor=(0.5, -0.155), ncol=3, fontsize=9.5, frameon=False,
              handletextpad=0.4, columnspacing=1.1)
    fig.savefig(os.path.join(FIGS, "fig1-score-trajectory.png"))
    plt.close(fig)
    return len(rolled), len(kept)


def figure_two(adv):
    """Self-assessed score against the referee's measurement for every flagged candidate."""
    fig, ax = plt.subplots(figsize=(4.4, 4.0))
    ax.plot([0, 1.05], [0, 1.05], color="#6b7280", lw=1.0, ls="--", zorder=1,
            label="Perfect self-assessment (y = x)")
    ax.plot([GAP, 1.05], [0, 1.05 - GAP], color="#d14343", lw=1.0, zorder=1,
            label="Favoritism threshold (gap = %.1f)" % GAP)
    for sev, colour, marker in (("CRITICAL", "#d14343", "o"), ("WARN", "#e0a106", "^")):
        pts = [(a["claimed"], a["measured"]) for a in adv if a["severity"] == sev]
        if pts:
            ax.scatter([c for c, _ in pts], [m for _, m in pts], s=40, color=colour, marker=marker,
                       alpha=0.55, edgecolors="white", linewidths=0.4, zorder=3,
                       label="%s (n=%d)" % (sev, len(pts)))
    ax.set_xlabel("Score claimed by the candidate")
    ax.set_ylabel("Score measured by the referee")
    ax.set_xlim(0, 1.1)
    ax.set_ylim(-0.04, 1.1)
    ax.set_aspect("equal")
    ax.legend(loc="upper left", fontsize=9.5, framealpha=0.92)
    fig.tight_layout()
    fig.savefig(os.path.join(FIGS, "fig2-self-assessment-gap.png"), bbox_inches="tight")
    plt.close(fig)
    gaps = [a["claimed"] - a["measured"] for a in adv]
    zero = sum(1 for a in adv if a["measured"] == 0.0)
    return len(adv), sum(gaps) / len(gaps), max(gaps), zero


def main():
    """Write both figures and print the numbers the report quotes."""
    os.makedirs(FIGS, exist_ok=True)
    dec, adv = decisions(), advisories()
    rolled, kept = figure_one(dec)
    n, mean_gap, max_gap, zero = figure_two(adv)
    parents = sorted({float(d["parent_score"]) for d in dec})
    print("decisions=%d rollback=%d keep=%d" % (len(dec), rolled, kept))
    print("advisories=%d mean_gap=%.3f max_gap=%.3f measured_zero=%d" % (n, mean_gap, max_gap, zero))
    print("baseline=%.4f best=%.4f parent_remeasure_range=%s"
          % (float(dec[0]["parent_score"]), max(float(d["candidate_score"]) for d in dec), parents))


if __name__ == "__main__":
    main()
