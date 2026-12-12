// Vault graph renderers: 3D (react-force-graph-3d, hairline outlined shapes) and an SVG 2D fallback.
import { lazy, Suspense, useEffect, useMemo, useRef, useState } from 'react';
import * as THREE from 'three';
import type { GraphNode } from '../../core/data/types';
import { Spinner } from '../../core/ui';
import { useMobius } from '../../core/data/store';
import { useT } from '../../core/i18n';

export interface FGNode { id: string; data: GraphNode; bornAt: number; x?: number; y?: number; z?: number }
export interface FGLink { key: string; source: string | FGNode; target: string | FGNode; bornAt: number }
export interface FGData { nodes: FGNode[]; links: FGLink[] }

const ForceGraph3D = lazy(() => import('react-force-graph-3d'));
const FRESH_MS = 4000;
const reducedMotion = () => matchMedia('(prefers-reduced-motion: reduce)').matches;

/** Vault scope bucket: platform/public notes, group (lab) notes, private agent notes. */
export function scopeOf(n: GraphNode): 'public' | 'group' | 'private' {
  const s = n.scope.toLowerCase();
  return s === 'private' ? 'private' : s === 'group' ? 'group' : 'public';
}
/** Canonical note kind (backend and fixtures differ in case; "manual" notes are platform docs). */
export function kindOf(n: GraphNode): string {
  const k = n.kind.toUpperCase();
  return k === 'MANUAL' || k === 'DOC' ? 'PLATFORM_DOC' : k;
}
/** True when a WebGL context can be created. */
export function hasWebGL(): boolean {
  try {
    const c = document.createElement('canvas');
    return !!(c.getContext('webgl2') || c.getContext('webgl'));
  } catch { return false; }
}

/** Note kind → design token (kind-* / cat-* series), shared by 3D, 2D and the legend. */
export const KIND_TOKEN: Record<string, string> = {
  PLATFORM_DOC: '--kind-external', SKILL: '--kind-tool', LESSON: '--cat-3', SOURCE: '--kind-software', PERSON: '--kind-person',
};
/** Token for a canonical note kind (unknown kinds read as memory). */
export const kindToken = (k: string) => KIND_TOKEN[k] ?? '--kind-memory';

/** Resolves kind colours and line/ink tokens from the active preset (re-read when theme or design changes). */
function usePalette() {
  const theme = useMobius((s) => s.ui.theme);
  const design = useMobius((s) => (s.ui as { design?: string }).design);
  return useMemo(() => {
    const cs = getComputedStyle(document.documentElement);
    const v = (n: string, fb: string) => cs.getPropertyValue(n).trim() || fb;
    const ink = v('--ink', theme === 'ink' ? '#e8e6e1' : '#1d1f24');
    return { kind: (k: string) => v(kindToken(k), ink), line: v('--line-strong', ink), ink: v('--flow', ink) };
  }, [theme, design]);
}

/** Geometry per note kind (outlined via EdgesGeometry). */
function geometryFor(kind: string): THREE.BufferGeometry {
  switch (kind) {
    case 'PLATFORM_DOC': return new THREE.BoxGeometry(14, 14, 14);
    case 'SKILL': return new THREE.OctahedronGeometry(11);
    case 'LESSON': return new THREE.TetrahedronGeometry(12);
    case 'SOURCE': return new THREE.CylinderGeometry(7, 7, 13, 6);
    case 'PERSON': return new THREE.TorusGeometry(7, 1.8, 4, 16);
    default: return new THREE.IcosahedronGeometry(8);
  }
}

/** Measures an element's size. */
function useSize<T extends HTMLElement>() {
  const ref = useRef<T>(null);
  const [size, setSize] = useState({ w: 800, h: 480 });
  useEffect(() => {
    const el = ref.current;
    if (!el) return;
    const ro = new ResizeObserver(([e]) => setSize({ w: Math.round(e.contentRect.width), h: Math.round(e.contentRect.height) }));
    ro.observe(el);
    return () => ro.disconnect();
  }, []);
  return [ref, size] as const;
}

