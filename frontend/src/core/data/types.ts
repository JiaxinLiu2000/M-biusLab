// TypeScript mirrors of backend DTOs (ai.mobiuslab.*). Instants are ISO strings; nullable fields are optional.

export type Instant = string;
export type Json = Record<string, unknown>;

// ---- errors / health
export interface ApiErrorBody { code: string; message: string; traceId: string }
export interface Health {
  status: 'UP' | 'DEGRADED'; version: string; db: boolean; qdrant: boolean;
  docker: { available: boolean; detail: string }; providers: Record<string, boolean>;
}

// ---- agents / genomes
export type AgentKind = 'MASTER' | 'SUB';
export type Lifecycle = 'ACTIVE' | 'PAUSED' | 'RETIRED';
export type RunStatus = 'RUNNING' | 'IDLE' | 'FAILED';
export type Access = 'NONE' | 'READ' | 'READ_WRITE';
export type NodeKind = 'INPUT' | 'OUTPUT' | 'LLM' | 'DECISION' | 'CODE' | 'TOOL' | 'LAB' | 'MEMORY_READ' | 'MEMORY_WRITE' | 'SUBAGENT_CALL';
export type LifecycleState = string; // DRAFT | ACTIVE | EVALUATING | RETAINED | ROLLED_BACK | ...

export interface AgentRecord {
  id: string; role: string; kind: AgentKind; parentAgentId?: string | null; activeGenomeId?: string | null;
  lifecycle: Lifecycle; displayName?: string | null; createdAt: Instant;
}
export interface ModelAssignment { chatModel: string; decisionModel: string; perNode: Record<string, string> }
export interface NodeGene { geneId: string; moduleId: string; moduleVersion: number; kind: NodeKind; promptKey?: string | null; promptVersion?: number | null; config: Json }
export interface EdgeGene { from: string; to: string; condition?: string | null }
export interface TriggerSpec { kind: 'ON_DEMAND' | 'SCHEDULED' | 'EVENT' | 'BATCH'; interval?: string | null; topic?: string | null; batchSize: number; window?: string | null }
export interface PermissionSet { memory: Record<string, Access>; tools: string[]; labs: string[]; sharedWorkspace: Access; network: boolean }
export interface MemorySpec { backend: string; groups: string[]; config: Json }
export interface WorkspaceSpec { mode: 'ISOLATED' | 'SHARED_WITH'; shareWithAgentId?: string | null }
export interface Genome {
  id: string; agentId: string; lineageId: string; parentId?: string | null; generation: number; role: string; description: string;
  models: ModelAssignment; nodes: NodeGene[]; edges: EdgeGene[]; trigger: TriggerSpec; permissions: PermissionSet;
  memory: MemorySpec; workspace: WorkspaceSpec; params: Json; state: LifecycleState;
}
export interface NodeStat { geneId: string; kind: NodeKind; callsPerMinute: number; total: number; failures: number; avgLatencyMs: number }
export interface LineageEntry { id: string; parentId?: string | null; generation: number; state: LifecycleState; lineageId: string }
export interface AgentDetail {
  agent: AgentRecord; status: RunStatus; icon: IconAsset | null; genome: Omit<Genome, 'agentId' | 'lineageId' | 'parentId' | 'state'> | null;
  nodeStats: NodeStat[]; lineage: LineageEntry[];
}

