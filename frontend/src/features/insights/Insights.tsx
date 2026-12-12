// Insights route: usage and budget, AI endpoints, tools, internet access, agent status, data flow, safety and evolution.
import { useMemo, useState } from 'react';
import { useMobius } from '../../core/data/store';
import type { MonitorEvent, StoredVerdict, TriggerSpec, UsageRow } from '../../core/data/types';
import { Badge, BarList, EmptyState, Sparkline, StatusDot, Table, Tabs, Tooltip } from '../../core/ui';
import { Card, KpiStrip, Meter, Page, Stat, bucketize, enumLabel, fmtAge, fmtBytes, fmtNum, fmtPct, fmtUsd, isDemo, parsePayload, useApi, useNow } from './shared';
import { demoNetwork, demoTools, demoVerdicts, type NetRow } from './mock';
import { translate, useT } from '../../core/i18n';

const WARN_AT = 0.8;

/** Usage card: totals, budget meter, per model/module/agent breakdown. */
function UsageCard() {
  const t = useT();
  const usage = useMobius((s) => s.usage);
  const events = useMobius((s) => s.monitorEvents);
  const [by, setBy] = useState('byModel');
  const llm = useMemo(() => events.filter((e) => e.type === 'LLM_CALL'), [events]);
  const spark = useMemo(() => bucketize(llm, (e) => e.ts, () => 1, 20, 15_000), [llm]);
  if (!usage) return <Card title="insights.usage.title" demoId="insights-usage" span={2}><EmptyState text={t('insights.usage.empty')} /></Card>;
  const budget = usage.budgetUsd || 50;
  const ratio = usage.costUsd / budget;
  const tone = ratio >= 1 ? 'alert' : usage.budgetWarning || ratio >= WARN_AT ? 'warn' : undefined;
  const totalIn = usage.promptTokens + usage.cachedTokens;
  const rows: UsageRow[] = (usage[by as 'byModel'] ?? []).slice().sort((a, b) => b.costUsd - a.costUsd);
  return (
    <Card title="insights.usage.title" demoId="insights-usage" span={2} note={t('insights.usage.note', { time: new Date(usage.since).toLocaleTimeString([], { hour12: false }) })}>
      <div className="ins-stats">
        <Stat label={t('insights.usage.tokensIn')} value={fmtNum(usage.promptTokens)} />
        <Stat label={t('insights.usage.cached')} value={fmtNum(usage.cachedTokens)} sub={t('insights.usage.cacheHitPct', { pct: fmtPct(totalIn ? usage.cachedTokens / totalIn : 0) })} />
        <Stat label={t('insights.usage.tokensOut')} value={fmtNum(usage.completionTokens)} />
        <Stat label={t('insights.usage.calls')} value={fmtNum(usage.calls)} sub={<Sparkline values={spark} width={72} height={18} label={t('insights.usage.callsPer15')} />} />
        <div className="ins-budget" data-demo-id="insights-budget">
          <Stat label={t('insights.usage.cost')} tone={tone} value={fmtUsd(usage.costUsd)} sub={t('insights.usage.ofBudget', { amount: fmtUsd(budget) })} />
          <Meter value={ratio} warnAt={WARN_AT} tone={tone} />
          {tone && <span className={'ins-budget__msg ins-tone-' + tone}>{tone === 'alert' ? t('insights.usage.exhausted') : t('insights.usage.above', { pct: fmtPct(WARN_AT) })}</span>}
        </div>
      </div>
      <Tabs label={t('insights.usage.breakdown')} value={by} onChange={setBy} tabs={[{ id: 'byModel', label: t('insights.usage.byModel') }, { id: 'byModule', label: t('insights.usage.byModule') }, { id: 'byAgent', label: t('insights.col.agent') }]} />
      <Table<UsageRow> rows={rows.slice(0, 8)} rowKey={(r) => r.key} empty={t('insights.usage.noRows')} columns={[
        { key: 'k', label: t('insights.usage.key'), render: (r) => <span className="mono">{r.key}</span> },
        { key: 'cost', label: t('insights.usage.cost'), align: 'right', mono: true, render: (r) => fmtUsd(r.costUsd) },
        { key: 'share', label: t('insights.usage.share'), render: (r) => <Meter value={usage.costUsd ? r.costUsd / usage.costUsd : 0} /> },
        { key: 'in', label: t('insights.usage.in'), align: 'right', mono: true, render: (r) => fmtNum(r.promptTokens) },
        { key: 'cached', label: t('insights.usage.cached'), align: 'right', mono: true, render: (r) => fmtNum(r.cachedTokens) },
        { key: 'out', label: t('insights.usage.out'), align: 'right', mono: true, render: (r) => fmtNum(r.completionTokens) },
        { key: 'hit', label: t('insights.usage.cacheHit'), align: 'right', mono: true, render: (r) => fmtPct(r.cacheHitRatio) },
      ]} />
    </Card>
  );
}

