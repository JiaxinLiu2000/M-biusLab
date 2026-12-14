// Evolution visuals: lineage tree, score ladder, Pareto plot, team-structure lane and held-out comparison card.
import { useMemo, useRef, useState } from 'react';
import { useMobius } from '../../core/data';
import { EmptyState } from '../../core/ui';
import { useT } from '../../core/i18n';
import type { CouncilDecision, FinalComparison, Lineage, TreeNode } from '../../core/data/types';
import { enumLabel, fmtDelta, fmtScore, totalScore, useDecisionFor } from './model';

const COL = 168;
const ROW = 64;
const isRolled = (n: TreeNode) => n.decision === 'ROLLBACK' || n.state === 'ROLLED_BACK';

/** Lineage tree: genomes by generation; kept solid, rolled back dashed, current ringed; drag one node onto another to compare. */
export function LineageTree({ lineage, currentId, selectedIds = [], onPick, onCompare }: {
  lineage: Lineage; currentId?: string | null; selectedIds?: string[]; onPick?: (id: string) => void; onCompare?: (a: string, b: string) => void;
}) {
  const t = useT();
  const drag = useRef<string | null>(null);
  const [over, setOver] = useState<string | null>(null);
  const { pos, w, h } = useMemo(() => {
    // kept children continue the parent's row; other branches open new rows below
    const pos = new Map<string, { x: number; y: number }>();
    const kids = new Map<string | null, TreeNode[]>();
    lineage.nodes.forEach((n) => kids.set(n.parentId ?? null, [...(kids.get(n.parentId ?? null) ?? []), n]));
    let rows = 0;
    const placed = new Set<string>();
    const place = (n: TreeNode, row: number) => {
      // a tree arriving with a repeated or self-referencing id must not take the layout (and the page) down
      if (placed.has(n.genomeId)) return;
      placed.add(n.genomeId);
      pos.set(n.genomeId, { x: 40 + n.generation * COL, y: 28 + row * ROW });
      const ch = [...(kids.get(n.genomeId) ?? [])].sort((a, b) => Number(isRolled(a)) - Number(isRolled(b)) || a.generation - b.generation);
      ch.forEach((c, i) => place(c, i === 0 ? row : ++rows));
    };
    const ids = new Set(lineage.nodes.map((n) => n.genomeId));
    lineage.nodes.filter((n) => !n.parentId || !ids.has(n.parentId)).forEach((r, i) => place(r, i === 0 ? 0 : ++rows));
    const maxGen = Math.max(0, ...lineage.nodes.map((n) => n.generation));
    return { pos, w: 80 + maxGen * COL + 60, h: 56 + rows * ROW + 20 };
  }, [lineage]);
  if (!lineage.nodes.length) return <EmptyState text={t('agent.tree.empty')} />;
  return (
    <figure className="sl-figure ag-tree" role="group" aria-label={t('agent.tree.aria', { objective: lineage.objectiveId })}>
      <svg width={w} height={h + 28}>
        {[...new Set(lineage.nodes.map((n) => n.generation))].map((g) => {
          const gx = lineage.nodes.filter((n) => n.generation === g).map((n) => pos.get(n.genomeId)!.x)[0];
          return (
            <g key={'ax' + g} className="ag-axis">
              <line x1={gx} x2={gx} y1={h + 4} y2={h + 9} />
              <text x={gx} y={h + 21} textAnchor="middle">g{g}</text>
            </g>
          );
        })}
        <line className="ag-ladder__axis" x1={8} x2={w - 8} y1={h + 4} y2={h + 4} />
        {lineage.nodes.map((n) => {
          const p = n.parentId ? pos.get(n.parentId) : null;
          const c = pos.get(n.genomeId)!;
          if (!p) return null;
          const mx = (p.x + c.x) / 2;
          return (
            <g key={'e' + n.genomeId} className={`ag-tree__edge ${n.decision === 'ROLLBACK' ? 'is-rolled' : ''}`}>
              <path d={`M${p.x + 8} ${p.y} H${mx} V${c.y} H${c.x - 8}`} />
              <text x={mx} y={c.y - 8} textAnchor="middle">{clip(n.editsSummary ?? '', 22)}<title>{n.editsSummary ?? ''}</title></text>
            </g>
          );
        })}
        {lineage.nodes.map((n) => {
          const c = pos.get(n.genomeId)!;
          const rolled = n.decision === 'ROLLBACK' || n.state === 'ROLLED_BACK';
          const cur = n.genomeId === currentId;
          return (
            <g key={n.genomeId} transform={`translate(${c.x} ${c.y})`} data-demo-id={`tree-node-${n.genomeId}`} tabIndex={0} role="button"
              aria-label={t(rolled ? 'agent.tree.nodeRolled' : 'agent.tree.node', { gen: n.generation, score: fmtScore(totalScore(n)) })}
              className={`ag-tree__node ${rolled ? 'is-rolled' : ''} ${cur ? 'is-current' : ''} ${selectedIds.includes(n.genomeId) ? 'is-picked' : ''} ${over === n.genomeId ? 'is-over' : ''}`}
              onClick={() => onPick?.(n.genomeId)} onKeyDown={(e) => e.key === 'Enter' && onPick?.(n.genomeId)}
              onPointerDown={() => { drag.current = n.genomeId; }}
              onPointerEnter={() => drag.current && drag.current !== n.genomeId && setOver(n.genomeId)}
              onPointerLeave={() => setOver(null)}
              onPointerUp={() => { if (drag.current && drag.current !== n.genomeId) onCompare?.(drag.current, n.genomeId); drag.current = null; setOver(null); }}>
              {cur && <circle r={13} className="ag-tree__ring" />}
              <circle r={8} />
              <text y={24} textAnchor="middle" className="mono">g{n.generation} · {fmtScore(totalScore(n))}</text>
            </g>
          );
        })}
      </svg>
      <figcaption className="sl-caption">{t('agent.tree.caption', { count: lineage.nodes.length })}</figcaption>
    </figure>
  );
}

