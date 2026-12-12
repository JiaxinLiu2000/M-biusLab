// Agent workspace bodies: node detail, versions compare, council, memory and permissions.
import { useMemo } from 'react';
import { useMobius } from '../../core/data';
import { Badge, EmptyState, Sparkline } from '../../core/ui';
import type { AgentDetail, CouncilDecision, Genome, NodeGene } from '../../core/data/types';
import { useT } from '../../core/i18n';
import { CategoryDelta } from './Evolution';
import { KindGlyph, Workflow } from './Workflow';
import { describeChange, diffGenomes, enumLabel, fmtDelta, fmtScore, fmtVal, geneHistory, promptOf, totalScore, useDecisionFor, useLineages, useTreeIndex } from './model';

/** Detail of one workflow node: module, prompt segments, model, stats and the gene's evolution history. */
export function NodeDetail({ agentId, gene, genomes, series, onClose }: {
  agentId: string; gene: NodeGene; genomes: Genome[]; series: number[]; onClose: () => void;
}) {
  const t = useT();
  const detail = useMobius((s) => s.agentDetails[agentId]);
  const tree = useTreeIndex(useLineages(agentId));
  const stat = detail?.nodeStats.find((s) => s.geneId === gene.geneId);
  const prompt = promptOf(gene);
  const model = (gene.config.model as string | undefined) ?? detail?.genome?.models.perNode[gene.geneId] ?? (gene.kind === 'LLM' ? detail?.genome?.models.chatModel : gene.kind === 'DECISION' ? detail?.genome?.models.decisionModel : undefined);
  const history = geneHistory(genomes, gene.geneId, (id) => totalScore(tree.get(id)));
  const config = Object.entries(gene.config).filter(([k]) => k !== 'prompt' && k !== 'model');
  return (
    <aside className="ag-detail" aria-label={t('agent.node.aria', { id: gene.geneId })} data-demo-id="node-detail">
      <header className="ag-detail__head">
        <KindGlyph kind={gene.kind} size={22} />
        <div><p className="sl-kicker">{t('agent.node.kicker')}</p><h3 className="sl-serif">{gene.geneId}</h3><p><span className="sl-plate">{gene.moduleId} v{gene.moduleVersion}</span> <span className="sl-plate">{enumLabel('nodekind', gene.kind)}</span></p></div>
        <button type="button" className="ui-btn ui-btn--ghost" onClick={onClose} aria-label={t('agent.node.closeAria')}>{t('agent.node.close')}</button>
      </header>
      <table className="sl-table ag-config">
        <caption className="sl-caption">{t('agent.node.tableCaption', { id: gene.geneId })}</caption>
        <thead><tr><th scope="col">{t('agent.node.param')}</th><th scope="col">{t('agent.node.value')}</th></tr></thead>
        <tbody>
          {model && <tr><td>{t('agent.node.model')}</td><td className="sl-num">{model}</td></tr>}
          {gene.promptKey && <tr><td>{t('agent.node.prompt')}</td><td className="sl-num">{gene.promptKey} v{gene.promptVersion ?? 1}</td></tr>}
          {stat && <tr><td>{t('agent.node.callRate')}</td><td className="sl-num">{stat.callsPerMinute} <span className="sl-unit">{t('agent.node.unitMin')}</span></td></tr>}
          {stat && <tr><td>{t('agent.node.calls')}</td><td className="sl-num">{stat.total} ({stat.failures})</td></tr>}
          {stat && <tr><td>{t('agent.node.meanLatency')}</td><td className="sl-num">{stat.avgLatencyMs} <span className="sl-unit">ms</span></td></tr>}
          {config.map(([k, v]) => <FragmentKV key={k} k={k} v={v} />)}
        </tbody>
      </table>
      {series.length > 1 && <div className="ag-detail__spark"><Sparkline values={series} width={280} height={32} label={t('agent.node.sparkLabel')} /><span className="muted">{t('agent.node.sparkCaption', { count: series.length })}</span></div>}
      {prompt && (
        <section>
          <h4><span className="sl-kicker">{t('agent.node.protocol')}</span> <span className="muted sl-num">{t('agent.node.invocations', { count: prompt.invocations })}</span></h4>
          <ol className="ag-protocol">
            {prompt.segments.map((s, i) => <li key={i} className={s.stable ? 'is-stable' : 'is-volatile'}><span className="ag-protocol__no">{String(i + 1).padStart(2, '0')}</span><span className="ag-protocol__text">{s.text}</span><span className="ag-protocol__margin">{t(s.stable ? 'agent.node.stable' : 'agent.node.volatile')}</span></li>)}
          </ol>
        </section>
      )}
      <section>
        <h4><span className="sl-kicker">{t('agent.node.history')}</span></h4>
        {history.length ? (
          <ol className="ag-history">
            {history.map((h) => (
              <li key={h.genomeId} className={`is-${h.change} ${h.state === 'ROLLED_BACK' ? 'is-rolled' : ''}`}>
                <span className="mono">g{h.generation}</span><span>{enumLabel('change', h.change)}</span><span>{h.detail}</span>
                <span className="mono">{fmtScore(h.score)}{h.state === 'ROLLED_BACK' ? ' ' + t('agent.node.rolledBack') : ''}</span>
              </li>
            ))}
          </ol>
        ) : <p className="muted">{t('agent.node.noHistory')}</p>}
      </section>
    </aside>
  );
}

