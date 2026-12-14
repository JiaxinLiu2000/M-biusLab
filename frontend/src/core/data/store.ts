// useMobius: the single zustand store (data slices from the active DataSource + ui slice).
import { create } from 'zustand';
import { EMPTY_DATA, type ConnectionStatus, type DataSource, type DataState } from './source';
import { LiveSource } from './live';
import { DemoSource } from './demo';
import type { MonitorEvent } from './types';

export type ThemeName = 'paper' | 'ink';
/** Design preset ids (see DESIGN-OPTIONS.md); applied as html[data-design]. */
export const DESIGN_IDS = ['notebook', 'figure', 'console', 'blueprint', 'mono'] as const;
export type DesignId = (typeof DESIGN_IDS)[number];

/** Camera request consumed by the canvas (nonce changes on every request). */
export interface CameraTarget { ids: string[]; zoom?: number; durationMs?: number; nonce: number }

/** UI state shared by shell, panels and the demo driver. */
export interface UiState {
  route: string;
  openPanels: string[];
  selectedAgentId: string | null;
  selectedNodeId: string | null;
  camera: CameraTarget | null;
  highlightedIds: string[];
  theme: ThemeName;
  design: DesignId;
  compareGenomes: [string, string] | null;
  searchQuery: string;
  /** Text being typed into the chat composer (demo typing and drafts); chat panel mirrors it. */
  chatDraft: { text: string; researcherId: string | null };
}

/** Store actions. */
export interface Actions {
  init(): Promise<void>;
  reload(projectId?: string | null): Promise<void>;
  applyPatch(patch: Partial<DataState>): void;
  pushEvent(e: MonitorEvent): void;
  loadAgent(id: string): Promise<void>;
  loadEvolution(goalId: string): Promise<void>;
  setUi(patch: Partial<UiState>): void;
  openRoute(path: string): void;
  openPanel(id: string): void;
  closePanel(id: string): void;
  togglePanel(id: string): void;
  selectAgent(id: string | null): void;
  focus(ids: string[], opts?: { zoom?: number; durationMs?: number }): void;
  highlight(ids: string[]): void;
  setTheme(t: ThemeName): void;
  setDesign(id: DesignId): void;
  setResearcher(id: string): void;
  sendChat(text: string, researcherId?: string): Promise<void>;
}

export type MobiusState = DataState & { ui: UiState; connection: ConnectionStatus; demoScenario: string | null } & Actions;

const params = new URLSearchParams(location.search);
const demoScenario = params.get('demo');

/** The active source: ?demo=<scenarioId> selects DemoSource, otherwise LiveSource. */
export const source: DataSource = demoScenario ? new DemoSource() : new LiveSource();

const EVENT_RING = 500;
const savedTheme = (() => {
  try { return localStorage.getItem('mobius.ui.theme') as ThemeName | null; } catch { return null; }
})();
/** Initial design: ?design= wins, then localStorage, then notebook (warm paper, the chosen default). */
const initialDesign: DesignId = (() => {
  const pick = (v: string | null) => (DESIGN_IDS as readonly string[]).includes(v ?? '') ? (v as DesignId) : null;
  let saved: string | null = null;
  try { saved = localStorage.getItem('mobius.ui.design'); } catch { /* ignore */ }
  return pick(params.get('design')) ?? pick(saved) ?? 'notebook';
})();
const PANEL_IDS_KEY = 'dock.open';

/** Remembered open dock panels. */
function initialPanels(): string[] {
  try {
    const v = localStorage.getItem('mobius.ui.' + PANEL_IDS_KEY);
    return v ? JSON.parse(v) : ['chat', 'tasks'];
  } catch {
    return ['chat', 'tasks'];
  }
}
function savePanels(ids: string[]) {
  try { localStorage.setItem('mobius.ui.' + PANEL_IDS_KEY, JSON.stringify(ids)); } catch { /* ignore */ }
}