/** Circuit state from failure ratio (closed / half-open / open). */
function circuit(r: UsageRow): 'closed' | 'half-open' | 'open' {
  const f = r.calls ? r.failures / r.calls : 0;
  return f > 0.5 ? 'open' : f > 0.15 ? 'half-open' : 'closed';
}

/** Model endpoints (local Claude CLI roles) with load, latency, errors and circuit state. */
function EndpointsCard() {
  const t = useT();
  const usage = useMobius((s) => s.usage);
  const rows = usage?.byModel ?? [];
  return (
    <Card title="insights.endpoints.title" demoId="insights-endpoints" note={t('insights.endpoints.note')}>
      <Table<UsageRow> rows={rows} rowKey={(r) => r.key} empty={t('insights.endpoints.empty')} columns={[
        { key: 'm', label: t('insights.endpoints.endpoint'), render: (r) => <Tooltip text={r.key}><span className="mono ins-ellipsis ins-endpoint">{r.key.split('/').pop()}</span></Tooltip> },
        { key: 'cpm', label: t('insights.endpoints.rate'), align: 'right', mono: true, render: (r) => r.callsLastMinute },
        { key: 'lat', label: t('insights.endpoints.ms'), align: 'right', mono: true, render: (r) => Math.round(r.avgLatencyMs) },
        { key: 'err', label: t('insights.endpoints.err'), align: 'right', mono: true, render: (r) => <span className={r.failures ? 'ins-tone-warn' : ''}>{r.failures}</span> },
        { key: 'c', label: t('insights.endpoints.circuit'), render: (r) => { const c = circuit(r); return <Badge tone={c === 'open' ? 'alert' : c === 'half-open' ? 'warn' : 'default'}>{enumLabel(c)}</Badge>; } },
      ]} />
    </Card>
  );
}

/** Third-party apps, tools and lab tools by call count. */
function ToolsCard() {
  const t = useT();
  const events = useMobius((s) => s.monitorEvents);
  const labTools = useMobius((s) => s.labTools);
  const items = useMemo(() => {
    const m = new Map<string, number>();
    labTools.forEach((lt) => m.set(lt.name, 0));
    events.filter((e) => e.type === 'TOOL_CALL').forEach((e) => {
      const k = e.targetId ?? e.sourceId;
      const name = labTools.find((lt) => lt.id === k)?.name ?? k;
      m.set(name, (m.get(name) ?? 0) + 1);
    });
    const live = [...m].map(([label, value]) => ({ label, value })).sort((a, b) => b.value - a.value);
    return live.some((i) => i.value) || !isDemo() ? live : demoTools();
  }, [events, labTools]);
  return (
    <Card title="insights.tools.title" demoId="insights-tools" note={t('insights.tools.note')}>
      {items.length ? <BarList items={items.slice(0, 8)} format={(v) => t('insights.tools.calls', { n: v })} /> : <EmptyState text={t('insights.tools.empty')} />}
    </Card>
  );
}

/** Domain rows derived from TOOL_CALL / SAFETY_VERDICT events with a url or domain in the payload. */
function networkFromEvents(events: MonitorEvent[]): NetRow[] {
  const m = new Map<string, NetRow>();
  for (const e of events) {
    if (e.type !== 'TOOL_CALL' && e.type !== 'SAFETY_VERDICT') continue;
    const p = parsePayload(e.payload);
    let domain = (p.domain as string) ?? '';
    if (!domain && typeof p.url === 'string') { try { domain = new URL(p.url).hostname; } catch { /* not a url */ } }
    if (!domain) continue;
    const decision = (p.decision as NetRow['decision']) ?? (e.status === 'DENIED' || e.status === 'DENY' ? 'DENY' : 'ALLOW');
    const k = domain + decision;
    const row = m.get(k) ?? { domain, agent: e.agentId ?? e.sourceId, calls: 0, bytes: 0, decision };
    row.calls += 1; row.bytes += e.bytes;
    m.set(k, row);
  }
  return [...m.values()].sort((a, b) => b.calls - a.calls);
}

