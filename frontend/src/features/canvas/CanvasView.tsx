// The /canvas home: lane-laid React Flow graph (master, labs, instruments, stores, endpoints, people, machines) with live flow, metrics and camera.
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  ReactFlow, ReactFlowProvider, Background, BackgroundVariant, MiniMap, useReactFlow, useViewport,
  type Node, type NodeMouseHandler, type OnNodeDrag, type EdgeMouseHandler,
} from '@xyflow/react';
import '@xyflow/react/dist/base.css';
import { useShallow } from 'zustand/react/shallow';
import { useLang, useT } from '../../core/i18n';
import { useMobius, selectHalted } from '../../core/data';
import { buildModel, LAYERS, type GroupBy, type Item, type LayerId } from './model';
import { runLayout, loadPositions, savePositions, type Placement } from './layout';
import { NODE_TYPES, type ItemData, type ItemNode } from './nodes';
import { EDGE_TYPES, type LinkEdge } from './edges';
import { FlowDots } from './FlowDots';
import { Toolbar } from './Toolbar';
import { Legend } from './Legend';
import { metricsOf, trafficOf } from './metrics';
import './canvas.css';

const PREF = 'mobius.ui.canvas.';
const DEFAULT_LAYERS: LayerId[] = ['hierarchy', 'flow', 'resources', 'people', 'machines', 'metrics'];
const TWEEN_MS = 520;
const ACTIVE_MS = 2400;
/** Fit padding: the top keeps clear of the toolbar and run-status HUD (both ≈110px tall incl. offset). */
const FIT_PAD = { top: '116px', right: '5%', bottom: '5%', left: '5%' } as const;

/** Reads a JSON preference from localStorage. */
function pref<T>(k: string, fallback: T): T {
  try { const v = localStorage.getItem(PREF + k); return v ? (JSON.parse(v) as T) : fallback; } catch { return fallback; }
}
/** Writes a JSON preference to localStorage. */
function setPref(k: string, v: unknown) {
  try { localStorage.setItem(PREF + k, JSON.stringify(v)); } catch { /* ignore */ }
}

/** Absolute position of a placed item (adds its group's offset). */
function absOf(p: Placement, id: string) {
  const n = p[id];
  if (!n) return null;
  const par = n.parent ? p[n.parent] : null;
  return { x: n.x + (par?.x ?? 0), y: n.y + (par?.y ?? 0) };
}

/** Route component: wraps the canvas in its React Flow provider. */
export function CanvasPage() {
  return (
    <ReactFlowProvider>
      <MobiusCanvas />
    </ReactFlowProvider>
  );
}