/** Score ladder: validation score per generation, KEEP/ROLLBACK markers, noise band around the kept best, category tooltip. */
export function ScoreLadder({ lineage, noise, nTasks }: { lineage: Lineage; noise: number; nTasks?: number }) {
  const t = useT();
  const decisionFor = useDecisionFor();
  const [hover, setHover] = useState<TreeNode | null>(null);
  const W = 520, H = 220, P = 40;
  const nodes = [...lineage.nodes].sort((a, b) => a.generation - b.generation);
  if (nodes.length < 1) return <EmptyState text={t('agent.ladder.empty')} />;
  const vals = nodes.map((n) => totalScore(n) ?? 0);
  const lo = Math.max(0, Math.min(...vals) - 0.05), hi = Math.min(1, Math.max(...vals) + 0.05);
  const maxGen = Math.max(1, ...nodes.map((n) => n.generation));
  const x = (g: number) => P + (g / maxGen) * (W - P * 2);
  const y = (v: number) => H - P - ((v - lo) / (hi - lo || 1)) * (H - P * 2);
  const kept = nodes.filter((n) => n.decision !== 'ROLLBACK' && n.state !== 'ROLLED_BACK');
  const best = Math.max(...kept.map((n) => totalScore(n) ?? 0));
  const d = hover ? decisionFor(hover.genomeId) : undefined;
  return (
    <figure className="sl-figure ag-ladder" data-demo-id="evolution-ladder">
      <svg viewBox={`0 0 ${W} ${H}`} width="100%" role="img" aria-label={t('agent.ladder.aria')}>
        <rect className="ag-ladder__band" x={P} width={W - P * 2} y={y(best + noise)} height={Math.max(1, y(best - noise) - y(best + noise))} />
        <line className="ag-ladder__axis" x1={P} x2={W - P} y1={H - P} y2={H - P} />
        <line className="ag-ladder__axis" x1={P} x2={P} y1={P / 2} y2={H - P} />
        {[0, 0.25, 0.5, 0.75, 1].map((f) => lo + f * (hi - lo)).map((v) => (
          <g key={v} className="ag-axis"><line x1={P - 4} x2={P} y1={y(v)} y2={y(v)} /><text x={P - 7} y={y(v) + 3} textAnchor="end">{v.toFixed(2)}</text></g>
        ))}
        {nodes.map((n) => (
          <g key={'g' + n.genomeId} className="ag-axis"><line x1={x(n.generation)} x2={x(n.generation)} y1={H - P} y2={H - P + 4} /><text x={x(n.generation)} y={H - P + 15} textAnchor="middle">{n.generation}</text></g>
        ))}
        <text className="ag-axis__label" x={W - P} y={H - 6} textAnchor="end">{t('agent.ladder.xLabel')}</text>
        <text className="ag-axis__label" x={P} y={P / 2 - 6}>{t('agent.ladder.yLabel')}</text>
        <polyline className="ag-ladder__line" points={kept.map((n) => `${x(n.generation)},${y(totalScore(n) ?? 0)}`).join(' ')} />
        {nodes.map((n) => {
          const v = totalScore(n) ?? 0;
          const rolled = n.decision === 'ROLLBACK' || n.state === 'ROLLED_BACK';
          return (
            <g key={n.genomeId} transform={`translate(${x(n.generation)} ${y(v)})`} className={`ag-ladder__pt ${rolled ? 'is-rolled' : 'is-kept'}`}
              onPointerEnter={() => setHover(n)} onPointerLeave={() => setHover(null)} tabIndex={0} onFocus={() => setHover(n)} onBlur={() => setHover(null)}>
              {rolled ? <path d="M-4 -4L4 4M4 -4L-4 4" /> : <circle r={4} />}
              <circle r={10} className="ag-ladder__hit" />
            </g>
          );
        })}
      </svg>
      <figcaption className="sl-caption">{nTasks ? t('agent.ladder.captionN', { tasks: nTasks, noise: noise.toFixed(2) }) : t('agent.ladder.caption', { noise: noise.toFixed(2) })}</figcaption>
      <div className="ag-ladder__hover" aria-live="polite">
        {hover ? (
          <>
            <strong>{t('agent.ladder.hover', { gen: hover.generation, score: fmtScore(totalScore(hover)) })}</strong> {enumLabel('decision', hover.decision ?? 'baseline')} · {hover.editsSummary}
            {d && <CategoryDelta before={d.parentByCategory} after={d.candidateByCategory} />}
          </>
        ) : <span className="muted">{t('agent.ladder.hoverHint')}</span>}
      </div>
    </figure>
  );
}

