// Agent workflow graph (React Flow): genome genes as nodes with kind glyphs, live data flow along edges, diff marks.
import { memo, useMemo } from 'react';
import { BaseEdge, EdgeLabelRenderer, Handle, Position, ReactFlow, getBezierPath, type Edge, type EdgeProps, type Node, type NodeProps } from '@xyflow/react';
import '@xyflow/react/dist/style.css';
import { SvgIcon } from '../../core/ui';
import type { NodeGene, NodeKind, NodeStat } from '../../core/data/types';
import { useT } from '../../core/i18n';
import { enumLabel, type DiffMark, type GraphGenome } from './model';

/** Hairline glyph paths per node kind (24x24, 1.25 stroke). */
const KIND_GLYPH: Record<NodeKind, string> = {
  INPUT: 'M4 12h11M11 8l4 4-4 4M19 5v14',
  OUTPUT: 'M5 5v14M9 12h11M16 8l4 4-4 4',
  LLM: 'M12 4l2 5 5 2-5 2-2 5-2-5-5-2 5-2z',
  DECISION: 'M12 3l8 9-8 9-8-9zM12 9v3M12 15h.01',
  CODE: 'M9 7l-5 5 5 5M15 7l5 5-5 5',
  TOOL: 'M14.5 5.5a4 4 0 0 0-5 5L4 16l4 4 5.5-5.5a4 4 0 0 0 5-5l-2.5 2.5-2.5-.5-.5-2.5z',
  LAB: 'M9.5 3.5h5M10.5 3.5v6L5 19a1.5 1.5 0 0 0 1.3 2h11.4A1.5 1.5 0 0 0 19 19l-5.5-9.5v-6M7.5 15h9',
  MEMORY_READ: 'M5 6c0-1.4 3.1-2.5 7-2.5s7 1.1 7 2.5v12c0 1.4-3.1 2.5-7 2.5S5 19.4 5 18zM5 6c0 1.4 3.1 2.5 7 2.5S19 7.4 19 6M9 13l3 3 3-3',
  MEMORY_WRITE: 'M5 6c0-1.4 3.1-2.5 7-2.5s7 1.1 7 2.5v12c0 1.4-3.1 2.5-7 2.5S5 19.4 5 18zM5 6c0 1.4 3.1 2.5 7 2.5S19 7.4 19 6M9 15l3-3 3 3',
  SUBAGENT_CALL: 'M8 9a3 3 0 1 0 0-.01M4 20c.6-3 2-4.5 4-4.5s3.4 1.5 4 4.5M14 12h6M17 9l3 3-3 3',
};

/** Node-kind glyph. */
export function KindGlyph({ kind, size = 18 }: { kind: NodeKind; size?: number }) {
  return (
    <svg width={size} height={size} viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth={1.25} strokeLinecap="round" strokeLinejoin="round" aria-hidden>
      <path d={KIND_GLYPH[kind] ?? 'M12 12h.01'} />
    </svg>
  );
}

interface GeneData extends Record<string, unknown> {
  gene: NodeGene; stat?: NodeStat; active: boolean; failed: boolean; selected: boolean; mark: DiffMark; iconId?: string; compact: boolean;
}

/** One gene card: glyph, kind, module and live badges. */
const GeneNode = memo(function GeneNode({ data }: NodeProps<Node<GeneData>>) {
  const { gene, stat, active, failed, selected, mark, iconId, compact } = data;
  const t = useT();
  return (
    <div className={`ag-node is-${mark} ${active ? 'is-active' : ''} ${failed ? 'is-failed' : ''} ${selected ? 'is-selected' : ''}`}
      data-demo-id={`workflow-node-${gene.geneId}`}>
      <Handle type="target" position={Position.Top} className="ag-handle" />
      <span className="ag-node__icon">{iconId ? <SvgIcon id={iconId} size={20} /> : <KindGlyph kind={gene.kind} size={20} />}</span>
      <span className="ag-node__text">
        <span className="ag-node__title">{gene.geneId}</span>
        <span className="ag-node__kind">{enumLabel('nodekind', gene.kind)}</span>
      </span>
      {!compact && stat && (
        <span className="ag-node__badges mono">
          <span title={t('agent.header.cpm')}>{stat.callsPerMinute}/m</span>
          <span title={t('agent.header.latency')}>{stat.avgLatencyMs}ms</span>
          {stat.failures > 0 && <span className="is-fail" title={t('agent.enum.status.failed')}>{stat.failures}×</span>}
        </span>
      )}
      {mark !== 'same' && <span className={`ag-node__mark is-${mark}`}>{enumLabel('change', mark)}</span>}
      <Handle type="source" position={Position.Bottom} className="ag-handle" />
    </div>
  );
});

interface FlowData extends Record<string, unknown> { active: boolean; condition?: string | null; ghost: boolean }