/** The canvas itself. */
function MobiusCanvas() {
  const rf = useReactFlow<ItemNode, LinkEdge>();
  const t = useT();
  const lang = useLang();
  const data = useMobius(useShallow((s) => ({
    agents: s.agents, topology: s.topology, devices: s.devices, labTools: s.labTools,
    clusterNodes: s.clusterNodes, researchers: s.researchers, genomes: s.genomes, usage: s.usage, council: s.council,
    goal: s.projects.find((p) => p.id === s.currentProjectId)?.name ?? null,
  })));
  const live = useMobius(useShallow((s) => ({ events: s.monitorEvents, graph: s.memoryGraph })));
  const projectId = useMobius((s) => s.currentProjectId) ?? 'none';
  const halted = useMobius(selectHalted);
  const camera = useMobius((s) => s.ui.camera);
  const highlighted = useMobius((s) => s.ui.highlightedIds);
  const selectedId = useMobius((s) => s.ui.selectedAgentId);
  const theme = useMobius((s) => s.ui.theme);

  const [layers, setLayers] = useState<Set<LayerId>>(() => new Set(pref<LayerId[]>('layers2', DEFAULT_LAYERS)));
  const [collapsed, setCollapsed] = useState<Set<string>>(() => new Set(pref<string[]>('collapsed', [])));
  const [legendOpen, setLegendOpen] = useState(() => pref('legend', window.innerWidth >= 1680));
  const [hoverEdge, setHoverEdge] = useState<string | null>(null);
  const [groupBy, setGroupBy] = useState<GroupBy>(() => pref<GroupBy>('groupBy', 'lab'));
  const [minimap, setMinimap] = useState(() => pref('minimap', false));
  const [playing, setPlaying] = useState(true);
  const [query, setQuery] = useState('');
  const [hover, setHover] = useState<string | null>(null);
  const [active, setActive] = useState<Record<string, number>>({});
  const searchRef = useRef<HTMLInputElement>(null);

  const model = useMemo(() => buildModel(data, groupBy, layers, collapsed), [data, groupBy, layers, collapsed, lang]);
  const metricsOn = layers.has('metrics');
  const metrics = useMemo(() => (metricsOn ? metricsOf(model, data.usage, live.graph, live.events) : {}), [metricsOn, model, data.usage, live, lang]);
  const traffic = useMemo(() => trafficOf(live.events, model), [live.events, model]);
  const toggleGroup = useCallback((gid: string) => setCollapsed((s) => {
    const n = new Set(s);
    if (n.has(gid)) n.delete(gid); else n.add(gid);
    setPref('collapsed', [...n]);
    return n;
  }), []);

  // ---- layout: lane layout on structural change, pinned (dragged) positions remembered per project, tweened relayout
  const [pos, setPos] = useState<Placement>({});
  const [enter, setEnter] = useState<Record<string, { dx: number; dy: number }>>({});
  const [layoutVersion, setLayoutVersion] = useState(0);
  const posRef = useRef(pos);
  posRef.current = pos;
  const pins = useRef<Placement>(loadPositions(projectId));
  useEffect(() => { pins.current = loadPositions(projectId); }, [projectId]);

  const structureKey = useMemo(() => {
    const it = model.items.map((i) => (i.kind === 'agent' ? `${i.id}@${i.group ?? ''}` : i.kind === 'group' ? `${i.id}${i.collapsed ? '-' : '+'}` : i.id)).join(',');
    return it + '|' + model.links.map((l) => l.id).join(',') + '|' + metricsOn;
  }, [model, metricsOn]);

  useEffect(() => {
    let raf = 0;
    {
      const target = runLayout(model.items, model.links, metricsOn);
      for (const [id, p] of Object.entries(pins.current)) {
        const t = target[id];
        if (t && t.parent === p.parent) target[id] = { ...t, x: p.x, y: p.y };
      }
      const from = posRef.current;
      const first = !Object.keys(from).length;
      // new agents grow out of their creator
      const ent: Record<string, { dx: number; dy: number }> = {};
      if (!first) for (const it of model.items) {
        if (from[it.id] || it.kind === 'group') continue;
        const creator = it.kind === 'agent' ? it.agent.parentAgentId : null;
        const c = creator ? absOf(target, creator) : null;
        const me = absOf(target, it.id);
        if (c && me) ent[it.id] = { dx: c.x - me.x, dy: c.y - me.y };
        else ent[it.id] = { dx: 0, dy: 12 };
      }
      setEnter(ent);
      const reduced = matchMedia('(prefers-reduced-motion: reduce)').matches;
      if (first || reduced) { setPos(target); setLayoutVersion((v) => v + 1); return; }
      const t0 = performance.now();
      const step = (now: number) => {
        const k = Math.min(1, (now - t0) / TWEEN_MS);
        const e = 1 - (1 - k) ** 3;
        const next: Placement = {};
        for (const [id, t] of Object.entries(target)) {
          const f = from[id] && from[id].parent === t.parent ? from[id] : t;
          next[id] = { ...t, x: f.x + (t.x - f.x) * e, y: f.y + (t.y - f.y) * e, w: f.w + (t.w - f.w) * e, h: f.h + (t.h - f.h) * e };
        }
        setPos(next);
        if (k < 1) raf = requestAnimationFrame(step);
        else setLayoutVersion((v) => v + 1);
      };
      raf = requestAnimationFrame(step);
    }
    return () => cancelAnimationFrame(raf);
    // structureKey captures every layout-relevant change of model
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [structureKey]);

  useEffect(() => {
    if (!Object.keys(enter).length) return;
    const t = setTimeout(() => setEnter({}), 900);
    return () => clearTimeout(t);
  }, [enter]);

  // ---- highlight: hover traces neighbours; else search matches; else ui.highlightedIds
  const matches = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (!q) return [];
    return model.items.filter((i) => i.kind === 'agent' && (i.agent.role.toLowerCase().includes(q) || i.id.toLowerCase().includes(q))).map((i) => i.id);
  }, [model, query]);
  const hot = useMemo(() => {
    if (hover) return new Set([hover, ...(model.neighbors.get(hover) ?? [])]);
    if (matches.length) return new Set(matches);
    // ui.highlightedIds only dims when it names something on the canvas (camera focus never washes out the viewport)
    const known = highlighted.filter((id) => model.items.some((i) => i.id === id));
    if (known.length) return new Set(known.flatMap((id) => [id, ...(model.neighbors.get(id) ?? [])]));
    return null;
  }, [hover, matches, highlighted, model]);

  // ---- React Flow nodes/edges
  const nodes = useMemo<ItemNode[]>(() => {
    const out: ItemNode[] = [];
    const memberHot = (gid: string) => model.items.some((i) => i.kind === 'agent' && i.group === gid && hot?.has(i.id));
    const ordered: Item[] = [...model.items.filter((i) => i.kind === 'group'), ...model.items.filter((i) => i.kind !== 'group')];
    for (const it of ordered) {
      const p = pos[it.id];
      if (!p) continue;
      const isGroup = it.kind === 'group';
      const d: ItemData = {
        item: it, halted, selected: it.id === selectedId,
        hot: !!hot && (isGroup ? memberHot(it.id) : hot.has(it.id)),
        dim: !!hot && (isGroup ? !memberHot(it.id) : !hot.has(it.id)),
        enterFrom: enter[it.id],
        metrics: metrics[it.id]?.lines, meter: metrics[it.id]?.meter, onToggle: isGroup ? toggleGroup : undefined,
      };
      const n: Node<ItemData> = {
        id: it.id, type: isGroup ? 'region' : it.kind, position: { x: p.x, y: p.y }, data: d, parentId: p.parent ?? undefined,
        draggable: true, selectable: it.kind === 'agent', connectable: false, zIndex: isGroup ? -1 : it.kind === 'resource' && it.cls === 'tool' ? 2 : 1,
        width: p.w, height: p.h, style: isGroup ? { width: p.w, height: p.h } : undefined,
      };
      out.push(n);
    }
    return out;
  }, [model, pos, hot, halted, selectedId, enter, metrics, toggleGroup]);

  const edges = useMemo<LinkEdge[]>(() => {
    const out: LinkEdge[] = [];
    const now = performance.now();
    for (const l of model.links) {
      const a = absOf(pos, l.source);
      const b = absOf(pos, l.target);
      if (!a || !b) continue;
      const touched = !!hot && hot.has(l.source) && hot.has(l.target) && (!hover || l.source === hover || l.target === hover);
      const show = l.kind === 'hierarchy' ? layers.has('hierarchy') : l.kind === 'flow' ? layers.has('flow')
        : l.kind === 'use' ? layers.has('resources') : layers.has('people');
      if (!show) continue;
      // attach on the sides that face each other
      const ps = pos[l.source];
      const pt = pos[l.target];
      const dx = b.x + pt.w / 2 - (a.x + ps.w / 2);
      const dy = b.y + pt.h / 2 - (a.y + ps.h / 2);
      const vertical = Math.abs(dy) >= Math.abs(dx) * 0.45;
      const [sh, th] = vertical ? (dy > 0 ? ['sb', 'tt'] : ['st', 'tb']) : dx > 0 ? ['sr', 'tl'] : ['sl', 'tr'];
      out.push({
        id: l.id, source: l.source, target: l.target, sourceHandle: sh, targetHandle: th, type: 'mobius', selectable: false, focusable: false,
        zIndex: touched || hoverEdge === l.id ? 2 : 0,
        data: { link: l, hot: touched, dim: !!hot && !touched, active: playing && (active[l.id] ?? 0) > now - ACTIVE_MS, playing, traffic: traffic[l.id] ?? null, hover: hoverEdge === l.id },
      });
    }
    return out;
  }, [model, pos, hot, hover, layers, active, playing, traffic, hoverEdge]);

  // ---- message activity marks links active for a moment
  const onActive = useCallback((id: string) => setActive((a) => ({ ...a, [id]: performance.now() })), []);
  useEffect(() => {
    if (!Object.keys(active).length) return;
    const t = setTimeout(() => {
      const cut = performance.now() - ACTIVE_MS;
      setActive((a) => Object.fromEntries(Object.entries(a).filter(([, v]) => v > cut)));
    }, ACTIVE_MS + 50);
    return () => clearTimeout(t);
  }, [active]);

  // ---- camera: fit on first layout / new nodes (unless the user moved), ui.camera requests on nonce change
  const userMoved = useRef(false);
  const appliedNonce = useRef<number | null>(null);
  const lastCount = useRef(0);
  useEffect(() => {
    if (!layoutVersion) return;
    const cam = camera && camera.nonce !== appliedNonce.current ? camera : null;
    if (cam) {
      const ids = cam.ids.filter((id) => rf.getInternalNode(id));
      if (!ids.length && cam.ids.length) return; // wait for the nodes to be laid out
      appliedNonce.current = cam.nonce;
      const duration = cam.durationMs ?? 800;
      if (!ids.length) void rf.fitView({ duration, padding: FIT_PAD });
      else if (cam.zoom) {
        const box = rf.getNodesBounds(ids);
        void rf.setCenter(box.x + box.width / 2, box.y + box.height / 2, { zoom: cam.zoom, duration });
      } else void rf.fitView({ nodes: ids.map((id) => ({ id })), duration, padding: 0.35, maxZoom: 1.5 });
      userMoved.current = true;
      return;
    }
    if (nodes.length !== lastCount.current && !userMoved.current) void rf.fitView({ duration: lastCount.current ? 600 : 0, padding: FIT_PAD, maxZoom: 1.1 });
    lastCount.current = nodes.length;
    // nodes.length read at layout completion only
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [layoutVersion, camera?.nonce, rf]);

  const fit = useCallback(() => { userMoved.current = false; void rf.fitView({ duration: 320, padding: FIT_PAD, maxZoom: 1.1 }); }, [rf]);

  // Refit when the pane resizes (e.g. a dock opens) unless the user or a camera beat moved the view.
  const rootRef = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const el = rootRef.current;
    if (!el) return;
    let w = el.clientWidth, h = el.clientHeight;
    const ro = new ResizeObserver(() => {
      if (el.clientWidth === w && el.clientHeight === h) return;
      w = el.clientWidth; h = el.clientHeight;
      if (!userMoved.current) void rf.fitView({ duration: 240, padding: FIT_PAD, maxZoom: 1.1 });
    });
    ro.observe(el);
    return () => ro.disconnect();
  }, [rf]);

  // ---- preferences
  const toggleLayer = useCallback((id: LayerId) => setLayers((s) => {
    const n = new Set(s);
    if (n.has(id)) n.delete(id); else n.add(id);
    setPref('layers2', [...n]);
    return n;
  }), []);
  const chooseGroup = useCallback((g: GroupBy) => { setGroupBy(g); setPref('groupBy', g); }, []);
  const toggleMinimap = useCallback(() => setMinimap((v) => { setPref('minimap', !v); return !v; }), []);
  const toggleLegend = useCallback(() => setLegendOpen((v) => { setPref('legend', !v); return !v; }), []);
  const submitSearch = useCallback(() => {
    if (!matches.length) return;
    useMobius.getState().highlight(matches);
    useMobius.getState().focus(matches, { durationMs: 600 });
  }, [matches]);

  // ---- keyboard: F fit, / search, 1–6 layers
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const t = e.target as HTMLElement | null;
      if (e.ctrlKey || e.metaKey || e.altKey || (t && (t.isContentEditable || /^(INPUT|TEXTAREA|SELECT)$/.test(t.tagName)))) return;
      if (e.key === 'f' || e.key === 'F') { e.preventDefault(); fit(); }
      else if (e.key === '/') { e.preventDefault(); searchRef.current?.focus(); }
      else if (/^[1-6]$/.test(e.key)) { e.preventDefault(); toggleLayer(LAYERS[Number(e.key) - 1].id); }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [fit, toggleLayer]);

  // ---- interaction
  const onEnter: NodeMouseHandler<ItemNode> = useCallback((_, n) => { if (n.type !== 'region') setHover(n.id); }, []);
  const onLeave: NodeMouseHandler<ItemNode> = useCallback(() => setHover(null), []);
  const onClick: NodeMouseHandler<ItemNode> = useCallback((_, n) => { if (n.type === 'agent' && !(n.data.item.kind === 'agent' && n.data.item.placeholder)) useMobius.getState().selectAgent(n.id); }, []);
  const onDouble: NodeMouseHandler<ItemNode> = useCallback((_, n) => useMobius.getState().focus([n.id], { zoom: 1.4, durationMs: 600 }), []);
  const onDragStop: OnNodeDrag<ItemNode> = useCallback((_, n) => {
    const p = posRef.current[n.id];
    if (!p) return;
    const next = { ...p, x: n.position.x, y: n.position.y };
    setPos((s) => ({ ...s, [n.id]: next }));
    pins.current = { ...pins.current, [n.id]: next };
    savePositions(projectId, pins.current);
  }, [projectId]);
  const onDrag: OnNodeDrag<ItemNode> = useCallback((_, n) => setPos((s) => (s[n.id] ? { ...s, [n.id]: { ...s[n.id], x: n.position.x, y: n.position.y } } : s)), []);
  const onEdgeEnter: EdgeMouseHandler<LinkEdge> = useCallback((_, e) => setHoverEdge(e.id), []);
  const onEdgeLeave: EdgeMouseHandler<LinkEdge> = useCallback(() => setHoverEdge(null), []);

  const empty = !data.agents.length;

  return (
    <div ref={rootRef} className={`cv-root ${playing ? 'is-playing' : 'is-paused'} ${hot ? 'has-hot' : ''}`} data-demo-id="canvas">
      <ReactFlow<ItemNode, LinkEdge>
        nodes={nodes} edges={edges} nodeTypes={NODE_TYPES} edgeTypes={EDGE_TYPES}
        colorMode={theme === 'ink' ? 'dark' : 'light'} minZoom={0.15} maxZoom={2.5}
        onNodeMouseEnter={onEnter} onNodeMouseLeave={onLeave} onNodeClick={onClick} onNodeDoubleClick={onDouble}
        onNodeDrag={onDrag} onNodeDragStop={onDragStop} onPaneClick={() => useMobius.getState().highlight([])}
        onEdgeMouseEnter={onEdgeEnter} onEdgeMouseLeave={onEdgeLeave}
        onMoveStart={(e) => { if (e) userMoved.current = true; }}
        nodesConnectable={false} elementsSelectable zoomOnDoubleClick={false} proOptions={{ hideAttribution: true }}
      >
        <Background id="minor" variant={BackgroundVariant.Lines} gap={8} lineWidth={0.5} className="cv-bg cv-bg--minor" />
        <Background id="major" variant={BackgroundVariant.Lines} gap={40} lineWidth={0.75} className="cv-bg cv-bg--major" />
        <Readout />
        {minimap && <MiniMap className="cv-minimap" position="top-right" pannable zoomable nodeStrokeWidth={1} nodeBorderRadius={4} ariaLabel={t('canvas.view.minimap')} />}
        <FlowDots playing={playing} pairToLink={model.pairToLink} visible={model.visible} onActive={onActive} />
      </ReactFlow>
      {empty && (
        <div className="cv-hint" role="note">
          <p>{t('canvas.empty.title')}</p>
          <p className="muted">{t('canvas.empty.hint')}</p>
        </div>
      )}
      {legendOpen ? <Legend onClose={toggleLegend} /> : <button type="button" className="cv-lg-pill" data-demo-id="canvas-legend-open" onClick={toggleLegend}>{t('canvas.view.key')}</button>}
      <Toolbar ref={searchRef} layers={layers} onToggleLayer={toggleLayer} groupBy={groupBy} onGroupBy={chooseGroup}
        query={query} onQuery={setQuery} onSearchSubmit={submitSearch} matchCount={matches.length}
        minimap={minimap} onMinimap={toggleMinimap} playing={playing} onPlay={() => setPlaying((v) => !v)}
        legend={legendOpen} onLegend={toggleLegend}
        onFit={fit} onZoomIn={() => void rf.zoomIn({ duration: 200 })} onZoomOut={() => void rf.zoomOut({ duration: 200 })} />
    </div>
  );
}