/** Current route from the hash (#/canvas default). */
function routeFromHash() {
  return location.hash.replace(/^#/, '') || '/canvas';
}

let camNonce = 0;
let initialized = false;

export const useMobius = create<MobiusState>()((set, get) => ({
  ...EMPTY_DATA,
  connection: demoScenario ? 'demo' : 'connecting',
  demoScenario,
  ui: {
    route: routeFromHash(), openPanels: initialPanels(), selectedAgentId: null, selectedNodeId: null, camera: null,
    // paper unless the researcher picked a theme before: the notebook design is warm paper, and the OS's dark
    // preference should not decide what the lab looks like on first open
    highlightedIds: [], theme: savedTheme ?? 'paper', design: initialDesign,
    compareGenomes: null, searchQuery: '', chatDraft: { text: '', researcherId: null },
  },

  async init() {
    if (initialized) return;
    initialized = true;
    source.subscribe((m) => {
      if (m.type === 'status') set({ connection: m.status });
      else if (m.type === 'event') get().pushEvent(m.event);
      else get().applyPatch(m.patch);
    });
    window.addEventListener('hashchange', () => get().setUi({ route: routeFromHash() }));
    await get().reload(null);
  },
  async reload(projectId) {
    const snap = await source.load(projectId ?? get().currentProjectId);
    get().applyPatch(snap);
  },
  applyPatch(patch) {
    set(patch as Partial<MobiusState>);
  },
  pushEvent(e) {
    set((s) => ({ monitorEvents: s.monitorEvents.length >= EVENT_RING ? [...s.monitorEvents.slice(1 - EVENT_RING), e] : [...s.monitorEvents, e] }));
  },
  async loadAgent(id) {
    const { detail, genomes } = await source.loadAgent(id);
    set((s) => ({
      agentDetails: detail ? { ...s.agentDetails, [id]: detail } : s.agentDetails,
      genomes: { ...s.genomes, [id]: genomes },
    }));
  },
  async loadEvolution(goalId) {
    const { tree, decisions } = await source.loadEvolution(goalId);
    set((s) => ({
      evolution: {
        ...s.evolution,
        trees: tree ? { ...s.evolution.trees, [goalId]: tree } : s.evolution.trees,
        decisions: [...s.evolution.decisions.filter((d) => d.goalId !== goalId), ...decisions],
      },
    }));
  },
  setUi(patch) {
    set((s) => ({ ui: { ...s.ui, ...patch } }));
  },
  openRoute(path) {
    const p = path.startsWith('/') ? path : '/' + path;
    if (location.hash !== '#' + p) location.hash = p;
    get().setUi({ route: p });
  },
  openPanel(id) {
    const open = get().ui.openPanels;
    if (open.includes(id)) return;
    const next = [...open, id];
    savePanels(next);
    get().setUi({ openPanels: next });
  },
  closePanel(id) {
    const next = get().ui.openPanels.filter((x) => x !== id);
    savePanels(next);
    get().setUi({ openPanels: next });
  },
  togglePanel(id) {
    if (get().ui.openPanels.includes(id)) get().closePanel(id);
    else get().openPanel(id);
  },
  selectAgent(id) {
    get().setUi({ selectedAgentId: id, selectedNodeId: null });
    if (id) {
      get().openPanel('inspector');
      void get().loadAgent(id);
    }
  },
  focus(ids, opts) {
    camNonce += 1;
    get().setUi({ camera: { ids, zoom: opts?.zoom, durationMs: opts?.durationMs, nonce: camNonce } });
  },
  highlight(ids) {
    get().setUi({ highlightedIds: ids });
  },
  setTheme(t) {
    try { localStorage.setItem('mobius.ui.theme', t); } catch { /* ignore */ }
    get().setUi({ theme: t });
  },
  setDesign(id) {
    try { localStorage.setItem('mobius.ui.design', id); } catch { /* ignore */ }
    get().setUi({ design: id });
  },
  setResearcher(id) {
    source.setResearcher(id);
    set({ meId: id });
  },
  async sendChat(text, researcherId) {
    const pid = get().currentProjectId;
    const rid = researcherId ?? get().meId;
    if (!pid && source.kind === 'live') return;
    const msgs = await source.sendMessage(pid ?? 'demo', text, rid);
    if (source.kind === 'live') {
      set((s) => ({ chat: { ...s.chat, [rid]: [...(s.chat[rid] ?? []), ...msgs] } }));
    }
  },
}));

/** Selector helpers. */
export const selectCurrentProject = (s: MobiusState) => s.projects.find((p) => p.id === s.currentProjectId) ?? null;
export const selectMe = (s: MobiusState) => s.researchers.find((r) => r.id === s.meId) ?? null;
export const selectHalted = (s: MobiusState) => !!s.safety.halt?.halted;