/** Internet access log: domains, allowed/denied by safety, data volume. */
function NetworkCard() {
  const t = useT();
  const events = useMobius((s) => s.monitorEvents);
  const rows = useMemo(() => { const r = networkFromEvents(events); return r.length || !isDemo() ? r : demoNetwork(); }, [events]);
  const denied = rows.filter((r) => r.decision !== 'ALLOW').length;
  return (
    <Card title="insights.network.title" demoId="insights-network" note={rows.length ? t('insights.network.noteCount', { n: rows.length, denied }) : t('insights.network.note')}>
      <Table<NetRow> rows={rows} rowKey={(r) => r.domain + r.decision} empty={t('insights.network.empty')} columns={[
        { key: 'd', label: t('insights.network.domain'), render: (r) => <span className="mono">{r.domain}</span> },
        { key: 'a', label: t('insights.col.agent'), render: (r) => r.agent },
        { key: 'c', label: t('insights.network.calls'), align: 'right', mono: true, render: (r) => r.calls },
        { key: 'b', label: t('insights.network.data'), align: 'right', mono: true, render: (r) => fmtBytes(r.bytes) },
        { key: 'v', label: t('insights.network.safety'), render: (r) => <Badge tone={r.decision === 'DENY' ? 'alert' : r.decision === 'ESCALATE' ? 'warn' : 'default'}>{enumLabel(r.decision)}</Badge> },
      ]} />
    </Card>
  );
}

interface AgentRow { id: string; role: string; lab: string; trigger: TriggerSpec | null; status: string; generation: number | null; score: number | null; last: string | null; watch: boolean }

/** Next-run text for a trigger. */
function nextRun(t: TriggerSpec | null): string {
  if (!t) return '–';
  if (t.kind === 'SCHEDULED') return translate('insights.agents.every', { interval: t.interval ?? '?' });
  if (t.kind === 'EVENT') return translate('insights.agents.on', { topic: t.topic ?? translate('insights.agents.event') });
  if (t.kind === 'BATCH') return translate('insights.agents.batch', { n: t.batchSize ?? '?' }) + (t.window ? ' / ' + t.window : '');
  return translate('insights.agents.onRequest');
}

/** Agent status table; monitor and scheduled agents are marked. */
function AgentsCard() {
  const t = useT();
  const agents = useMobius((s) => s.agents);
  const details = useMobius((s) => s.agentDetails);
  const genomes = useMobius((s) => s.genomes);
  const events = useMobius((s) => s.monitorEvents);
  const trees = useMobius((s) => s.evolution.trees);
  const selectAgent = useMobius((s) => s.selectAgent);
  const now = useNow(10_000);
  const rows = useMemo<AgentRow[]>(() => {
    const lastSeen = new Map<string, string>();
    events.forEach((e) => { if (e.agentId) lastSeen.set(e.agentId, e.ts); });
    const scores = new Map<string, number>();
    Object.values(trees).forEach((tr) => tr.lineages.forEach((l) => l.nodes.forEach((n) => {
      const v = Object.values(n.scores)[0];
      if (v !== undefined && n.state !== 'ROLLED_BACK') scores.set(l.agentId, v);
    })));
    return agents.map((a) => {
      const d = details[a.id];
      const g = genomes[a.id]?.at(-1);
      const trigger = g?.trigger ?? d?.genome?.trigger ?? null;
      const labs = g?.permissions.labs ?? d?.genome?.permissions.labs ?? [];
      const watch = /monitor|watch|schedul/i.test(a.role) || trigger?.kind === 'SCHEDULED';
      return { id: a.id, role: a.role, lab: labs.join(', ') || '–', trigger, status: a.status, generation: g?.generation ?? d?.genome?.generation ?? null,
        score: scores.get(a.id) ?? null, last: lastSeen.get(a.id) ?? null, watch };
    }).sort((x, y) => Number(y.watch) - Number(x.watch));
  }, [agents, details, genomes, events, trees]);
  return (
    <Card title="insights.agents.title" demoId="insights-agents" span={2} note={t('insights.agents.note', { n: rows.length, running: rows.filter((r) => r.status === 'RUNNING').length })}>
      <Table<AgentRow> rows={rows} rowKey={(r) => r.id} onRow={(r) => selectAgent(r.id)} empty={t('insights.agents.empty')} columns={[
        { key: 's', label: '', render: (r) => <StatusDot status={r.status === 'RUNNING' ? 'running' : r.status === 'FAILED' ? 'failed' : 'idle'} label={enumLabel(r.status)} /> },
        { key: 'r', label: t('insights.agents.role'), render: (r) => <span className={r.watch ? 'ins-watch' : ''}>{r.role}{r.watch && <Badge>{t('insights.agents.watch')}</Badge>}</span> },
        { key: 'l', label: t('insights.agents.lab'), render: (r) => r.lab },
        { key: 't', label: t('insights.agents.trigger'), render: (r) => <span className="mono">{r.trigger?.kind ?? '–'}</span> },
        { key: 'n', label: t('insights.agents.nextRun'), render: (r) => nextRun(r.trigger) },
        { key: 'st', label: t('insights.col.status'), render: (r) => enumLabel(r.status) },
        { key: 'g', label: t('insights.agents.gen'), align: 'right', mono: true, render: (r) => r.generation ?? '–' },
        { key: 'sc', label: t('insights.agents.score'), align: 'right', mono: true, render: (r) => (r.score === null ? '–' : r.score.toFixed(2)) },
        { key: 'la', label: t('insights.agents.lastActivity'), align: 'right', render: (r) => fmtAge(r.last, now) },
      ]} />
    </Card>
  );
}