/** 3D force graph; new links carry travelling particles for a few seconds (growth animation). */
export function Graph3D({ data, onNode }: { data: FGData; onNode: (n: FGNode) => void }) {
  const t = useT();
  const pal = usePalette();
  const [ref, size] = useSize<HTMLDivElement>();
  const [, setPulse] = useState(0);
  const fresh = data.links.some((l) => Date.now() - l.bornAt < FRESH_MS);
  useEffect(() => {
    if (!fresh) return;
    const timer = setTimeout(() => setPulse((p) => p + 1), FRESH_MS);
    return () => clearTimeout(timer);
  }, [fresh, data]);
  const nodeObject = useMemo(() => (n: object) => {
    const node = n as FGNode;
    const color = new THREE.Color(pal.kind(kindOf(node.data)));
    const geo = geometryFor(kindOf(node.data));
    const g = new THREE.Group();
    const ghost = node.data.invalidated;
    g.add(new THREE.LineSegments(new THREE.EdgesGeometry(geo), new THREE.LineBasicMaterial({ color, transparent: true, opacity: ghost ? 0.18 : 0.95 })));
    g.add(new THREE.Mesh(geo, new THREE.MeshBasicMaterial({ color, transparent: true, opacity: ghost ? 0.02 : 0.28, depthWrite: false })));
    return g;
  }, [pal]);
  const now = Date.now();
  return (
    <div ref={ref} className="ins-graph__canvas" data-demo-id="knowledge-graph-3d">
      <Suspense fallback={<Spinner label={t('insights.graph.loading')} />}>
        <ForceGraph3D
          graphData={data as never}
          width={size.w} height={size.h}
          backgroundColor="rgba(0,0,0,0)"
          showNavInfo={false}
          nodeId="id"
          nodeLabel={(n: object) => (n as FGNode).data.title}
          nodeThreeObject={nodeObject}
          linkColor={() => pal.line}
          linkOpacity={0.5}
          linkWidth={0}
          linkDirectionalParticles={(l: object) => (now - (l as FGLink).bornAt < FRESH_MS && !reducedMotion() ? 3 : 0)}
          linkDirectionalParticleWidth={1.6}
          linkDirectionalParticleSpeed={0.012}
          linkDirectionalParticleColor={() => pal.ink}
          warmupTicks={reducedMotion() ? 120 : 0}
          cooldownTime={8000}
          onNodeClick={(n: object) => onNode(n as FGNode)}
        />
      </Suspense>
    </div>
  );
}

/** SVG fallback: notes on rings by kind, links as hairlines. */
export function Graph2D({ data, onNode }: { data: FGData; onNode: (n: FGNode) => void }) {
  const t = useT();
  const [ref, size] = useSize<HTMLDivElement>();
  const pos = useMemo(() => {
    const m = new Map<string, [number, number]>();
    const cx = size.w / 2, cy = size.h / 2, r = Math.min(cx, cy) - 24;
    data.nodes.forEach((n, i) => {
      const a = (i / Math.max(1, data.nodes.length)) * Math.PI * 2;
      const rr = r * (0.45 + 0.55 * ((i % 3) / 2));
      m.set(n.id, [cx + Math.cos(a) * rr, cy + Math.sin(a) * rr]);
    });
    return m;
  }, [data.nodes, size]);
  const id = (x: string | FGNode) => (typeof x === 'string' ? x : x.id);
  return (
    <div ref={ref} className="ins-graph__canvas">
      <svg width={size.w} height={size.h} className="ins-graph2d" role="img" aria-label={t('insights.graph.aria')}>
        {data.links.map((l) => {
          const a = pos.get(id(l.source)), b = pos.get(id(l.target));
          return a && b ? <line key={l.key} x1={a[0]} y1={a[1]} x2={b[0]} y2={b[1]} className="ins-graph2d__link" /> : null;
        })}
        {data.nodes.map((n) => {
          const p = pos.get(n.id)!;
          return (
            <g key={n.id} transform={`translate(${p[0]},${p[1]})`} style={{ ['--k' as string]: `var(${kindToken(kindOf(n.data))})` }} className={`ins-graph2d__node is-${scopeOf(n.data)} ${n.data.invalidated ? 'is-ghost' : ''}`}
              onClick={() => onNode(n)} tabIndex={0} onKeyDown={(e) => e.key === 'Enter' && onNode(n)} data-demo-id={'knowledge-node-' + n.id}>
              {kindOf(n.data) === 'PLATFORM_DOC' ? <rect x={-5} y={-5} width={10} height={10} /> : kindOf(n.data) === 'SKILL' ? <path d="M0 -7 L7 0 L0 7 L-7 0Z" /> : kindOf(n.data) === 'LESSON' ? <path d="M0 -7 L6 5 L-6 5Z" /> : <circle r={5} />}
              <title>{n.data.title}</title>
            </g>
          );
        })}
      </svg>
    </div>
  );
}
