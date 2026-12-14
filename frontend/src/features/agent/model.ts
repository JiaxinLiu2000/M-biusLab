// Derivations for the agent feature: genomes, lineages, gene history, diffs, live flow activity and icon bindings.
import { useEffect, useMemo, useState } from 'react';
import { useMobius, source } from '../../core/data';
import { translate } from '../../core/i18n';
import type { EvolutionDecision, Genome, Lineage, NodeGene, TreeNode } from '../../core/data/types';

export type AgentTab = 'workflow' | 'evolution' | 'versions' | 'memory' | 'permissions' | 'council';
export const TABS: { id: AgentTab; labelKey: string; masterOnly?: boolean }[] = [
  { id: 'workflow', labelKey: 'agent.tab.workflow' },
  { id: 'evolution', labelKey: 'agent.tab.evolution' },
  { id: 'versions', labelKey: 'agent.tab.versions' },
  { id: 'memory', labelKey: 'agent.tab.memory' },
  { id: 'permissions', labelKey: 'agent.tab.permissions' },
  { id: 'council', labelKey: 'agent.tab.council', masterOnly: true },
];

/** Display label of a backend enum value (raw value stays in data); falls back to the lower-cased value. */
export function enumLabel(group: string, value: string): string {
  const key = `agent.enum.${group}.${value.toLowerCase()}`;
  const text = translate(key);
  return text === key ? value.toLowerCase().replace(/_/g, ' ') : text;
}

/** Graph shape shared by genomes and the AgentDetail genome. */
export type GraphGenome = Pick<Genome, 'id' | 'generation' | 'nodes' | 'edges' | 'params' | 'models'>;

/** Prompt segments carried in a node's config (`config.prompt`). */
export interface PromptInfo { segments: { text: string; stable: boolean }[]; invocations: number }

/** Reads `config.prompt` when present. */
export function promptOf(n: NodeGene): PromptInfo | null {
  const p = n.config?.prompt as PromptInfo | undefined;
  return p && Array.isArray(p.segments) ? p : null;
}

/** Parses `/agent/<id>/<tab>` from the route. */
export function parseAgentRoute(route: string): { id: string | null; tab: AgentTab } {
  const [, , id, tab] = route.split('/');
  const t = TABS.find((x) => x.id === tab)?.id ?? 'workflow';
  return { id: id ? decodeURIComponent(id) : null, tab: t };
}

/** Path of the agent workspace route. */
export const agentPath = (id: string, tab: AgentTab = 'workflow') => `/agent/${encodeURIComponent(id)}/${tab}`;

/** All genomes of an agent, sorted by generation, with the detail genome as fallback. */
export function useAgentGenomes(agentId: string | null): Genome[] {
  const list = useMobius((s) => (agentId ? s.genomes[agentId] : undefined));
  const detail = useMobius((s) => (agentId ? s.agentDetails[agentId] : undefined));
  return useMemo(() => {
    if (list && list.length) return [...list].sort((a, b) => a.generation - b.generation);
    if (detail?.genome) {
      const g = detail.genome;
      return [{ ...g, agentId: detail.agent.id, lineageId: detail.lineage[0]?.lineageId ?? '', parentId: null, state: 'ACTIVE' } as Genome];
    }
    return [];
  }, [list, detail]);
}

/**
 * Lineages of every evolution tree, optionally filtered to one agent. The backend returns one lineage per run, and
 * a goal accumulates a run per attempt, so runs of the same lineage are merged into one tree (genomes deduplicated,
 * the record carrying a decision wins). Without this an agent with 27 runs renders 27 identical objective tabs and
 * 27 copies of the same tree.
 */