/** Per-category before → after with signed deltas, as a journal table. */
export function CategoryDelta({ before, after, caption }: { before: Record<string, number>; after: Record<string, number>; caption?: string }) {
  const t = useT();
  const keys = [...new Set([...Object.keys(before), ...Object.keys(after)])];
  return (
    <table className="sl-table ag-cats">
      {caption && <caption className="sl-caption">{caption}</caption>}
      <thead><tr><th scope="col">{t('agent.cats.category')}</th><th scope="col" className="num">{t('agent.cats.before')}</th><th scope="col" className="num">{t('agent.cats.after')}</th><th scope="col" className="num">Δ</th></tr></thead>
      <tbody>
        {keys.map((k) => {
          const dv = (after[k] ?? 0) - (before[k] ?? 0);
          return (
            <tr key={k} className={dv < -0.005 ? 'is-down' : dv > 0.005 ? 'is-up' : ''}>
              <td>{k}</td><td className="num sl-num">{fmtScore(before[k])}</td><td className="num sl-num">{fmtScore(after[k])}</td><td className="num sl-num ag-cats__d">{fmtDelta(dv)}</td>
            </tr>
          );
        })}
      </tbody>
    </table>
  );
}

/** Pareto plot when nodes carry two objective scores (first two non-total keys). */
export function Pareto({ lineage }: { lineage: Lineage }) {
  const t = useT();
  const keys = [...new Set(lineage.nodes.flatMap((n) => Object.keys(n.scores)))].filter((k) => k !== 'total');
  if (keys.length < 2) return null;
  const [kx, ky] = keys.includes('accuracy') && keys.includes('cost') ? ['cost', 'accuracy'] : keys;
  const W = 280, H = 220, P = 36;
  const xs = lineage.nodes.map((n) => n.scores[kx] ?? 0), ys = lineage.nodes.map((n) => n.scores[ky] ?? 0);
  const sx = (v: number) => P + ((v - Math.min(...xs)) / (Math.max(...xs) - Math.min(...xs) || 1)) * (W - P * 2);
  const sy = (v: number) => H - P - ((v - Math.min(...ys)) / (Math.max(...ys) - Math.min(...ys) || 1)) * (H - P * 2);
  // front: no other point has lower x and higher y
  const front = lineage.nodes.filter((a) => !lineage.nodes.some((b) => b !== a && (b.scores[kx] ?? 0) <= (a.scores[kx] ?? 0) && (b.scores[ky] ?? 0) >= (a.scores[ky] ?? 0) && ((b.scores[kx] ?? 0) < (a.scores[kx] ?? 0) || (b.scores[ky] ?? 0) > (a.scores[ky] ?? 0))));
  const fpts = [...front].sort((a, b) => (a.scores[kx] ?? 0) - (b.scores[kx] ?? 0));
  return (
    <figure className="sl-figure ag-pareto">
      <svg viewBox={`0 0 ${W} ${H}`} width="100%" style={{ maxWidth: 360, maxHeight: 260 }} role="img" aria-label={t('agent.pareto.aria', { y: ky, x: kx })}>
        <line className="ag-ladder__axis" x1={P} x2={W - P} y1={H - P} y2={H - P} />
        <line className="ag-ladder__axis" x1={P} x2={P} y1={P} y2={H - P} />
        {[0, 0.5, 1].map((f) => (
          <g key={f} className="ag-axis">
            <line x1={P + f * (W - P * 2)} x2={P + f * (W - P * 2)} y1={H - P} y2={H - P + 4} />
            <text x={P + f * (W - P * 2)} y={H - P + 14} textAnchor="middle">{(Math.min(...xs) + f * (Math.max(...xs) - Math.min(...xs))).toFixed(2)}</text>
            <line x1={P - 4} x2={P} y1={H - P - f * (H - P * 2)} y2={H - P - f * (H - P * 2)} />
            <text x={P - 6} y={H - P - f * (H - P * 2) + 3} textAnchor="end">{(Math.min(...ys) + f * (Math.max(...ys) - Math.min(...ys))).toFixed(2)}</text>
          </g>
        ))}
        <text className="ag-axis__label" x={W - P} y={H - 4} textAnchor="end">{kx}{kx === 'cost' ? ' (USD)' : ''} →</text>
        <text className="ag-axis__label" x={P} y={P - 10}>{ky}</text>
        <polyline className="ag-ladder__line" points={fpts.map((n) => `${sx(n.scores[kx] ?? 0)},${sy(n.scores[ky] ?? 0)}`).join(' ')} />
        {lineage.nodes.map((n) => (
          <g key={n.genomeId} transform={`translate(${sx(n.scores[kx] ?? 0)} ${sy(n.scores[ky] ?? 0)})`} className={`ag-ladder__pt ${front.includes(n) ? 'is-kept' : 'is-rolled'}`}>
            <circle r={3.5} /><text x={6} y={-5} className="mono">g{n.generation}</text>
          </g>
        ))}
      </svg>
      <figcaption className="sl-caption">{t('agent.pareto.caption', { y: ky[0].toUpperCase() + ky.slice(1), x: kx, count: lineage.nodes.length, front: fpts.map((n) => 'g' + n.generation).join(', ') })}</figcaption>
    </figure>
  );
}

