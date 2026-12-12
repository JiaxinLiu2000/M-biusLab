// Inspector dock panel, full-screen agent workspace (/agent/:id/:tab) and the project /evolution page.
import { useCallback, useEffect, useMemo, useState } from 'react';
import { useMobius } from '../../core/data';
import { Badge, Button, EmptyState, Glyph, Panel, StatusDot, SvgIcon, Tabs } from '../../core/ui';
import type { AgentDetail, NodeGene } from '../../core/data/types';
import { useT } from '../../core/i18n';
import { FinalCard, LineageTree, Pareto, ScoreLadder, TeamLane } from './Evolution';
import { Compare, Council, MemoryView, NodeDetail, PermissionsView } from './Views';
import { KindGlyph, Workflow } from './Workflow';
import { TABS, agentPath, enumLabel, fmtScore, parseAgentRoute, totalScore, useAgentGenomes, useBindings, useFlow, useLineages, type AgentTab } from './model';

/** Aggregate stats of an agent from its node stats and usage row. */
function useAgentStats(detail: AgentDetail | undefined) {
  const usage = useMobius((s) => s.usage?.byAgent.find((r) => r.key === detail?.agent.id));
  const ns = detail?.nodeStats ?? [];
  const total = ns.reduce((a, s) => a + s.total, 0);
  const failures = ns.reduce((a, s) => a + s.failures, 0);
  return {
    cpm: usage?.callsLastMinute ?? ns.reduce((a, s) => a + s.callsPerMinute, 0),
    latency: total ? Math.round(ns.reduce((a, s) => a + s.avgLatencyMs * s.total, 0) / total) : usage?.avgLatencyMs ?? 0,
    cost: usage?.costUsd ?? null,
    success: total ? 1 - failures / total : null,
  };
}

/** Header: icon, name/role, kind, lifecycle, status, generation, genome id, models and quick stats. */
function AgentHeader({ detail }: { detail: AgentDetail }) {
  const { agent, genome } = detail;
  const st = useAgentStats(detail);
  const t = useT();
  const status = detail.status === 'RUNNING' ? 'running' : detail.status === 'FAILED' ? 'failed' : 'idle';
  return (
    <header className="ag-head">
      <div className="ag-head__id">
        <span className="ag-head__icon">{detail.icon ? <SvgIcon id={detail.icon.iconId} size={28} /> : <SvgIcon id="agent" size={28} />}</span>
        <div>
          <h2 className="ag-title"><span className="ag-tile" style={{ ['--tile' as string]: 'var(--kind-agent)' }} aria-hidden="true"><Glyph name="agent" size={14} /></span>{agent.displayName ?? agent.role}</h2>
          <p className="muted">{agent.role} · {enumLabel('kind', agent.kind)} · {enumLabel('lifecycle', agent.lifecycle)} <StatusDot status={status} label={enumLabel('status', detail.status)} /></p>
        </div>
      </div>
      <dl className="ag-kv ag-kv--tight">
        <dt>{t('agent.header.generation')}</dt><dd className="mono">{genome ? genome.generation : '–'}</dd>
        <dt>{t('agent.header.genome')}</dt><dd className="mono">{agent.activeGenomeId ?? t('agent.header.none')}</dd>
        {genome && <><dt>{t('agent.header.models')}</dt><dd className="mono">{[...new Set([genome.models.chatModel, genome.models.decisionModel])].join(', ')}</dd></>}
      </dl>
      <div className="ag-stats">
        <div><span className="mono">{st.cpm}</span><span>{t('agent.header.cpm')}</span></div>
        <div><span className="mono">{st.latency}ms</span><span>{t('agent.header.latency')}</span></div>
        <div><span className="mono">{st.cost === null ? '–' : '$' + st.cost.toFixed(2)}</span><span>{t('agent.header.cost')}</span></div>
        <div><span className="mono">{st.success === null ? '–' : (st.success * 100).toFixed(1) + '%'}</span><span>{t('agent.header.success')}</span></div>
      </div>
    </header>
  );
}

/** Selected agent detail (loads it when missing). */
function useDetail(id: string | null) {
  const detail = useMobius((s) => (id ? s.agentDetails[id] : undefined));
  const loadAgent = useMobius((s) => s.loadAgent);
  useEffect(() => { if (id && !detail) void loadAgent(id); }, [id, detail, loadAgent]);
  return detail;
}