export function useLineages(agentId?: string | null): Lineage[] {
  const trees = useMobius((s) => s.evolution.trees);
  return useMemo(() => {
    const all = Object.values(trees).flatMap((t) => t.lineages);
    const mine = agentId ? all.filter((l) => l.agentId === agentId) : all;
    const byLineage = new Map<string, Lineage>();
    for (const l of mine) {
      const prev = byLineage.get(l.lineageId);
      if (!prev) {
        byLineage.set(l.lineageId, { ...l, nodes: [...l.nodes] });
        continue;
      }
      const nodes = new Map(prev.nodes.map((n) => [n.genomeId, n]));
      for (const n of l.nodes) {
        const have = nodes.get(n.genomeId);
        if (!have || (!have.decision && n.decision)) nodes.set(n.genomeId, n);
      }
      // the newest run decides the status shown for the lineage
      byLineage.set(l.lineageId, { ...l, nodes: [...nodes.values()] });
    }
    return [...byLineage.values()];
  }, [trees, agentId]);
}

/** Total score of a tree node (`total` key, else the mean of all scores). */
export function totalScore(n: TreeNode | undefined): number | null {
  if (!n) return null;
  if (typeof n.scores.total === 'number') return n.scores.total;
  const v = Object.values(n.scores);
  return v.length ? v.reduce((a, b) => a + b, 0) / v.length : null;
}

/** Index of tree nodes by genome id across lineages. */
export function useTreeIndex(lineages: Lineage[]) {
  return useMemo(() => {
    const m = new Map<string, TreeNode>();
    lineages.forEach((l) => l.nodes.forEach((n) => m.set(n.genomeId, n)));
    return m;
  }, [lineages]);
}

/** Latest evolution decision for a candidate genome. */
export function useDecisionFor(): (genomeId: string) => EvolutionDecision | undefined {
  const decisions = useMobius((s) => s.evolution.decisions);
  return useMemo(() => {
    const m = new Map<string, EvolutionDecision>();
    decisions.forEach((d) => m.set(d.candidateId, d));
    return (id: string) => m.get(id);
  }, [decisions]);
}

/** Stable JSON string for change detection. */
const sig = (n: NodeGene) => JSON.stringify([n.moduleId, n.moduleVersion, n.kind, n.promptKey, n.promptVersion, n.config]);

export interface GeneEvent { genomeId: string; generation: number; change: 'added' | 'changed' | 'removed'; score: number | null; detail: string; state: string }

/** History of one gene across an agent's genomes (added / changed / removed with the score at that time). */
export function geneHistory(genomes: Genome[], geneId: string, scoreOf: (id: string) => number | null): GeneEvent[] {
  const out: GeneEvent[] = [];
  let prev: NodeGene | undefined;
  genomes.forEach((g, i) => {
    const cur = g.nodes.find((n) => n.geneId === geneId);
    const base = { genomeId: g.id, generation: g.generation, score: scoreOf(g.id), state: g.state };
    if (cur && (i === 0 || !prev)) out.push({ ...base, change: 'added', detail: `${cur.moduleId} v${cur.moduleVersion}` });
    else if (cur && prev && sig(cur) !== sig(prev)) out.push({ ...base, change: 'changed', detail: describeChange(prev, cur) });
    else if (!cur && prev) out.push({ ...base, change: 'removed', detail: translate('agent.gene.removed', { module: prev.moduleId }) });
    prev = cur;
  });
  return out;
}

/** Short description of what changed between two versions of a gene. */
export function describeChange(a: NodeGene, b: NodeGene): string {
  const parts: string[] = [];
  if (a.moduleVersion !== b.moduleVersion || a.moduleId !== b.moduleId) parts.push(translate('agent.change.module', { from: `${a.moduleId} v${a.moduleVersion}`, to: `${b.moduleId} v${b.moduleVersion}` }));
  if (a.promptVersion !== b.promptVersion) parts.push(translate('agent.change.prompt', { from: a.promptVersion ?? '-', to: b.promptVersion ?? '-' }));
  const keys = new Set([...Object.keys(a.config ?? {}), ...Object.keys(b.config ?? {})]);
  keys.forEach((k) => {
    if (k === 'prompt') return;
    if (JSON.stringify(a.config?.[k]) !== JSON.stringify(b.config?.[k])) parts.push(`${k} ${fmtVal(a.config?.[k])} → ${fmtVal(b.config?.[k])}`);
  });
  return parts.join(translate('agent.change.sep')) || translate('agent.change.config');
}