/** Instrument read-out: 100 px scale bar (flow units) plus pointer coordinates and zoom, bottom-left. */
function Readout() {
  const { x, y, zoom } = useViewport();
  const rf = useReactFlow();
  const [pt, setPt] = useState<{ x: number; y: number } | null>(null);
  useEffect(() => {
    const pane = document.querySelector('.cv-root .react-flow__pane');
    if (!pane) return;
    const move = (e: Event) => { const m = e as MouseEvent; setPt(rf.screenToFlowPosition({ x: m.clientX, y: m.clientY })); };
    const out = () => setPt(null);
    pane.addEventListener('mousemove', move);
    pane.addEventListener('mouseleave', out);
    return () => { pane.removeEventListener('mousemove', move); pane.removeEventListener('mouseleave', out); };
  }, [rf]);
  const fmt = (v: number) => Math.round(v).toString().replace('-', '\u2212');
  const cx = pt?.x ?? -x / zoom;
  const cy = pt?.y ?? -y / zoom;
  return (
    <div className="cv-readout" aria-hidden="true">
      <span className="cv-scale"><span className="cv-scale__bar" style={{ width: 100 * zoom }} /><span className="sl-num">100 px</span></span>
      <span className="sl-num cv-readout__xy">x {fmt(cx)} · y {fmt(cy)} · {zoom.toFixed(2)}×</span>
    </div>
  );
}
