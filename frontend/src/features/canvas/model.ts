// Pure graph model: turns store slices into canvas items (master, agents, labs, devices, stores, tools, endpoints, people, machines) and links.
import type {
  CanvasAgent, CanvasGroup, CanvasPermission, CanvasResource, ClusterNode, CouncilDecision, DeviceInfo, Genome, LabTool, Researcher, UsageSnapshot,
} from '../../core/data/types';
import type { Topology } from '../../core/data/source';
import { translate } from '../../core/i18n';

export type LayerId = 'hierarchy' | 'flow' | 'resources' | 'people' | 'machines' | 'metrics';
export const LAYERS: { id: LayerId }[] = [
  { id: 'hierarchy' }, { id: 'flow' }, { id: 'resources' }, { id: 'people' }, { id: 'machines' }, { id: 'metrics' },
];
export type GroupBy = 'lab' | 'role' | 'none';

/** Visual class of a resource: decides its shape, size and kind colour. */
export type ResClass = 'device' | 'software' | 'memory' | 'workspace' | 'tool' | 'external';
export type Trigger = 'ON_DEMAND' | 'SCHEDULED' | 'EVENT' | 'BATCH';
/** Optional demo/backend stats attached to a resource or device (`stats` field, frontend-additive). */
export type Stats = Record<string, string | number>;

/** One node on the canvas. */
export type Item =
  | { kind: 'agent'; id: string; agent: CanvasAgent; group: string | null; cat: number; trigger: Trigger; tools: string[]; placeholder?: boolean; council?: CouncilSeat[]; goal?: string | null }
  | { kind: 'group'; id: string; name: string; groupKind: CanvasGroup['kind'] | 'ROLE'; members: number; bay: number; cat: number; manager: string | null; collapsed: boolean; shared: string[] }
  | { kind: 'resource'; id: string; res: CanvasResource; cls: ResClass; stats: Stats }
  | { kind: 'person'; id: string; person: Researcher }
  | { kind: 'machine'; id: string; machine: ClusterNode };

/** One council seat on the master hub (latest vote when known). */
export interface CouncilSeat { name: string; vote: 'APPROVE' | 'REJECT' | 'ABSTAIN' | null }

/** One link between two items; `cls` colours usage links by the resource they reach. */
export interface Link {
  id: string; kind: 'hierarchy' | 'flow' | 'use' | 'presence'; source: string; target: string;
  label?: string; async?: boolean; access?: CanvasPermission['access']; cls?: ResClass;
}

export interface Model { items: Item[]; links: Link[]; neighbors: Map<string, Set<string>>; pairToLink: Map<string, string>; visible: (id: string) => string | null }

export interface ModelInput {
  agents: CanvasAgent[]; topology: Topology; devices: DeviceInfo[]; labTools: LabTool[];
  clusterNodes: ClusterNode[]; researchers: Researcher[]; genomes: Record<string, Genome[]>;
  usage: UsageSnapshot | null; council: CouncilDecision[]; goal: string | null;
}

/** Placeholder master shown when the live project has no agents yet. */
export const PLACEHOLDER_MASTER: CanvasAgent = { id: 'master', role: 'Master', kind: 'MASTER', lifecycle: 'ACTIVE', status: 'IDLE', iconId: 'agent', parentAgentId: null };
const DEFAULT_SEATS = ['Planner', 'Critic', 'Safety', 'Referee', 'Scribe'];

/** Display label for a backend enum value (`canvas.<prefix>.<value>`); falls back to the raw value when untranslated. */
export function enumLabel(prefix: string, raw: string, fallback = raw.toLowerCase().replace(/_/g, ' ')): string {
  const key = `canvas.${prefix}.${raw.toLowerCase()}`;
  const s = translate(key);
  return s === key ? fallback : s;
}

/** Activation label for topology edges, e.g. "2 of N · async" (the default "each" policy shows nothing). */
function activationLabel(e: Topology['edges'][number]) {
  const a = e.activation;
  let s = '';
  if (a?.kind === 'K_OF_N') s = translate('canvas.act.kOfN', { k: a.k });
  else if (a?.kind === 'BATCH') s = a.window ? translate('canvas.act.batchWindow', { size: a.batchSize, window: a.window }) : translate('canvas.act.batch', { size: a.batchSize });
  else if (a && a.kind !== 'EACH') s = a.kind.toLowerCase();
  return [s, e.async ? translate('canvas.act.async') : ''].filter(Boolean).join(' · ');
}