// ---- canvas
export interface ActivationPolicy { kind: 'EACH' | 'ALL' | 'K_OF_N' | 'BATCH'; k: number; batchSize: number; window?: string | null }
export interface CanvasAgent {
  id: string; role: string; kind: AgentKind; lifecycle: Lifecycle; status: RunStatus; iconId?: string | null; parentAgentId?: string | null;
  /** Frontend-additive: lab/team/unit membership, active generation and latest score (canvas cards). */
  groupId?: string | null; generation?: number | null; score?: number | null;
}
export interface CanvasEdge { id: string; type: 'HIERARCHY' | 'TOPOLOGY'; from: string[]; to: string[]; activation: ActivationPolicy | null; async: boolean }
export interface CanvasResource {
  id: string; type: 'LAB_TOOL' | 'DEVICE' | 'MEMORY' | 'WORKSPACE' | 'SERVICE'; name: string; iconId?: string | null;
  description?: string | null; deviceKind?: string | null; status?: string | null; /** Workspace scope (frontend-additive). */ scope?: 'PRIVATE' | 'SHARED' | 'PROJECT' | null;
}
/** Lab / team group / self-organized management unit drawn as a region on the canvas (frontend-additive). */
export interface CanvasGroup { id: string; name: string; kind: 'LAB' | 'TEAM' | 'UNIT'; managerAgentId?: string | null }
export interface CanvasPermission { agentId: string; resourceId: string; access: 'READ' | 'READ_WRITE' | 'USE' }
export interface AgentMessage { messageId: string; traceId?: string | null; fromAgentId?: string | null; toAgentId?: string | null; topic: string; edgeId?: string | null; payload: Json; createdAt: Instant }
export interface CanvasView {
  projectId: string; agents: CanvasAgent[]; edges: CanvasEdge[]; resources: CanvasResource[];
  permissions: CanvasPermission[]; recentMessages: AgentMessage[];
}

// ---- tasks / decisions
export type TaskStatus = 'PENDING' | 'RUNNING' | 'DONE' | 'FAILED' | 'STRUCK';
export interface TaskItem {
  id: string; boardId: string; parentId?: string | null; title: string; detail?: string | null; status: TaskStatus;
  displayStyle: 'NEW' | 'IN_PROGRESS' | 'DONE' | 'FAILED' | 'STRUCK' | 'REPLACEMENT' | 'PLANNED';
  replacedBy?: string | null; origin: string; ownerAgentId?: string | null; sortOrder: number; archived: boolean; createdAt: Instant; updatedAt: Instant;
}
export interface TaskEvent { id: number; taskId?: string | null; boardId: string; op: string; actor: string; note?: string | null; ts: Instant }
export interface TaskDraft { title: string; detail?: string; parentRef?: string }
export interface UserDecision {
  id: string; boardId: string; requestedBy: string; question: string; options: string[]; context: Json;
  status: 'OPEN' | 'ANSWERED' | 'EXPIRED'; answer?: string | null; answeredAt?: Instant | null; createdAt: Instant;
}

// ---- monitor
export type EventType = 'TASK_START' | 'TASK_END' | 'TASK_FAIL' | 'MESSAGE_SENT' | 'MESSAGE_RECEIVED' | 'DATA_FLOW' | 'TOOL_CALL'
  | 'MEMORY_READ' | 'MEMORY_WRITE' | 'LLM_CALL' | 'DECISION' | 'STATE_CHANGE' | 'SAFETY_VERDICT' | 'EVOLUTION' | 'USER_ESCALATION' | 'LOG';
export const EVENT_TYPES: EventType[] = ['TASK_START', 'TASK_END', 'TASK_FAIL', 'MESSAGE_SENT', 'MESSAGE_RECEIVED', 'DATA_FLOW', 'TOOL_CALL',
  'MEMORY_READ', 'MEMORY_WRITE', 'LLM_CALL', 'DECISION', 'STATE_CHANGE', 'SAFETY_VERDICT', 'EVOLUTION', 'USER_ESCALATION', 'LOG'];
export type SourceKind = 'AGENT' | 'MASTER' | 'NODE' | 'MODULE' | 'TOOL' | 'LLM' | 'MEMORY' | 'WORKSPACE' | 'LAB' | 'TOPOLOGY'
  | 'SAFETY' | 'REFEREE' | 'EVOLUTION' | 'TASKS' | 'USER' | 'SYSTEM';
export interface MonitorEvent {
  eventId: string; ts: Instant; traceId?: string | null; spanId?: string | null; parentSpanId?: string | null;
  sourceKind: SourceKind; sourceId: string; agentId?: string | null; type: EventType; targetId?: string | null;
  status: string; latencyMs: number; bytes: number; summary?: string | null; /** JSON text; parse client-side. */ payload?: string | null;
}
export interface MonitorStats { sourceId: string; kind: string; callsLastMinute: number; total: number; failures: number; avgLatencyMs: number }

