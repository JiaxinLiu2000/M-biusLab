// LiveSource: REST reads/commands against the backend plus the /api/monitor/stream SSE feed.
import { EMPTY_DATA, type DataSource, type DataState, type SourceMsg } from './source';
import { api, apiOr, currentResearcher, setResearcherHeader } from './http';
import {
  EVENT_TYPES, type AgentDetail, type CanvasView, type ClusterNode, type CouncilDecision, type DesignVersion, type DeviceInfo,
  type EvolutionDecision, type EvolutionTree, type Genome, type GraphView, type HaltState, type MonitorEvent, type Project,
  type ProjectMessage, type Researcher, type SafetyIncident, type TaskItem, type UiDoc, type ThemeContent, type LayoutContent,
  type UsageSnapshot, type UserDecision,
} from './types';

/** Event types that change persisted state and trigger a debounced reload. */
const RELOAD_ON = new Set(['STATE_CHANGE', 'SAFETY_VERDICT', 'USER_ESCALATION', 'EVOLUTION', 'MESSAGE_SENT', 'DECISION', 'TASK_END', 'TASK_FAIL']);

/** Groups messages by researcher id ('user' when unknown). */
export function groupChat(msgs: ProjectMessage[]): Record<string, ProjectMessage[]> {
  const out: Record<string, ProjectMessage[]> = {};
  for (const m of msgs) (out[m.researcherId ?? 'user'] ??= []).push(m);
  return out;
}

/** Backend-backed data source. */
export class LiveSource implements DataSource {
  readonly kind = 'live' as const;
  private listeners = new Set<(m: SourceMsg) => void>();
  private es: EventSource | null = null;
  private projectId: string | null = null;
  private reloadTimer = 0;

  private emit(m: SourceMsg) {
    this.listeners.forEach((l) => l(m));
  }

  async load(projectId: string | null): Promise<Partial<DataState>> {
    const projects = await apiOr<Project[]>('/projects', []);
    const project = projects.find((p) => p.id === projectId) ?? projects[0] ?? null;
    this.projectId = project?.id ?? null;
    const pid = project?.id;
    const [canvas, tasks, decisions, msgs, usage, graph, devices, events, incidents, halt, researchers, me, nodes, theme, layout, council, design, tree, evoDecisions] = await Promise.all([
      pid ? apiOr<CanvasView | null>('/canvas/' + pid, null) : null,
      project ? apiOr<TaskItem[]>('/tasks/' + project.boardId, []) : [],
      apiOr<UserDecision[]>('/decisions/open', []),
      pid ? apiOr<ProjectMessage[]>('/projects/' + pid + '/messages', []) : [],
      apiOr<UsageSnapshot | null>('/usage', null),
      apiOr<GraphView>('/memory/graph', { nodes: [], links: [] }),
      apiOr<DeviceInfo[]>('/devices', []),
      apiOr<MonitorEvent[]>('/monitor/recent?limit=300', []),
      pid ? apiOr<SafetyIncident[]>('/safety/incidents?projectId=' + pid + '&limit=50', []) : [],
      pid ? apiOr<HaltState | null>('/safety/halt/' + pid, null) : null,
      apiOr<Researcher[]>('/researchers', []),
      apiOr<Researcher | null>('/researchers/me', null),
      apiOr<ClusterNode[]>('/cluster/nodes', []),
      apiOr<UiDoc<ThemeContent> | null>('/ui/theme', null),
      apiOr<UiDoc<LayoutContent> | null>('/ui/layout', null),
      pid ? apiOr<CouncilDecision[]>('/projects/' + pid + '/council', []) : [],
      pid ? apiOr<DesignVersion | null>('/projects/' + pid + '/design', null) : null,
      // The project is its own goal, so its tree is part of the project's state: the evolution views would
      // otherwise stay empty until a run is started in this session.
      pid ? apiOr<EvolutionTree | null>('/evolution/' + pid + '/tree', null) : null,
      pid ? apiOr<EvolutionDecision[]>('/evolution/' + pid + '/decisions', []) : [],
    ]);
    return {
      projects, currentProjectId: this.projectId,
      agents: canvas?.agents ?? [],
      topology: canvas
        ? { edges: canvas.edges, resources: canvas.resources, permissions: canvas.permissions, recentMessages: canvas.recentMessages }
        : EMPTY_DATA.topology,
      labTools: (canvas?.resources ?? []).filter((r) => r.type === 'LAB_TOOL').map((r) => ({ id: r.id, name: r.name, description: r.description, iconId: r.iconId })),
      tasks, decisions, chat: groupChat(msgs), usage, memoryGraph: graph, devices, monitorEvents: events,
      evolution: { trees: tree && pid ? { [pid]: tree } : {}, decisions: evoDecisions ?? [], runs: {} },
      safety: { incidents, halt }, researchers, meId: me?.id ?? currentResearcher(), clusterNodes: nodes, theme, layout, council, design,
    };
  }