/** One config key/value row. */
function FragmentKV({ k, v }: { k: string; v: unknown }) {
  return <tr><td>{k}</td><td className="sl-num">{fmtVal(v)}</td></tr>;
}

/** Versions compare: two genomes side by side with node/prompt/param diff and score delta. */
export function Compare({ agentId, genomes, pair, onPair }: { agentId: string; genomes: Genome[]; pair: [string, string] | null; onPair: (p: [string, string]) => void }) {
  const t = useT();
  const tree = useTreeIndex(useLineages(agentId));
  const decisionFor = useDecisionFor();
  const ids = genomes.map((g) => g.id);
  const [aId, bId] = pair && ids.includes(pair[0]) && ids.includes(pair[1]) ? pair : [ids[Math.max(0, ids.length - 2)], ids[ids.length - 1]];
  const a = genomes.find((g) => g.id === aId);
  const b = genomes.find((g) => g.id === bId);
  const marks = useMemo(() => (a && b ? diffGenomes(a, b) : new Map()), [a, b]);
  const ghosts = useMemo(() => (a && b ? a.nodes.filter((n) => !b.nodes.some((m) => m.geneId === n.geneId)) : []), [a, b]);
  if (genomes.length < 2 || !a || !b) return <EmptyState text={t('agent.compare.need')} />;
  const ia = ids.indexOf(aId), ib = ids.indexOf(bId);
  const sa = totalScore(tree.get(aId)), sb = totalScore(tree.get(bId));
  const dec = decisionFor(bId);
  const changed = b.nodes.filter((n) => marks.get(n.geneId) === 'changed').map((n) => ({ n, prev: a.nodes.find((m) => m.geneId === n.geneId)! }));
  const paramKeys = [...new Set([...Object.keys(a.params), ...Object.keys(b.params)])].filter((k) => JSON.stringify(a.params[k]) !== JSON.stringify(b.params[k]));
  const set = (which: 0 | 1, i: number) => onPair(which === 0 ? [ids[i], bId] : [aId, ids[i]]);
  return (
    <div className="ag-compare">
      <div className="ag-slider" data-demo-id="agent-compare-slider">
        <label>A <input type="range" min={0} max={ids.length - 1} value={ia} onChange={(e) => set(0, +e.target.value)} aria-label={t('agent.compare.genomeA')} /></label>
        <span className="mono">g{a.generation} → g{b.generation}</span>
        <label>B <input type="range" min={0} max={ids.length - 1} value={ib} onChange={(e) => set(1, +e.target.value)} aria-label={t('agent.compare.genomeB')} /></label>
      </div>
      <div className="ag-compare__score">
        <span className="sl-kicker">{t('agent.compare.accuracy')}</span>
        <strong className="sl-num">{fmtScore(sa)} → {fmtScore(sb)}</strong>
        {sa !== null && sb !== null && <span className={`sl-num ${sb >= sa ? 'ag-ok' : 'ag-alert'}`}>Δ {fmtDelta(sb - sa)}</span>}
        <span className="sl-plate">{a.id}</span><span className="muted">{t('agent.compare.vs')}</span><span className="sl-plate">{b.id}</span>
      </div>
      <div className="ag-compare__graphs">
        <figure className="sl-figure"><Workflow genome={a} compact /><figcaption className="sl-caption">{t('agent.compare.figA', { gen: a.generation })}</figcaption></figure>
        <figure className="sl-figure"><Workflow genome={b} marks={marks} ghosts={ghosts} compact /><figcaption className="sl-caption">{t('agent.compare.figB', { gen: b.generation })}</figcaption></figure>
      </div>
      <div className="ag-compare__diff ag-paper">
        <section>
          <h4 className="ag-paper__h"><span className="ag-paper__no">1.</span> {t('agent.compare.method')}</h4>
          <ul className="ag-changes">
            {[...marks].filter(([, m]) => m === 'added').map(([id]) => <li key={id} className="is-added">{t('agent.compare.added', { id })}</li>)}
            {ghosts.map((n) => <li key={n.geneId} className="is-removed">{t('agent.compare.removed', { id: n.geneId })}</li>)}
            {changed.map(({ n, prev }) => <li key={n.geneId} className="is-changed">{n.geneId}: {describeChange(prev, n)}</li>)}
            {paramKeys.map((k) => <li key={k} className="is-changed sl-num">{t('agent.compare.param', { key: k, from: fmtVal(a.params[k]), to: fmtVal(b.params[k]) })}</li>)}
            {!marks.size || [...marks.values()].every((m) => m === 'same') && !paramKeys.length ? <li className="muted">{t('agent.compare.noDiff')}</li> : null}
          </ul>
          {changed.filter(({ n }) => promptOf(n)).map(({ n, prev }) => <PromptDiff key={n.geneId} geneId={n.geneId} a={prev} b={n} />)}
        </section>
        <section>
          <h4 className="ag-paper__h"><span className="ag-paper__no">2.</span> {t('agent.compare.result')}</h4>
          {dec ? <CategoryDelta before={dec.parentByCategory} after={dec.candidateByCategory} caption={t('agent.compare.catCaption')} /> : <p className="muted">{t('agent.compare.noReferee')}</p>}
        </section>
        <section>
          <h4 className="ag-paper__h"><span className="ag-paper__no">3.</span> {t('agent.compare.decision')}</h4>
          <p className="ag-verdict"><span className={`sl-plate ${b.state === 'ROLLED_BACK' || dec?.decision === 'ROLLBACK' ? 'ag-alert' : 'ag-ok'}`}>{enumLabel('decision', b.state === 'ROLLED_BACK' || dec?.decision === 'ROLLBACK' ? 'ROLLBACK' : 'KEEP')}</span></p>
          {dec && <p className="sl-serif ag-referee">{t('agent.compare.refereeNote', { reason: dec.reason })}</p>}
        </section>
      </div>
    </div>
  );
}