/** Bytes moved between agents (DATA_FLOW / MESSAGE_SENT events). */
function FlowCard() {
  const t = useT();
  const events = useMobius((s) => s.monitorEvents);
  const agents = useMobius((s) => s.agents);
  const items = useMemo(() => {
    const name = (id?: string | null) => agents.find((a) => a.id === id)?.role ?? id ?? '?';
    const m = new Map<string, number>();
    events.filter((e) => (e.type === 'DATA_FLOW' || e.type === 'MESSAGE_SENT') && e.targetId).forEach((e) => {
      const k = `${name(e.agentId ?? e.sourceId)} → ${name(e.targetId)}`;
      m.set(k, (m.get(k) ?? 0) + Math.max(e.bytes, 1));
    });
    return [...m].map(([label, value]) => ({ label, value })).sort((a, b) => b.value - a.value).slice(0, 8);
  }, [events, agents]);
  return (
    <Card title="insights.flow.title" demoId="insights-flow" note={t('insights.flow.note')}>
      {items.length ? <BarList items={items} format={fmtBytes} /> : <EmptyState text={t('insights.flow.empty')} />}
    </Card>
  );
}

/** Allow / deny / escalate counts per verdict kind. */
function SafetyCard() {
  const t = useT();
  const [page] = useApi<{ items: StoredVerdict[] }>('/safety/verdicts?limit=200', { items: [] }, () => ({ items: demoVerdicts() }));
  const verdicts = page?.items ?? [];
  const incidents = useMobius((s) => s.safety.incidents);
  const byKind = useMemo(() => {
    const m = new Map<string, { ALLOW: number; DENY: number; ESCALATE: number }>();
    verdicts.forEach((v) => {
      const r = m.get(v.kind) ?? { ALLOW: 0, DENY: 0, ESCALATE: 0 };
      r[v.verdict.decision] += 1;
      m.set(v.kind, r);
    });
    return [...m];
  }, [verdicts]);
  const tot = byKind.reduce((a, [, r]) => ({ ALLOW: a.ALLOW + r.ALLOW, DENY: a.DENY + r.DENY, ESCALATE: a.ESCALATE + r.ESCALATE }), { ALLOW: 0, DENY: 0, ESCALATE: 0 });
  return (
    <Card title="insights.safety.title" demoId="insights-safety" note={t('insights.safety.note') + (incidents.length ? t('insights.safety.noteIncidents', { n: incidents.length }) : '')}>
      {byKind.length ? <>
        <div className="ins-stats">
          <Stat label={t('insights.safety.allowed')} value={tot.ALLOW} />
          <Stat label={t('insights.safety.denied')} value={tot.DENY} tone={tot.DENY ? 'alert' : undefined} />
          <Stat label={t('insights.safety.escalated')} value={tot.ESCALATE} tone={tot.ESCALATE ? 'warn' : undefined} />
        </div>
        <ul className="ins-stack">
          {byKind.map(([kind, r]) => {
            const n = r.ALLOW + r.DENY + r.ESCALATE;
            return (
              <li key={kind}>
                <span className="mono ins-ellipsis">{kind}</span>
                <span className="ins-stack__bar" aria-label={t('insights.safety.barAria', { allow: r.ALLOW, deny: r.DENY, esc: r.ESCALATE })}>
                  <span className="is-allow" style={{ flexGrow: r.ALLOW / n }} />
                  <span className="is-deny" style={{ flexGrow: r.DENY / n }} />
                  <span className="is-esc" style={{ flexGrow: r.ESCALATE / n }} />
                </span>
                <span className="mono">{n}</span>
              </li>
            );
          })}
        </ul>
      </> : <EmptyState text={t('insights.safety.empty')} />}
    </Card>
  );
}