  async loadAgent(agentId: string) {
    const [detail, genomes] = await Promise.all([
      apiOr<AgentDetail | null>('/agents/' + agentId, null),
      apiOr<Genome[]>('/agents/' + agentId + '/genomes', []),
    ]);
    return { detail, genomes };
  }

  async loadEvolution(goalId: string) {
    const [tree, decisions] = await Promise.all([
      apiOr<EvolutionTree | null>('/evolution/' + goalId + '/tree', null),
      apiOr<EvolutionDecision[]>('/evolution/' + goalId + '/decisions', []),
    ]);
    return { tree, decisions };
  }

  createProject(name: string, rootFolder: string) {
    return api<Project>('/projects', { body: { name, rootFolder } });
  }
  sendMessage(projectId: string, text: string) {
    return api<ProjectMessage[]>('/projects/' + projectId + '/messages', { body: { text } });
  }
  answerDecision(id: string, answer: string) {
    return api<UserDecision>('/decisions/' + id + '/answer', { body: { answer } });
  }
  deploy(projectId: string, holdMillis: number) {
    return api<import('./types').DeployResult>('/projects/' + projectId + '/deploy', { body: { holdMillis } });
  }
  startEvolution(req: import('./types').EvolutionRequest) {
    return api<{ runId: string }>('/evolution/start', { body: req });
  }
  ackIncident(id: string, note?: string) {
    return api<SafetyIncident>('/safety/incidents/' + id + '/ack', { body: { note } });
  }
  halt(projectId: string, reason: string) {
    return api<HaltState>('/safety/halt/' + projectId, { body: { reason } });
  }
  resume(projectId: string, note?: string) {
    return api<HaltState>('/safety/halt/' + projectId + '/resume', { body: { note } });
  }
  setResearcher(id: string) {
    setResearcherHeader(id);
    if (this.es) this.connect();
  }

  /** Opens the SSE stream (one listener per event type, auto-reconnect). */
  private connect() {
    this.es?.close();
    this.emit({ type: 'status', status: 'connecting' });
    const es = new EventSource('/api/monitor/stream?researcher=' + encodeURIComponent(currentResearcher()));
    this.es = es;
    es.onopen = () => this.emit({ type: 'status', status: 'live' });
    es.onerror = () => this.emit({ type: 'status', status: es.readyState === EventSource.CLOSED ? 'offline' : 'connecting' });
    const onEvent = (raw: MessageEvent) => {
      let ev: MonitorEvent;
      try { ev = JSON.parse(raw.data); } catch { return; }
      this.emit({ type: 'event', event: ev });
      if (RELOAD_ON.has(ev.type)) this.scheduleReload();
    };
    EVENT_TYPES.forEach((t) => es.addEventListener(t, onEvent as EventListener));
  }

  private scheduleReload() {
    clearTimeout(this.reloadTimer);
    this.reloadTimer = window.setTimeout(async () => {
      const patch = await this.load(this.projectId);
      delete patch.monitorEvents; // the stream already appended them
      this.emit({ type: 'patch', patch });
    }, 700);
  }

  subscribe(listener: (m: SourceMsg) => void) {
    this.listeners.add(listener);
    if (!this.es) this.connect();
    return () => {
      this.listeners.delete(listener);
      if (!this.listeners.size) {
        this.es?.close();
        this.es = null;
      }
    };
  }
}