// ---- usage / memory / workspace
export interface UsageRow { key: string; calls: number; failures: number; promptTokens: number; cachedTokens: number; completionTokens: number; costUsd: number; cacheHitRatio: number; avgLatencyMs: number; callsLastMinute: number }
export interface UsageSnapshot {
  since: Instant; calls: number; promptTokens: number; cachedTokens: number; completionTokens: number; costUsd: number;
  budgetUsd: number; budgetWarning: boolean; byModel: UsageRow[]; byModule: UsageRow[]; byAgent: UsageRow[];
}
export interface GraphNode { id: string; title: string; scope: string; groupId?: string | null; ownerAgentId?: string | null; kind: string; invalidated: boolean }
export interface GraphLink { source: string; target: string }
export interface GraphView { nodes: GraphNode[]; links: GraphLink[] }
export interface FileEntry { path: string; directory: boolean; size: number; modifiedEpochMs: number }
export interface FilePreview { path: string; size: number; modifiedEpochMs: number; binary: boolean; truncated: boolean; content?: string | null }

// ---- projects (master)
export type ProjectPhase = 'PREPARING' | 'DESIGN_REVIEW' | 'DEPLOYING' | 'DEPLOYED' | 'PAUSED' | 'DONE';
export interface Project {
  id: string; name: string; rootFolder: string; phase: ProjectPhase; goal?: string | null; boardId: string; teamId?: string | null;
  masterAgentId?: string | null; approvedDesignId?: string | null; evolutionRunId?: string | null; createdAt: Instant; updatedAt: Instant;
}
export type MessageRole = 'USER' | 'MASTER' | 'CHAT_MODULE' | 'SYSTEM';
export interface ProjectMessage {
  id: string; seq: number; projectId: string; role: MessageRole; content: string; triage?: string | null; forwarded: boolean;
  replyTo?: string | null; createdAt: Instant; /** Set when the backend tracks who spoke (people module). */ researcherId?: string | null;
}
export interface ProjectUpload { id: string; projectId: string; fileName: string; workspacePath: string; sizeBytes: number; sha256: string; createdAt: Instant }
export interface TeamRole { role: string; description: string; trigger: string; memoryAccess: Record<string, string> }
export interface CriterionDef { id: string; category: string; kind: string; config: Json; weight: number }
export interface Criteria { description: string; noiseThreshold: number; criteria: CriterionDef[] }
export interface DesignTask { id: string; split: 'TRAIN' | 'VALIDATION' | 'HELD_OUT'; category: string; input: Json; expected: Json }
export interface Critique { objections: string[]; risks: string[]; missingControls: string[]; severity: string }
export interface Alternative { name: string; idea: string; teamPlanDelta: string; strengths: string; weaknesses: string; predictedScoreLow?: number | null; predictedScoreHigh?: number | null }
export interface Pilot { approach: string; sampled: number; correct: number; accuracy: number; costUsd: number; notes: string }
export interface Prediction { approach: string; expectedScore?: number | null; confidence?: number | null; rationale: string }
export interface DesignDoc {
  goal: string; approach: string; expectedResults: string; teamPlan: TeamRole[]; criteria: Criteria; tasks: DesignTask[];
  heldOutCount?: number | null; critique?: Critique | null; alternatives?: Alternative[] | null; pilots?: Pilot[] | null;
  predictions?: Prediction[] | null; recommendation?: string | null;
}
export interface DesignVersion { id: string; projectId: string; version: number; body: DesignDoc; status: 'DRAFT' | 'APPROVED' | 'SUPERSEDED'; createdBy: string; createdAt: Instant }
export interface PrepResult { designId: string; version: number; critique: Critique; alternatives: Alternative[]; pilots: Pilot[]; predictions: Prediction[]; recommendation: string }
export interface DeployResult { project: Project; deployed: boolean; failedStep?: string | null; error?: string | null; decisionId?: string | null; agentIds: string[]; evolutionRunId?: string | null }
export interface CouncilVote { member: string; vote: 'APPROVE' | 'REJECT' | 'ABSTAIN'; rationale: string }
export interface CouncilDecision { id: string; projectId: string; kind: string; proposal: Json; rule: 'MAJORITY' | 'UNANIMOUS' | 'WEIGHTED'; approved: boolean; votes: CouncilVote[]; createdAt: Instant }