/** Dock panel `inspector`: compact header, view buttons and collapsible node/lineage sections. */
export function Inspector() {
  const id = useMobius((s) => s.ui.selectedAgentId);
  const selectedNode = useMobius((s) => s.ui.selectedNodeId);
  const onWorkspace = useMobius((s) => s.ui.route.startsWith('/agent/'));
  const openRoute = useMobius((s) => s.openRoute);
  const setUi = useMobius((s) => s.setUi);
  const t = useT();
  const detail = useDetail(id);
  const genomes = useAgentGenomes(id);
  const flow = useFlow(id);
  if (!id) return <EmptyState text={t('agent.inspector.empty')} />;
  if (!detail) return <EmptyState text={t('agent.inspector.loading', { id })} />;
  const master = detail.agent.kind === 'MASTER';
  const gene = detail.genome?.nodes.find((n) => n.geneId === selectedNode);
  return (
    <div className="ag-inspector">
      <AgentHeader detail={detail} />
      <div className="ag-actions">
        {TABS.filter((tb) => !tb.masterOnly || master).map((tb) => (
          <Button key={tb.id} data-demo-id={`agent-open-${tb.id}`} onClick={() => openRoute(agentPath(id, tb.id))}>{t(tb.labelKey)}</Button>
        ))}
      </div>
      {gene && !onWorkspace && <NodeDetail agentId={id} gene={gene} genomes={genomes} series={flow.series.get(gene.geneId) ?? []} onClose={() => setUi({ selectedNodeId: null })} />}
      <Panel id="agent.nodes" icon="canvas" title={t('agent.inspector.nodes', { count: detail.genome?.nodes.length ?? 0 })}>
        {detail.genome?.nodes.length ? (
          <ul className="ag-nodelist">
            {detail.genome.nodes.map((n) => {
              const s = detail.nodeStats.find((x) => x.geneId === n.geneId);
              return (
                <li key={n.geneId}>
                  <button type="button" className={`${flow.activeNodes.has(n.geneId) ? 'is-active' : ''} ${selectedNode === n.geneId ? 'is-selected' : ''}`} onClick={() => setUi({ selectedNodeId: n.geneId })}>
                    <KindGlyph kind={n.kind} size={16} /><span>{n.geneId}</span>
                    <span className="mono muted">{s ? `${s.callsPerMinute}/m · ${s.avgLatencyMs}ms` : ''}</span>
                  </button>
                </li>
              );
            })}
          </ul>
        ) : <p className="muted ag-pad">{t('agent.inspector.noGenome')}</p>}
      </Panel>
      <Panel id="agent.lineage" icon="evolution" title={t('agent.inspector.lineage', { count: detail.lineage.length })} defaultOpen={false}>
        {detail.lineage.length ? (
          <ol className="ag-history ag-pad">
            {detail.lineage.map((l) => <li key={l.id} className={l.state === 'ROLLED_BACK' ? 'is-rolled' : ''}><span className="mono">g{l.generation}</span><span className="mono">{l.id}</span><span>{enumLabel('state', l.state)}</span></li>)}
          </ol>
        ) : <p className="muted ag-pad">{t('agent.inspector.noEvolution')}</p>}
      </Panel>
    </div>
  );
}