/** Team-structure evolution lane from council decisions whose kind starts with TEAM. */
export function TeamLane() {
  const t = useT();
  const council = useMobius((s) => s.council);
  const team = council.filter((c) => c.kind.startsWith('TEAM'));
  if (!team.length) return <EmptyState text={t('agent.team.empty')} />;
  return (
    <ol className="ag-lane">
      {team.map((c) => <TeamStep key={c.id} c={c} />)}
    </ol>
  );
}

/** One team-structure candidate with its outcome. */
function TeamStep({ c }: { c: CouncilDecision }) {
  const t = useT();
  const p = c.proposal as { summary?: string; score?: number };
  return (
    <li className={c.approved ? 'is-kept' : 'is-rolled'}>
      <span className="ag-lane__dot" />
      <span className="ag-lane__kind mono">{enumLabel('team', c.kind.replace('TEAM_', ''))}</span>
      <span>{p.summary ?? c.kind}</span>
      <span className="mono">{p.score !== undefined ? fmtScore(p.score) : ''}</span>
      <span className={c.approved ? 'ag-ok' : 'muted'}>{t(c.approved ? 'agent.team.adopted' : 'agent.team.rejected')}</span>
    </li>
  );
}

/** Held-out comparison: baseline vs current on the untouched test split. */
export function FinalCard({ f }: { f: FinalComparison }) {
  const t = useT();
  const d = f.currentHeldOut - f.baselineHeldOut;
  return (
    <section className="ag-final" data-demo-id="final-comparison">
      <h3>{t('agent.final.title')} {fmtScore(f.baselineHeldOut)} → {fmtScore(f.currentHeldOut)} <span className={d >= 0 ? 'ag-ok' : 'ag-alert'}>{fmtDelta(d)}</span> <span className="muted">{t('agent.final.checks', { count: f.heldOutChecks })}</span>{f.reusedAfterEvolution && <span className="ag-alert"> {t('agent.final.reused')}</span>}</h3>
      <p className="muted mono">{f.baselineGenomeId} → {f.currentGenomeId}</p>
      <CategoryDelta before={f.baselineByCategory} after={f.currentByCategory} />
    </section>
  );
}

/** Shortens a label to `max` characters at a word boundary, adding an ellipsis when cut. */
function clip(s: string, max: number): string {
  if (s.length <= max) return s;
  const cut = s.slice(0, max - 1);
  const sp = cut.lastIndexOf(' ');
  return (sp > max / 2 ? cut.slice(0, sp) : cut).replace(/[\s,;:.]+$/, '') + '…';
}