// ---- evolution
export interface EvolutionRequest {
  goalId: string; projectId?: string; agentId: string; objectiveId?: string; boardId?: string; maxGenerations?: number;
  editBudget?: number; budgetDecay?: number; maxCostMultiplier?: number; categoryRegressionTolerance?: number;
}
export type EvolutionRunStatus = 'RUNNING' | 'STOPPED' | 'FINISHED' | 'FAILED' | 'ESCALATED';
export interface EvolutionStatus {
  runId: string; goalId: string; projectId?: string | null; agentId: string; objectiveId?: string | null; lineageId: string;
  status: EvolutionRunStatus; generation: number; baselineGenomeId: string; config: EvolutionRequest; message?: string | null; createdAt: Instant; updatedAt: Instant;
}
export interface TreeNode { genomeId: string; parentId?: string | null; generation: number; state: string; scores: Record<string, number>; decision?: string | null; editsSummary?: string | null }
export interface Lineage { lineageId: string; runId: string; agentId: string; objectiveId: string; status: EvolutionRunStatus; nodes: TreeNode[] }
export interface EvolutionTree { goalId: string; lineages: Lineage[] }
export interface EvolutionDecision {
  id: string; candidateId: string; goalId: string; runId: string; parentScore: number; candidateScore: number;
  parentByCategory: Record<string, number>; candidateByCategory: Record<string, number>; costRatio?: number | null;
  decision: 'KEEP' | 'ROLLBACK'; reason: string; criteriaVersion: string | number; advisoryId?: string | null; createdAt: Instant;
}
export interface FinalComparison {
  goalId: string; agentId: string; baselineGenomeId: string; currentGenomeId: string; baselineHeldOut: number; currentHeldOut: number;
  baselineByCategory: Record<string, number>; currentByCategory: Record<string, number>;
  heldOutChecks: number; reusedAfterEvolution: boolean;
}
export interface Objective { id: string; goalId: string; name: string; description: string; direction: 'MAX' | 'MIN'; weight: number }

// ---- devices
export type DeviceKind = 'HARDWARE' | 'SOFTWARE' | 'BROWSER' | 'DATABASE' | 'SERVICE';
export interface DeviceInfo { id: string; kind: DeviceKind | string; name: string; driver: string; status: string; iconId?: string | null; grantedAgentIds: string[] }
export interface ArgSpec { name: string; type: string; min?: number | null; max?: number | null; values?: string[] | null; required: boolean }
export interface CommandSpec { name: string; description: string; args: ArgSpec[]; mutating: boolean; method?: string | null; path?: string | null; argv?: string[] | null }
export interface DeviceSpec { id: string; kind: DeviceKind; name: string; driver: string; type: string; connection: Json; commands: CommandSpec[] }
export interface DeviceGrant { id: string; deviceId: string; agentId: string; scope: 'READ' | 'CONTROL'; status: 'PENDING' | 'GRANTED' | 'DENIED' | 'REVOKED' | 'EXPIRED'; reason?: string | null; decisionId?: string | null; expiresAt?: Instant | null; createdAt: Instant }
export interface DeviceCommand { seq: number; commandId: string; deviceId: string; agentId: string; command: string; args: Json; status: 'RUNNING' | 'OK' | 'FAILED'; result?: Json | null; error?: string | null; durationMs: number; createdAt: Instant; finishedAt?: Instant | null }