/** Full-screen agent workspace with tabs; follows ui.compareGenomes and ui.selectedNodeId. */
export function AgentWorkspace() {
  const route = useMobius((s) => s.ui.route);
  const ui = useMobius((s) => s.ui);
  const setUi = useMobius((s) => s.setUi);
  const openRoute = useMobius((s) => s.openRoute);
  const { id, tab } = parseAgentRoute(route);
  const t = useT();
  const detail = useDetail(id);
  const genomes = useAgentGenomes(id);
  const flow = useFlow(id);
  const bindings = useBindings();
  useEffect(() => { if (id && ui.selectedAgentId !== id) setUi({ selectedAgentId: id }); }, [id, ui.selectedAgentId, setUi]);
  useEffect(() => { if (id && ui.compareGenomes && tab !== 'versions') openRoute(agentPath(id, 'versions')); }, [ui.compareGenomes]); // eslint-disable-line react-hooks/exhaustive-deps
  const icon = useCallback((g: NodeGene) => bindings.get(`node:${id}/${g.geneId}`) ?? bindings.get(`module:${g.moduleId}`), [bindings, id]);
  if (!id) return <EmptyState text={t('agent.workspace.none')} />;
  if (!detail) return <EmptyState text={t('agent.workspace.loading', { id })} />;
  const master = detail.agent.kind === 'MASTER';
  const tabs = TABS.filter((tb) => !tb.masterOnly || master);
  const gene = detail.genome?.nodes.find((n) => n.geneId === ui.selectedNodeId);
  return (
    <div className="ag-page">
      <div className="ag-page__top">
        <AgentHeader detail={detail} />
        <div role="tablist" aria-label={t('agent.workspace.views')} className="ui-tabs ag-tabs">
          {tabs.map((tb) => (
            <button key={tb.id} type="button" role="tab" aria-selected={tb.id === tab} data-demo-id={`agent-tab-${tb.id}`}
              className={`ui-tab ${tb.id === tab ? 'is-active' : ''}`} onClick={() => openRoute(agentPath(id, tb.id))}>{t(tb.labelKey)}</button>
          ))}
        </div>
      </div>
      <div className="ag-page__body">
        {tab === 'workflow' && (detail.genome ? (
          <div className={`ag-split ${gene ? 'has-detail' : ''}`}>
            <Workflow genome={{ ...detail.genome, id: detail.agent.activeGenomeId ?? '' }} stats={detail.nodeStats} activeNodes={flow.activeNodes} activeEdges={flow.activeEdges}
              failed={flow.failed} selected={ui.selectedNodeId} onSelect={(g) => setUi({ selectedNodeId: g })} icon={icon} />
            {gene && <NodeDetail agentId={id} gene={gene} genomes={genomes} series={flow.series.get(gene.geneId) ?? []} onClose={() => setUi({ selectedNodeId: null })} />}
          </div>
        ) : <EmptyState text={t('agent.inspector.noGenome')} />)}
        {tab === 'evolution' && <AgentEvolution agentId={id} currentId={detail.agent.activeGenomeId} />}
        {tab === 'versions' && <Compare agentId={id} genomes={genomes} pair={ui.compareGenomes} onPair={(p) => setUi({ compareGenomes: p })} />}
        {tab === 'memory' && <MemoryView detail={detail} />}
        {tab === 'permissions' && <PermissionsView detail={detail} />}
        {tab === 'council' && <Council />}
      </div>
    </div>
  );
}

/** Noise threshold from the approved design (default 0.02). */
function useNoise() {
  return useMobius((s) => s.design?.body.criteria.noiseThreshold ?? 0.02);
}

/** Per-agent evolution: objective tabs, tree, ladder, Pareto and team lane. */
function AgentEvolution({ agentId, currentId }: { agentId: string; currentId?: string | null }) {
  const lineages = useLineages(agentId);
  const t = useT();
  const [obj, setObj] = useState<string | null>(null);
  const noise = useNoise();
  const setUi = useMobius((s) => s.setUi);
  const openRoute = useMobius((s) => s.openRoute);
  const lin = lineages.find((l) => l.objectiveId === obj) ?? lineages[0];
  if (!lin) return <EmptyState text={t('agent.evo.none')} />;
  const compare = (a: string, b: string) => { setUi({ compareGenomes: [a, b] }); openRoute(agentPath(agentId, 'versions')); };
  return (
    <div className="ag-evo">
      {lineages.length > 1 && <Tabs label={t('agent.evo.objectives')} tabs={lineages.map((l) => ({ id: l.objectiveId, label: l.objectiveId }))} value={lin.objectiveId} onChange={setObj} />}
      <p className="muted">{t('agent.evo.dragHint')}</p>
      <LineageTree lineage={lin} currentId={currentId} onCompare={compare} />
      <div className="ag-evo__charts">
        <ScoreLadder lineage={lin} noise={noise} />
        <Pareto lineage={lin} />
      </div>
      <section><h4 className="ag-title"><span className="ag-tile" style={{ ['--tile' as string]: 'var(--kind-agent)' }} aria-hidden="true"><Glyph name="agent" size={14} /></span>{t('agent.evo.team')}</h4><TeamLane /></section>
    </div>
  );
}