/** Segment-level prompt diff (removed segments struck, added outlined). */
function PromptDiff({ geneId, a, b }: { geneId: string; a: NodeGene; b: NodeGene }) {
  const t = useT();
  const sa = promptOf(a)?.segments.map((s) => s.text) ?? [];
  const sb = promptOf(b)?.segments.map((s) => s.text) ?? [];
  return (
    <section>
      <h4 className="sl-kicker">{t('agent.compare.protocol', { id: geneId, from: a.promptVersion ?? '-', to: b.promptVersion ?? '-' })}</h4>
      <ol className="ag-protocol">
        {sa.filter((seg) => !sb.includes(seg)).map((seg) => <li key={'r' + seg} className="is-removed"><span className="ag-prompt__tag">{t('agent.compare.segRemoved')}</span>{seg}</li>)}
        {sb.map((seg) => <li key={'b' + seg} className={sa.includes(seg) ? 'is-same' : 'is-added'}>{!sa.includes(seg) && <span className="ag-prompt__tag">{t('agent.compare.segAdded')}</span>}{seg}</li>)}
      </ol>
    </section>
  );
}

/** Council member roles. */
const MEMBERS = ['planner', 'coordinator', 'pragmatist', 'strict', 'red_team'];

/** Master council: members, voting rule, recent decisions with votes, and self-edit history with referee numbers. */
export function Council() {
  const t = useT();
  const council = useMobius((s) => s.council);
  const selfEdits = council.filter((c) => c.kind === 'SELF_EDIT');
  const decisions = council.filter((c) => c.kind !== 'SELF_EDIT').slice(-6).reverse();
  const rule = council[council.length - 1]?.rule ?? 'MAJORITY';
  const date = new Date().toISOString().slice(0, 10);
  return (
    <div className="ag-council ag-minutes" data-demo-id="council-panel">
      <header className="ag-minutes__head">
        <p className="sl-kicker">{t('agent.council.minutes')}</p>
        <h3 className="sl-serif">{t('agent.council.session', { date })}</h3>
        <p className="muted">{t('agent.council.rule', { rule: enumLabel('rule', rule), count: council.length })}</p>
      </header>
      <section>
        <h4 className="ag-paper__h"><span className="ag-paper__no">I.</span> {t('agent.council.members')}</h4>
        <ul className="ag-members">{MEMBERS.map((m) => <li key={m}><strong>{t(`agent.council.member.${m}`)}</strong><span className="muted">{t(`agent.council.duty.${m}`)}</span></li>)}</ul>
      </section>
      <section>
        <h4 className="ag-paper__h"><span className="ag-paper__no">II.</span> {t('agent.council.motions')}</h4>
        {decisions.length ? decisions.map((c, i) => <DecisionCard key={c.id} c={c} n={i + 1} />) : <p className="muted">{t('agent.council.noDecisions')}</p>}
      </section>
      <section>
        <h4 className="ag-paper__h"><span className="ag-paper__no">III.</span> {t('agent.council.selfEdits')}</h4>
        {selfEdits.length ? <ol className="ag-selfedits">{selfEdits.map((c) => <SelfEdit key={c.id} c={c} />)}</ol> : <p className="muted">{t('agent.council.noSelfEdits')}</p>}
      </section>
    </div>
  );
}