// ---- visual / knowledge / ui extensions
export interface IconAsset { iconId: string; version: number; name: string; kindHint?: string | null; svg: string; origin: 'preset' | 'agent' }
export interface StyleGuideVersion { version: number; text: string; reason?: string | null; createdBy: string; createdAt: Instant }
export interface Skill { skillId: string; version: number; name: string; summary: string; whenToUse: string; body: string; origin: string; authorAgentId?: string | null; noteId?: string | null; uses: number; successRate: number; createdAt: Instant }
export interface UiProposal {
  id: string; projectId: string; extensionId: string; version: number; title: string; description: string; files: Record<string, string>;
  status: 'PENDING' | 'SCREENSHOT_FAILED' | 'DENIED' | 'NEEDS_USER' | 'APPLIED' | 'ROLLED_BACK'; screenshotPath?: string | null; reasons: string[]; requestedBy: string; createdAt: Instant;
}
/** Theme/layout envelope from /api/ui/theme and /api/ui/layout (version 0 = built-in defaults). */
export interface UiDoc<T> { kind: 'theme' | 'layout'; version: number; status: string; content: T; createdBy?: string }
export interface ThemeContent { paper?: Record<string, string>; ink?: Record<string, string> }
export interface LayoutContent { panelOrder?: string[]; panels?: Record<string, { open?: boolean }>; dockWidth?: number; canvasLayers?: string[] }

// ---- safety
export type SafetyDecision = 'ALLOW' | 'DENY' | 'ESCALATE';
export interface SafetyVerdict { proposalId: string; decision: SafetyDecision; riskScore: number; ruleHits: string[]; reasons: string[]; reviewers: string[] }
export interface StoredVerdict { id: number; actor: string; kind: string; target: string; verdict: SafetyVerdict; createdAt: Instant }
export interface PolicyDocument { version: number; content: string; sha256: string; updatedAt: Instant; updatedBy: string }
export interface SafetySettings { allowNetwork?: boolean; requireUserForAgentDelete?: boolean; llmReviewThreshold?: number; highRiskThreshold?: number }
export interface SafetyChatMessage { id: string; role: string; content: string; proposedPolicy?: string | null; proposalStatus: 'NONE' | 'PENDING' | 'APPLIED'; createdAt: Instant }
/** Safety incident (GET /api/safety/incidents). CRITICAL halts the project. */
export interface SafetyIncident {
  id: string; projectId: string; agentId?: string | null; severity: 'INFO' | 'WARN' | 'CRITICAL'; status: 'OPEN' | 'ACKNOWLEDGED' | 'RESOLVED';
  verdictId?: string | null; ruleIds: string[]; message: string; recommendedAction?: string | null; resolution?: string | null;
  createdBy: string; createdAt: Instant; updatedAt: Instant;
}
/** GET /api/safety/halt/{projectId}. */
export interface HaltState {
  projectId: string; halted: boolean; incidentId?: string | null; reason?: string | null; haltedBy?: string | null;
  stoppedRuns: string[]; decisionId?: string | null; haltedAt?: Instant | null;
}

// ---- people / cluster (multi-computer labs); identity header X-Mobius-Researcher, SSE ?researcher=
export interface Researcher { id: string; displayName: string; role?: string | null; description?: string | null; preferences: Json; lastSeenAt?: Instant | null; createdAt: Instant }
export interface ClusterNode {
  id: string; hostname: string; kind: 'WORKSTATION' | 'SERVER' | 'GPU_SERVER' | 'INSTRUMENT_PC' | string; address?: string | null;
  capabilities: { cpu?: number | string; ramGb?: number; gpus?: unknown[]; os?: string }; hostedDevices: unknown[];
  status: 'ONLINE' | 'OFFLINE'; lastHeartbeatAt?: Instant | null; createdAt: Instant; local: boolean;
}
export interface ConnectedClient { id: string; researcherId: string; userAgent?: string; remoteAddress?: string; connectedAt: Instant }

// ---- lab tools (canvas modules for third-party software)
export interface LabTool { id: string; name: string; description?: string | null; iconId?: string | null; kind?: string | null }