/** `/evolution`: all lineages of the project with objective filter, trees, ladders and the held-out card. */
export function EvolutionPage() {
  const lineages = useLineages();
  const t = useT();
  const finals = useMobius((s) => s.evolution.final) ?? [];
  const agents = useMobius((s) => s.agents);
  const noise = useNoise();
  const runs = useMobius((s) => s.evolution.runs);
  const loadEvolution = useMobius((s) => s.loadEvolution);
  useEffect(() => { new Set(Object.values(runs).map((r) => r.goalId)).forEach((g) => void loadEvolution(g)); }, [runs, loadEvolution]);
  const [filter, setFilter] = useState<string>('all');
  const [hideRolled, setHideRolled] = useState(false);
  const setUi = useMobius((s) => s.setUi);
  const openRoute = useMobius((s) => s.openRoute);
  const objectives = useMemo(() => [...new Set(lineages.map((l) => l.objectiveId))], [lineages]);
  const shown = lineages.filter((l) => filter === 'all' || l.objectiveId === filter)
    .map((l) => (hideRolled ? { ...l, nodes: l.nodes.filter((n) => n.decision !== 'ROLLBACK' && n.state !== 'ROLLED_BACK') } : l));
  if (!lineages.length) return <div className="ag-page"><EmptyState text={t('agent.page.empty')} /></div>;
  return (
    <div className="ag-page ag-evopage">
      <header className="ag-evopage__head">
        <h2 className="ag-title"><span className="ag-tile" style={{ ['--tile' as string]: 'var(--cat-3)' }} aria-hidden="true"><Glyph name="evolution" size={14} /></span>{t('agent.page.title')}</h2>
        <Tabs label={t('agent.page.filter')} tabs={[{ id: 'all', label: t('agent.page.all') }, ...objectives.map((o) => ({ id: o, label: o }))]} value={filter} onChange={setFilter} />
        <label className="ag-check"><input type="checkbox" checked={hideRolled} onChange={(e) => setHideRolled(e.target.checked)} /> {t('agent.page.hideRolled')}</label>
      </header>
      {finals.map((f) => <FinalCard key={f.goalId + f.agentId} f={f} />)}
      {shown.map((l, li) => {
        const agent = agents.find((a) => a.id === l.agentId);
        const best = Math.max(...l.nodes.map((n) => totalScore(n) ?? 0));
        return (
          <section key={l.lineageId} className="ag-lineage" style={{ ['--series' as string]: `var(--cat-${(li % 6) + 1})` }}>
            <header>
              <h3 className="ag-title"><span className="ag-tile" style={{ ['--tile' as string]: 'var(--series)' }} aria-hidden="true"><Glyph name="evolution" size={14} /></span>{agent?.role ?? l.agentId} · {l.objectiveId}</h3>
              <Badge tone={l.status === 'FAILED' ? 'alert' : l.status === 'RUNNING' ? 'default' : 'ok'}>{enumLabel('status', l.status)}</Badge>
              <span className="muted mono">{t('agent.page.summary', { count: l.nodes.length, best: fmtScore(best) })}</span>
              <Button variant="ghost" onClick={() => openRoute(agentPath(l.agentId, 'evolution'))}>{t('agent.page.open')}</Button>
            </header>
            <div className="ag-evo__charts">
              <LineageTree lineage={l} currentId={l.nodes.find((n) => n.state === 'ACTIVE')?.genomeId}
                onCompare={(a, b) => { setUi({ compareGenomes: [a, b] }); openRoute(agentPath(l.agentId, 'versions')); }} />
              <ScoreLadder lineage={l} noise={noise} />
              <Pareto lineage={l} />
            </div>
          </section>
        );
      })}
      <section className="ag-lineage"><header><h3 className="ag-title"><span className="ag-tile" style={{ ['--tile' as string]: 'var(--kind-agent)' }} aria-hidden="true"><Glyph name="agent" size={14} /></span>{t('agent.evo.team')}</h3></header><TeamLane /></section>
    </div>
  );
}
