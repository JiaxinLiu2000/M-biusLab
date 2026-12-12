// Derives external metric callouts (calls, tokens, KG size, utilisation, last command) and per-link traffic from store slices.
import type { GraphView, MonitorEvent, UsageSnapshot } from '../../core/data/types';
import type { Item, Model, Stats } from './model';
import type { Traffic } from './edges';
import { translate } from '../../core/i18n';

/** Compact number: 1240 → 1.2k, 4066000 → 4.1M. */
export function fmt(n: number): string {
  if (n >= 1e6) return (n / 1e6).toFixed(1).replace(/\.0$/, '') + 'M';
  if (n >= 1e3) return (n / 1e3).toFixed(1).replace(/\.0$/, '') + 'k';
  return String(Math.round(n));
}

const FLOW_TYPES: Record<string, true> = { DATA_FLOW: true, MESSAGE_SENT: true, TOOL_CALL: true, MEMORY_READ: true, MEMORY_WRITE: true };
const WINDOW = 400;

/** Event endpoints in drawn-node ids (memory reads flow from the store to the agent). */
export function eventEnds(e: MonitorEvent, has: (id: string) => boolean, visible: (id: string) => string | null): [string | null, string | null] {
  const actor = e.agentId ?? e.sourceId;
  const [a, b] = e.type === 'MEMORY_READ' ? [e.targetId, actor] : [actor, e.targetId];
  const res = (id: string | null | undefined) => {
    if (!id) return null;
    for (const c of [id, 'person:' + id, 'machine:' + id]) { const v = visible(c); if (v && has(v)) return v; }
    return null;
  };
  return [res(a), res(b)];
}

/** Per-link traffic over the most recent events (count, bytes, last summary). */
export function trafficOf(events: MonitorEvent[], model: Model): Record<string, Traffic> {
  const ids = new Set(model.items.map((i) => i.id));
  const has = (id: string) => ids.has(id);
  const out: Record<string, Traffic> = {};
  for (const e of events.slice(-WINDOW)) {
    if (!FLOW_TYPES[e.type]) continue;
    const [a, b] = eventEnds(e, has, model.visible);
    if (!a || !b) continue;
    const link = model.pairToLink.get(a + '>' + b) ?? model.pairToLink.get(b + '>' + a);
    if (!link) continue;
    const t = (out[link] ??= { events: 0, bytes: 0, last: null });
    t.events++; t.bytes += e.bytes ?? 0; t.last = e.summary ?? t.last;
  }
  return out;
}

export interface Metric { lines: string[]; meter?: number }
const num = (v: string | number | undefined) => (typeof v === 'number' ? v : v != null && !Number.isNaN(Number(v)) ? Number(v) : undefined);
const clip = (s: string, n = 34) => (s.length > n ? s.slice(0, n - 1) + '…' : s);

/** Metric callouts keyed by item id. */
export function metricsOf(model: Model, usage: UsageSnapshot | null, graph: GraphView, events: MonitorEvent[]): Record<string, Metric> {
  const out: Record<string, Metric> = {};
  const recent = events.slice(-WINDOW);
  const toolEvents = (id: string) => recent.filter((e) => e.type === 'TOOL_CALL' && e.targetId === id);
  for (const it of model.items) {
    const m = metricOf(it, usage, graph, recent, toolEvents);
    if (m && m.lines.length) out[it.id] = m;
  }
  return out;
}

/** Callout for one item, or null when there is nothing worth annotating. */
function metricOf(it: Item, usage: UsageSnapshot | null, graph: GraphView, recent: MonitorEvent[], toolEvents: (id: string) => MonitorEvent[]): Metric | null {
  if (it.kind === 'agent') {
    if (it.agent.kind === 'MASTER') {
      const lines: string[] = [];
      if (usage) {
        lines.push(translate('canvas.metric.callsTokens', { calls: fmt(usage.calls), tokens: fmt(usage.promptTokens + usage.completionTokens) }));
        lines.push(translate('canvas.metric.cost', { cost: usage.costUsd.toFixed(2), budget: usage.budgetUsd }));
      }
      if (graph.nodes.length) lines.push(translate('canvas.metric.kg', { nodes: graph.nodes.length, links: graph.links.length }));
      return { lines };
    }
    const row = usage?.byAgent.find((r) => r.key === it.id);
    if (row) return { lines: [translate('canvas.metric.callsRate', { calls: fmt(row.calls), rate: row.callsLastMinute })] };
    const n = recent.filter((e) => e.agentId === it.id).length;
    return n ? { lines: [translate('canvas.metric.events', { n })] } : null;
  }
  if (it.kind !== 'resource') return null;
  const s: Stats = it.stats;
  switch (it.cls) {
    case 'memory': {
      const name = it.res.name.toLowerCase();
      const own = graph.nodes.filter((n) => n.groupId && name.includes(n.groupId.toLowerCase()));
      const nodes = own.length ? own : /vault|obsidian|knowledge|platform/.test(name) ? graph.nodes : [];
      const set = new Set(nodes.map((n) => n.id));
      const links = graph.links.filter((l) => set.has(l.source) || set.has(l.target)).length;
      const lines = nodes.length ? [translate('canvas.metric.notes', { notes: nodes.length, links })] : [];
      const extra = [s.vectors != null ? translate('canvas.metric.vectors', { n: fmt(num(s.vectors) ?? 0) }) : '', s.size ? String(s.size) : ''].filter(Boolean).join(' · ');
      if (extra) lines.push(extra);
      const cap = num(s.capacity);
      const meter = num(s.fill) ?? (cap ? nodes.length / cap : graph.nodes.length ? nodes.length / graph.nodes.length : undefined);
      return { lines, meter };
    }
    case 'workspace': {
      const lines = [[s.files != null ? translate('canvas.metric.files', { n: s.files }) : '', s.size ? String(s.size) : ''].filter(Boolean).join(' · ')].filter(Boolean);
      return { lines, meter: num(s.fill) };
    }
    case 'device': case 'software': {
      const ev = toolEvents(it.id);
      const util = num(s.util);
      const lines = [[util != null ? translate('canvas.metric.util', { pct: Math.round(util * 100) }) : '', ev.length ? translate('canvas.metric.cmds', { n: ev.length }) : '', s.rate ? String(s.rate) : ''].filter(Boolean).join(' · ')];
      const last = ev.length ? ev[ev.length - 1].summary : s.last ? String(s.last) : null;
      if (last) lines.push(translate('canvas.metric.last', { text: clip(last) }));
      return { lines: lines.filter(Boolean), meter: util };
    }
    case 'external': {
      const decision = it.id === 'ext:decision' || /decision/i.test(it.res.name);
      const rows = (usage?.byModel ?? []).filter((r) => /^decision/i.test(r.key) === decision);
      if (!rows.length) return null;
      const calls = rows.reduce((a, r) => a + r.calls, 0);
      const perMin = rows.reduce((a, r) => a + r.callsLastMinute, 0);
      const tok = rows.reduce((a, r) => a + r.promptTokens + r.completionTokens, 0);
      return { lines: [translate('canvas.metric.callsRate', { calls: fmt(calls), rate: perMin }), translate(rows.length === 1 ? 'canvas.metric.tokensModels.one' : 'canvas.metric.tokensModels.other', { tokens: fmt(tok), n: rows.length })] };
    }
    default: {
      const n = toolEvents(it.id).length;
      return n ? { lines: [translate('canvas.metric.toolCalls', { n })] } : null;
    }
  }
}