/** Proposed → voted → referee-tested → kept or rolled back. */
function SelfEdit({ c }: { c: CouncilDecision }) {
  const t = useT();
  const p = c.proposal as { summary?: string; parentScore?: number; candidateScore?: number; outcome?: string };
  const yes = c.votes.filter((v) => v.vote === 'APPROVE').length;
  const kept = p.outcome === 'KEPT';
  const d = (p.candidateScore ?? 0) - (p.parentScore ?? 0);
  return (
    <li className={kept ? 'is-kept' : 'is-rolled'}>
      <strong>{p.summary}</strong>
      <ol className="ag-steps">
        <li>{t('agent.council.proposed')}</li>
        <li>{t('agent.council.voted', { yes, total: c.votes.length })}</li>
        <li className="mono">{t('agent.council.referee', { from: fmtScore(p.parentScore), to: fmtScore(p.candidateScore), delta: fmtDelta(d) })}</li>
        <li className={kept ? 'ag-ok' : 'ag-alert'}>{t(kept ? 'agent.council.kept' : 'agent.council.rolledBack')}</li>
      </ol>
      <p className="muted">{t(kept ? 'agent.council.keptWhy' : 'agent.council.rolledWhy', { delta: fmtDelta(d) })}</p>
    </li>
  );
}

