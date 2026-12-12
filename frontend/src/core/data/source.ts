// DataSource contract shared by LiveSource (REST + SSE) and DemoSource (in-memory scenario world).
import type {
  AgentDetail, CanvasAgent, CanvasEdge, CanvasPermission, CanvasResource, AgentMessage, ClusterNode, CouncilDecision,
  DeployResult, DesignVersion, DeviceInfo, EvolutionDecision, EvolutionRequest, EvolutionStatus, EvolutionTree, Genome,
  GraphView, HaltState, LabTool, MonitorEvent, Project, ProjectMessage, Researcher, SafetyIncident, TaskItem, UiDoc,
  ThemeContent, LayoutContent, UsageSnapshot, UserDecision, FinalComparison, CanvasGroup,
} from './types';

/** Canvas wiring around the agents (hierarchy + team topology, resources, permissions, recent bus messages). */
export interface Topology { edges: CanvasEdge[]; resources: CanvasResource[]; permissions: CanvasPermission[]; recentMessages: AgentMessage[]; /** Frontend-additive: labs/teams/units. */ groups?: CanvasGroup[] }
/** Evolution data for the current project. */
export interface EvolutionSlice { trees: Record<string, EvolutionTree>; decisions: EvolutionDecision[]; runs: Record<string, EvolutionStatus>; final?: FinalComparison[] }
/** Safety state: incidents and the project halt. */
export interface SafetySlice { incidents: SafetyIncident[]; halt: HaltState | null }

/** Every data slice of the store; sources return partial snapshots/patches of this. */
export interface DataState {
  projects: Project[];
  currentProjectId: string | null;
  agents: CanvasAgent[];
  agentDetails: Record<string, AgentDetail>;
  genomes: Record<string, Genome[]>;
  topology: Topology;
  design: DesignVersion | null;
  council: CouncilDecision[];
  evolution: EvolutionSlice;
  memoryGraph: GraphView;
  devices: DeviceInfo[];
  labTools: LabTool[];
  usage: UsageSnapshot | null;
  monitorEvents: MonitorEvent[];
  tasks: TaskItem[];
  decisions: UserDecision[];
  /** Chat history keyed by researcher id. */
  chat: Record<string, ProjectMessage[]>;
  safety: SafetySlice;
  researchers: Researcher[];
  meId: string;
  clusterNodes: ClusterNode[];
  theme: UiDoc<ThemeContent> | null;
  layout: UiDoc<LayoutContent> | null;
}

export type ConnectionStatus = 'connecting' | 'live' | 'offline' | 'demo';

/** Messages pushed by a source to the store. */
export type SourceMsg =
  | { type: 'event'; event: MonitorEvent }
  | { type: 'patch'; patch: Partial<DataState> }
  | { type: 'status'; status: ConnectionStatus };

/** Reads, commands and a push channel; both live and demo implement it. */
export interface DataSource {
  readonly kind: 'live' | 'demo';
  /** Loads all slices for a project (or the first project when null). */
  load(projectId: string | null): Promise<Partial<DataState>>;
  loadAgent(agentId: string): Promise<{ detail: AgentDetail | null; genomes: Genome[] }>;
  loadEvolution(goalId: string): Promise<{ tree: EvolutionTree | null; decisions: EvolutionDecision[] }>;
  createProject(name: string, rootFolder: string): Promise<Project>;
  sendMessage(projectId: string, text: string, researcherId: string): Promise<ProjectMessage[]>;
  answerDecision(id: string, answer: string): Promise<UserDecision>;
  deploy(projectId: string, holdMillis: number): Promise<DeployResult>;
  startEvolution(req: EvolutionRequest): Promise<{ runId: string }>;
  ackIncident(id: string, note?: string): Promise<SafetyIncident>;
  halt(projectId: string, reason: string): Promise<HaltState>;
  resume(projectId: string, note?: string): Promise<HaltState>;
  /** Switches the researcher identity used for requests. */
  setResearcher(id: string): void;
  subscribe(listener: (msg: SourceMsg) => void): () => void;
}

/** Empty data state used at boot. */
export const EMPTY_DATA: DataState = {
  projects: [], currentProjectId: null, agents: [], agentDetails: {}, genomes: {},
  topology: { edges: [], resources: [], permissions: [], recentMessages: [] }, design: null, council: [],
  evolution: { trees: {}, decisions: [], runs: {} }, memoryGraph: { nodes: [], links: [] }, devices: [], labTools: [],
  usage: null, monitorEvents: [], tasks: [], decisions: [], chat: {}, safety: { incidents: [], halt: null },
  researchers: [], meId: 'user', clusterNodes: [], theme: null, layout: null,
};