/** Compact value rendering for diffs. */
export function fmtVal(v: unknown): string {
  if (v === undefined) return '–';
  const s = typeof v === 'string' ? v : JSON.stringify(v);
  return s.length > 40 ? s.slice(0, 39) + '…' : s;
}

export type DiffMark = 'added' | 'removed' | 'changed' | 'same';

/** Per-gene diff between two genomes (keyed by geneId; removed genes come from `a`). */
export function diffGenomes(a: GraphGenome, b: GraphGenome): Map<string, DiffMark> {
  const m = new Map<string, DiffMark>();
  const am = new Map(a.nodes.map((n) => [n.geneId, n]));
  const bm = new Map(b.nodes.map((n) => [n.geneId, n]));
  bm.forEach((n, id) => m.set(id, !am.has(id) ? 'added' : sig(am.get(id)!) !== sig(n) ? 'changed' : 'same'));
  am.forEach((_, id) => { if (!bm.has(id)) m.set(id, 'removed'); });
  return m;
}

/** Ticking clock (ms) for time-windowed live state. */
export function useNow(intervalMs = 400) {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const t = setInterval(() => setNow(Date.now()), intervalMs);
    return () => clearInterval(t);
  }, [intervalMs]);
  return now;
}

/** Live flow state for an agent's workflow from monitor events (`sourceId = agentId/geneId`). */
export function useFlow(agentId: string | null, windowMs = 2600) {
  const events = useMobius((s) => s.monitorEvents);
  const now = useNow();
  return useMemo(() => {
    const activeNodes = new Set<string>();
    const activeEdges = new Set<string>();
    const failed = new Set<string>();
    const series = new Map<string, number[]>();
    if (!agentId) return { activeNodes, activeEdges, failed, series };
    const prefix = agentId + '/';
    for (const e of events) {
      if (!e.sourceId.startsWith(prefix)) continue;
      const gene = e.sourceId.slice(prefix.length);
      const age = now - Date.parse(e.ts);
      const arr = series.get(gene) ?? [];
      arr.push(e.latencyMs);
      series.set(gene, arr.slice(-24));
      if (age > windowMs || age < -60000) continue;
      activeNodes.add(gene);
      if (e.status === 'FAILED' || e.type === 'TASK_FAIL') failed.add(gene);
      if (e.targetId?.startsWith(prefix)) activeEdges.add(`${gene}->${e.targetId.slice(prefix.length)}`);
    }
    return { activeNodes, activeEdges, failed, series };
  }, [events, now, agentId, windowMs]);
}

let bindingCache: Promise<Map<string, string>> | null = null;

/** Icon bindings for nodes (`node:agentId/geneId`) and modules (`module:moduleId`); empty in demo mode or on error. */
export function useBindings(): Map<string, string> {
  const [m, setM] = useState<Map<string, string>>(new Map());
  useEffect(() => {
    if (source.kind !== 'live') return;
    bindingCache ??= Promise.all(['node', 'module'].map((t) =>
      fetch('/api/visual/bindings?entityType=' + t).then((r) => (r.ok ? r.json() : [])).catch(() => []),
    )).then((lists: { entityType: string; entityId: string; iconId: string }[][]) =>
      new Map(lists.flat().map((b) => [`${b.entityType}:${b.entityId}`, b.iconId])));
    let alive = true;
    void bindingCache.then((x) => alive && setM(x));
    return () => { alive = false; };
  }, []);
  return m;
}

/** Formats a 0..1 score. */
export const fmtScore = (v: number | null | undefined) => (v === null || v === undefined ? '–' : v.toFixed(2));
/** Formats a signed delta. */
export const fmtDelta = (v: number) => (v >= 0 ? '+' : '−') + Math.abs(v).toFixed(2);