/** Thin edge with an optional condition label and a travelling dot while data flows. */
function FlowEdge({ id, sourceX, sourceY, targetX, targetY, sourcePosition, targetPosition, data }: EdgeProps<Edge<FlowData>>) {
  const [path, lx, ly] = getBezierPath({ sourceX, sourceY, targetX, targetY, sourcePosition, targetPosition });
  return (
    <>
      <BaseEdge id={id} path={path} className={`ag-edge ${data?.active ? 'is-active' : ''} ${data?.ghost ? 'is-ghost' : ''} ${data?.condition ? 'is-cond' : ''}`} />
      {data?.active && (
        <g className="ag-flowdot">
          <circle r={2.6} fill="currentColor"><animateMotion dur="0.9s" repeatCount="indefinite" path={path} /></circle>
          <circle r={2} fill="currentColor" opacity={0.5}><animateMotion dur="0.9s" begin="0.45s" repeatCount="indefinite" path={path} /></circle>
        </g>
      )}
      {data?.condition && (
        <EdgeLabelRenderer>
          <span className="ag-edge-label mono" style={{ transform: `translate(-50%,-50%) translate(${lx}px,${ly}px)` }}>{data.condition}</span>
        </EdgeLabelRenderer>
      )}
    </>
  );
}

const nodeTypes = { gene: GeneNode };
const edgeTypes = { flow: FlowEdge };

/** Top-down layered layout: row = longest-path depth; column = branch index inherited from the first parent. */
function layout(nodes: NodeGene[], edges: { from: string; to: string }[]) {
  const depth = new Map<string, number>(nodes.map((n) => [n.geneId, 0]));
  for (let i = 0; i < nodes.length; i++) {
    edges.forEach((e) => {
      if (depth.has(e.from) && depth.has(e.to) && depth.get(e.to)! < depth.get(e.from)! + 1 && depth.get(e.from)! < nodes.length) depth.set(e.to, depth.get(e.from)! + 1);
    });
  }
  const col = new Map<string, number>();
  const order = [...nodes].sort((a, b) => depth.get(a.geneId)! - depth.get(b.geneId)!);
  order.forEach((n) => {
    if (!col.has(n.geneId)) col.set(n.geneId, 0);
    edges.filter((e) => e.from === n.geneId).forEach((e, i) => { if (!col.has(e.to)) col.set(e.to, col.get(n.geneId)! + i); });
  });
  const taken = new Set<string>();
  const pos = new Map<string, { x: number; y: number }>();
  order.forEach((n) => {
    const d = depth.get(n.geneId)!;
    let c = col.get(n.geneId)!;
    while (taken.has(`${d}:${c}`)) c += 1;
    taken.add(`${d}:${c}`);
    pos.set(n.geneId, { x: c * 260, y: d * 76 });
  });
  return pos;
}

/** Props of the workflow graph. */
export interface WorkflowProps {
  genome: GraphGenome; stats?: NodeStat[]; activeNodes?: Set<string>; activeEdges?: Set<string>; failed?: Set<string>;
  selected?: string | null; onSelect?: (geneId: string) => void; marks?: Map<string, DiffMark>; ghosts?: NodeGene[];
  icon?: (gene: NodeGene) => string | undefined; compact?: boolean;
}

/** React Flow rendering of a genome workflow. */
export function Workflow({ genome, stats, activeNodes, activeEdges, failed, selected, onSelect, marks, ghosts = [], icon, compact = false }: WorkflowProps) {
  const { nodes, edges } = useMemo(() => {
    const all = [...genome.nodes, ...ghosts];
    const pos = layout(all, genome.edges);
    const statBy = new Map((stats ?? []).map((s) => [s.geneId, s]));
    const nodes: Node<GeneData>[] = all.map((g) => ({
      id: g.geneId, type: 'gene', position: pos.get(g.geneId)!, draggable: false,
      data: { gene: g, stat: statBy.get(g.geneId), active: !!activeNodes?.has(g.geneId), failed: !!failed?.has(g.geneId), selected: selected === g.geneId, mark: marks?.get(g.geneId) ?? 'same', iconId: icon?.(g), compact },
    }));
    const edges: Edge<FlowData>[] = genome.edges.map((e, i) => ({
      id: `${e.from}->${e.to}#${i}`, source: e.from, target: e.to, type: 'flow',
      data: { active: !!activeEdges?.has(`${e.from}->${e.to}`), condition: e.condition, ghost: false },
    }));
    return { nodes, edges };
  }, [genome, ghosts, stats, activeNodes, activeEdges, failed, selected, marks, icon, compact]);
  return (
    <div className="ag-flow">
      <ReactFlow nodes={nodes} edges={edges} nodeTypes={nodeTypes} edgeTypes={edgeTypes} fitView fitViewOptions={{ padding: 0.18 }}
        nodesConnectable={false} proOptions={{ hideAttribution: true }} minZoom={0.2} onNodeClick={(_, n) => onSelect?.(n.id)} />
    </div>
  );
}