/** One council decision with every member's vote and rationale. */
function DecisionCard({ c, n }: { c: CouncilDecision; n: number }) {
  const t = useT();
  const p = c.proposal as { summary?: string };
  const yes = c.votes.filter((v) => v.vote === 'APPROVE').length;
  return (
    <article className="ag-decision">
      <header><span className="sl-kicker">{t('agent.council.motion', { n })}</span><span className="sl-serif">{p.summary ?? c.id}</span><span className="sl-plate">{enumLabel('council', c.kind)}</span></header>
      <table className="sl-table">
        <thead><tr><th scope="col">{t('agent.council.colMember')}</th><th scope="col">{t('agent.council.colVote')}</th><th scope="col">{t('agent.council.colRationale')}</th></tr></thead>
        <tbody>{c.votes.map((v) => <tr key={v.member} className={`is-${v.vote.toLowerCase()}`}><td>{enumLabel('member', v.member)}</td><td className="sl-num">{enumLabel('vote', v.vote)}</td><td className="muted">{v.rationale}</td></tr>)}</tbody>
      </table>
      <p className="ag-outcome">{t('agent.council.outcome')} <strong className={c.approved ? 'ag-ok' : 'ag-alert'}>{t(c.approved ? 'agent.council.carried' : 'agent.council.defeated')}</strong> <span className="sl-num">({yes}–{c.votes.length - yes})</span></p>
    </article>
  );
}

/** Memory groups and backend of the active genome. */
export function MemoryView({ detail }: { detail: AgentDetail | undefined }) {
  const t = useT();
  const g = detail?.genome;
  if (!g) return <EmptyState text={t('agent.mem.none')} />;
  return (
    <dl className="ag-kv">
      <dt>{t('agent.mem.backend')}</dt><dd className="mono">{g.memory.backend}</dd>
      <dt>{t('agent.mem.groups')}</dt><dd>{g.memory.groups.join(', ') || t('agent.header.none')}</dd>
      {Object.entries(g.permissions.memory).map(([k, v]) => <FragmentKV key={k} k={t('agent.mem.access', { group: k })} v={enumLabel('access', v)} />)}
      <dt>{t('agent.mem.workspace')}</dt><dd>{enumLabel('wsmode', g.workspace.mode)}{g.workspace.shareWithAgentId ? t('agent.mem.with', { id: g.workspace.shareWithAgentId }) : ''}</dd>
    </dl>
  );
}

/** Tools, labs, network and shared workspace permissions. */
export function PermissionsView({ detail }: { detail: AgentDetail | undefined }) {
  const t = useT();
  const p = detail?.genome?.permissions;
  if (!p) return <EmptyState text={t('agent.mem.none')} />;
  return (
    <dl className="ag-kv">
      <dt>{t('agent.perm.tools')}</dt><dd className="mono">{p.tools.join(', ') || t('agent.header.none')}</dd>
      <dt>{t('agent.perm.labs')}</dt><dd className="mono">{p.labs.join(', ') || t('agent.header.none')}</dd>
      <dt>{t('agent.perm.shared')}</dt><dd>{enumLabel('access', p.sharedWorkspace)}</dd>
      <dt>{t('agent.perm.network')}</dt><dd>{t(p.network ? 'agent.perm.allowed' : 'agent.perm.blocked')}</dd>
      <dt>{t('agent.perm.trigger')}</dt><dd className="mono">{detail?.genome?.trigger.kind ? enumLabel('trigger', detail.genome.trigger.kind) : ''} {detail?.genome?.trigger.topic ?? ''}</dd>
    </dl>
  );
}