/** Resource class from its type and (for devices) the device kind. */
function classOf(r: CanvasResource): ResClass {
  if (r.type === 'MEMORY') return 'memory';
  if (r.type === 'WORKSPACE') return 'workspace';
  if (r.type === 'LAB_TOOL') return 'tool';
  if (r.type === 'SERVICE') return 'external';
  const k = (r.deviceKind ?? '').toUpperCase();
  return k === 'DATABASE' ? 'memory' : /SOFTWARE|BROWSER|SERVICE/.test(k) ? 'software' : 'device';
}

/** Readable tool label (`python_sandbox` → `python sandbox`). */
const toolLabel = (s: string) => s.replace(/[_.]+/g, ' ').trim();

/** Builds items and links; layers only filter what is shown, collapsed labs fold their members into the region. */
export function buildModel(input: ModelInput, groupBy: GroupBy, layers: Set<LayerId>, collapsed: Set<string>): Model {
  const items: Item[] = [];
  const links: Link[] = [];
  const agents = input.agents.length ? input.agents : [PLACEHOLDER_MASTER];
  const placeholder = !input.agents.length;
  const groups = input.topology.groups ?? [];
  const groupIds = new Set<string>();
  const catOf = new Map<string, number>();

  // per-agent genome facts: trigger and tools (tools every agent has move to the lab header)
  const genome = (id: string) => { const g = input.genomes[id]; return g?.length ? g[g.length - 1] : null; };
  const toolsOf = new Map<string, string[]>();
  for (const a of agents) {
    const g = genome(a.id);
    if (!g) continue;
    const t = [...g.nodes.filter((n) => n.kind === 'CODE').map((n) => n.moduleId), ...g.permissions.tools];
    toolsOf.set(a.id, [...new Set(t)]);
  }
  const withTools = [...toolsOf.values()];
  const ubiquitous = new Set(withTools.length > 1 ? withTools[0].filter((t) => withTools.every((l) => l.includes(t))) : []);

  // groups
  const managerOf = new Map<string, string | null>();
  if (groupBy === 'lab') {
    for (const g of groups) {
      const members = agents.filter((a) => a.groupId === g.id);
      if (!members.length) continue;
      const gid = 'g:' + g.id;
      const cat = (groupIds.size % 6) + 1;
      const mgr = g.managerAgentId ? agents.find((a) => a.id === g.managerAgentId)?.role ?? null : null;
      items.push({ kind: 'group', id: gid, name: g.name, groupKind: g.kind, members: members.length, bay: groupIds.size, cat, manager: mgr, collapsed: collapsed.has(gid), shared: [...ubiquitous].map(toolLabel) });
      groupIds.add(g.id); catOf.set(gid, cat); managerOf.set(gid, g.managerAgentId ?? null);
    }
  } else if (groupBy === 'role') {
    const roles = [...new Set(agents.filter((a) => a.kind === 'SUB').map((a) => a.role))];
    for (const r of roles) {
      const n = agents.filter((a) => a.role === r).length;
      if (n < 2) continue;
      const gid = 'g:role:' + r;
      const cat = (groupIds.size % 6) + 1;
      items.push({ kind: 'group', id: gid, name: r, groupKind: 'ROLE', members: n, bay: groupIds.size, cat, manager: null, collapsed: collapsed.has(gid), shared: [] });
      groupIds.add('role:' + r); catOf.set(gid, cat);
    }
  }
  const groupOf = (a: CanvasAgent) => {
    if (groupBy === 'lab' && a.groupId && groupIds.has(a.groupId)) return 'g:' + a.groupId;
    if (groupBy === 'role' && a.kind === 'SUB' && groupIds.has('role:' + a.role)) return 'g:role:' + a.role;
    return null;
  };
  const agentGroup = new Map<string, string | null>();
  for (const a of agents) agentGroup.set(a.id, groupOf(a));
  /** Drawn node for an id: members of a collapsed lab fold into the lab region. */
  const visible = (id: string): string | null => {
    const g = agentGroup.get(id);
    return g && collapsed.has(g) ? g : id;
  };

  // council seats on the master: latest decision's members and votes, else the default five
  const last = input.council.length ? input.council[input.council.length - 1] : null;
  const seats: CouncilSeat[] = (last?.votes.length ? last.votes.map((v) => ({ name: v.member, vote: v.vote })) : []).slice(0, 5);
  for (const n of DEFAULT_SEATS) if (seats.length < 5 && !seats.some((s) => s.name === n)) seats.push({ name: n, vote: null });

  const master = agents.find((a) => a.kind === 'MASTER') ?? agents[0];
  for (const a of agents) {
    const group = agentGroup.get(a.id) ?? null;
    if (group && collapsed.has(group)) continue;
    const g = genome(a.id);
    const trig = (g?.trigger.kind ?? (a as CanvasAgent & { trigger?: Trigger }).trigger ?? 'ON_DEMAND') as Trigger;
    const tools = (toolsOf.get(a.id) ?? []).filter((t) => !ubiquitous.has(t)).map(toolLabel);
    items.push({
      kind: 'agent', id: a.id, agent: a, group, cat: group ? catOf.get(group) ?? 0 : 0, trigger: trig, tools, placeholder,
      ...(a.id === master.id ? { council: seats, goal: input.goal } : {}),
    });
  }

  // links; pairToLink maps every original (source>target) pair to the drawn link it travels on
  const seen = new Set<string>();
  const pairToLink = new Map<string, string>();
  const add = (l: Link, pairs: string[] = []) => {
    const s = visible(l.source);
    const t = visible(l.target);
    if (!s || !t || s === t) return;
    const id = s === l.source && t === l.target ? l.id : `${l.kind}:${s}>${t}`;
    for (const p of [l.source + '>' + l.target, ...pairs]) if (!pairToLink.has(p) || l.kind === 'flow') pairToLink.set(p, id);
    if (seen.has(id)) return;
    seen.add(id);
    links.push({ ...l, id, source: s, target: t });
  };
  const agentIds = new Set(agents.map((a) => a.id));
  // hierarchy: a parent outside the lab links once to the lab region; inside the lab it links to the member
  const hier = (p: string, c: string) => {
    const g = agentGroup.get(c);
    if (g && agentGroup.get(p) !== g && groupBy === 'lab') add({ id: `h:${p}>${g}`, kind: 'hierarchy', source: p, target: g }, [p + '>' + c]);
    else add({ id: `h:${p}>${c}`, kind: 'hierarchy', source: p, target: c });
  };
  for (const e of input.topology.edges) {
    for (const f of e.from) for (const t of e.to) {
      if (!agentIds.has(f) && !agentIds.has(t)) continue;
      if (e.type === 'HIERARCHY') hier(f, t);
      else add({ id: `f:${e.id}:${f}>${t}`, kind: 'flow', source: f, target: t, label: activationLabel(e), async: e.async });
    }
  }
  for (const a of agents) if (a.parentAgentId && agentIds.has(a.parentAgentId)) hier(a.parentAgentId, a.id);
  // a lab manager inside the lab replaces the master → lab link with master → manager
  for (const [gid, mgr] of managerOf) if (mgr && agentIds.has(mgr)) seen.delete(`h:${master.id}>${gid}`);
  for (let i = links.length - 1; i >= 0; i--) if (links[i].kind === 'hierarchy' && !seen.has(links[i].id)) links.splice(i, 1);

  // resources (topology + devices + lab tools + usage-derived AI endpoints, dedup by id)
  if (layers.has('resources')) {
    const res = new Map<string, CanvasResource & { stats?: Stats }>();
    // Backend canvas resources name devices `device:<id>`; the device list uses the bare id. Key both by the bare id.
    const key = (r: CanvasResource) => (r.type === 'DEVICE' && r.id.startsWith('device:') ? r.id.slice('device:'.length) : r.id);
    for (const r of input.topology.resources) res.set(key(r), { ...r, id: key(r) });
    for (const d of input.devices as (DeviceInfo & { stats?: Stats })[]) {
      const prev = res.get(d.id);
      res.set(d.id, { ...prev, id: d.id, type: 'DEVICE', name: d.name, iconId: d.iconId ?? prev?.iconId, deviceKind: String(d.kind), status: d.status, description: d.driver, stats: { ...prev?.stats, ...d.stats } });
    }
    for (const t of input.labTools) if (!res.has(t.id)) res.set(t.id, { id: t.id, type: 'LAB_TOOL', name: t.name, iconId: t.iconId, description: t.description });
    const models = input.usage?.byModel ?? [];
    const hasService = (re: RegExp) => [...res.values()].some((r) => r.type === 'SERVICE' && re.test(r.name));
    const llm = models.filter((m) => !/^decision/i.test(m.key));
    if (llm.length && !hasService(/claude|model/i)) res.set('ext:models', { id: 'ext:models', type: 'SERVICE', name: translate('canvas.res.models'), description: translate(llm.length === 1 ? 'canvas.res.modelsDesc.one' : 'canvas.res.modelsDesc.other', { n: llm.length }), iconId: 'link', status: 'ok' });
    if (models.some((m) => /^decision/i.test(m.key)) && !hasService(/decision/i)) res.set('ext:decision', { id: 'ext:decision', type: 'SERVICE', name: translate('canvas.res.decision'), description: translate('canvas.res.decisionDesc'), iconId: 'decisions', status: 'ok' });
    for (const r of res.values()) items.push({ kind: 'resource', id: r.id, res: r, cls: classOf(r), stats: r.stats ?? {} });
    const perms: CanvasPermission[] = input.topology.permissions.map((p) => ({ ...p }));
    for (const d of input.devices) for (const a of d.grantedAgentIds) perms.push({ agentId: a, resourceId: d.id, access: 'USE' });
    for (const p of perms) if (p.resourceId.startsWith('device:')) p.resourceId = p.resourceId.slice('device:'.length);
    const used = new Set<string>();
    const live = perms.filter((p) => agentIds.has(p.agentId) && res.has(p.resourceId));
    // two or more members of one lab using the same resource link once from the lab region
    const labUsers = new Map<string, string[]>();
    for (const p of live) { const g = agentGroup.get(p.agentId); if (g) { const k = g + '|' + p.resourceId; labUsers.set(k, [...(labUsers.get(k) ?? []), p.agentId]); } }
    for (const p of live) {
      used.add(p.resourceId);
      const g = agentGroup.get(p.agentId);
      const bundle = g && (labUsers.get(g + '|' + p.resourceId)?.length ?? 0) > 1;
      const src = bundle ? g! : p.agentId;
      add({ id: `p:${src}>${p.resourceId}`, kind: 'use', source: src, target: p.resourceId, access: p.access, cls: classOf(res.get(p.resourceId)!) }, bundle ? [p.agentId + '>' + p.resourceId] : []);
    }
    // endpoints nobody is wired to are reached through the master
    for (const r of res.values()) if (r.type === 'SERVICE' && !used.has(r.id)) add({ id: `p:${master.id}>${r.id}`, kind: 'use', source: master.id, target: r.id, access: 'USE', cls: 'external' });
  }
  if (layers.has('people')) for (const r of input.researchers) {
    items.push({ kind: 'person', id: 'person:' + r.id, person: r });
    add({ id: `u:${r.id}`, kind: 'presence', source: 'person:' + r.id, target: master.id });
  }
  if (layers.has('machines')) for (const m of input.clusterNodes) items.push({ kind: 'machine', id: 'machine:' + m.id, machine: m });

  // neighbour index for hover highlight
  const neighbors = new Map<string, Set<string>>();
  const nb = (a: string, b: string) => { let s = neighbors.get(a); if (!s) neighbors.set(a, (s = new Set())); s.add(b); };
  for (const l of links) { nb(l.source, l.target); nb(l.target, l.source); }
  return { items, links, neighbors, pairToLink, visible };
}

/** Node box size used by layout and rendering. */
export function itemSize(it: Item): { w: number; h: number } {
  switch (it.kind) {
    case 'agent': return it.agent.kind === 'MASTER' ? { w: 300, h: 128 } : { w: 228, h: 84 };
    case 'resource':
      switch (it.cls) {
        case 'device': case 'software': return { w: 208, h: 156 };
        case 'memory': return { w: 176, h: 112 };
        case 'workspace': return { w: 176, h: 96 };
        case 'tool': return { w: 156, h: 30 };
        default: return { w: 184, h: 60 };
      }
    case 'person': return { w: 172, h: 40 };
    case 'machine': return { w: 184, h: 56 };
    default: return { w: 0, h: 0 };
  }
}