/** Evolution summary: runs, kept and rolled back. */
function EvolutionCard() {
  const t = useT();
  const evo = useMobius((s) => s.evolution);
  const kept = evo.decisions.filter((d) => d.decision === 'KEEP');
  const rolled = evo.decisions.length - kept.length;
  const runs = Object.values(evo.runs);
  const best = kept.at(-1);
  return (
    <Card title="insights.evolution.title" demoId="insights-evolution" note={t('insights.evolution.note')}>
      {evo.decisions.length || runs.length ? <>
        <div className="ins-stats">
          <Stat label={t('insights.evolution.runs')} value={runs.length || Object.keys(evo.trees).length} sub={t('insights.evolution.running', { n: runs.filter((r) => r.status === 'RUNNING').length })} />
          <Stat label={t('insights.evolution.kept')} value={kept.length} tone={kept.length ? 'ok' : undefined} />
          <Stat label={t('insights.evolution.rolledBack')} value={rolled} />
        </div>
        {best && <p className="ins-line">{t('insights.evolution.lastKept')} <span className="mono">{best.parentScore.toFixed(2)} → {best.candidateScore.toFixed(2)}</span></p>}
        <Sparkline values={evo.decisions.map((d) => d.candidateScore)} width={240} height={28} label={t('insights.evolution.candidateScores')} />
      </> : <EmptyState text={t('insights.evolution.empty')} />}
    </Card>
  );
}

/** The /insights page. */
export function InsightsPage() {
  const t = useT();
  const usage = useMobius((s) => s.usage);
  const agents = useMobius((s) => s.agents.length);
  const events = useMobius((s) => s.monitorEvents);
  const notes = useMobius((s) => s.memoryGraph.nodes);
  const series = (type: string) => bucketize(events.filter((e) => e.type === type), (e) => e.ts, () => 1, 20, 15_000);
  const kpis = <KpiStrip items={[
    { label: t('insights.kpi.spend'), value: usage ? fmtUsd(usage.costUsd) : '—', tint: 'var(--cat-1)', sub: usage ? t('insights.usage.ofBudget', { amount: fmtUsd(usage.budgetUsd || 50) }) : undefined },
    { label: t('insights.kpi.modelCalls'), value: fmtNum(usage?.calls ?? 0), tint: 'var(--cat-2)', series: series('LLM_CALL') },
    { label: t('insights.kpi.tokens'), value: fmtNum((usage?.promptTokens ?? 0) + (usage?.completionTokens ?? 0)), tint: 'var(--cat-3)', sub: usage ? t('insights.kpi.cachedN', { n: fmtNum(usage.cachedTokens) }) : undefined },
    { label: t('insights.kpi.agents'), value: agents, tint: 'var(--kind-agent)', sub: t('insights.kpi.inRun') },
    { label: t('insights.kpi.notes'), value: fmtNum(notes.length), tint: 'var(--flow)', sub: t('insights.kpi.retracted', { n: notes.filter((n) => n.invalidated).length }) },
  ]} />;
  return (
    <Page kpis={kpis} title="insights.page.title" demoId="insights-page" summary={usage ? t('insights.page.summary', { spent: fmtUsd(usage.costUsd), budget: fmtUsd(usage.budgetUsd || 50), calls: fmtNum(usage.calls), agents }) : t('insights.page.summaryEmpty')}>
      <UsageCard />
      <EndpointsCard />
      <AgentsCard />
      <ToolsCard />
      <SafetyCard />
      <EvolutionCard />
      <NetworkCard />
      <FlowCard />
    </Page>
  );
}
