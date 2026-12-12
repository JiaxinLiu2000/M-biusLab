// Custom edge: smooth bezier coloured by link type, width by recent traffic, slow marching dashes plus particles that sit mid-edge in stills; hover tooltip.
import { memo } from 'react';
import { BaseEdge, EdgeLabelRenderer, getBezierPath, type Edge, type EdgeProps } from '@xyflow/react';
import { enumLabel, type Link } from './model';
import { useT } from '../../core/i18n';

/** Traffic seen on a link in the recent event window. */
export interface Traffic { events: number; bytes: number; last: string | null }
export type LinkData = { link: Link; dim: boolean; hot: boolean; active: boolean; playing: boolean; traffic: Traffic | null; hover: boolean };
export type LinkEdge = Edge<LinkData>;

/** Flow family of a link (drives colour + particles). */
export function flowClass(l: Link): string {
  if (l.kind === 'flow') return 'flow';
  if (l.kind !== 'use') return l.kind;
  return l.cls === 'memory' || l.cls === 'workspace' ? 'memory' : l.cls === 'device' || l.cls === 'software' ? 'device' : l.cls === 'external' ? 'external' : 'tool';
}

/** One link; particles use SVG animateMotion with staggered negative begins so they are spread along the path at any instant. */
export const MobiusEdge = memo(function MobiusEdge({ id, sourceX, sourceY, targetX, targetY, sourcePosition, targetPosition, data }: EdgeProps<LinkEdge>) {
  const t = useT();
  const [path, lx, ly] = getBezierPath({ sourceX, sourceY, targetX, targetY, sourcePosition, targetPosition, curvature: 0.32 });
  if (!data) return null;
  const l = data.link;
  const fc = flowClass(l);
  const n = data.traffic?.events ?? 0;
  const width = l.kind === 'hierarchy' || l.kind === 'presence' ? 1.1 : 1.4 + Math.min(3.2, Math.log2(1 + n) * 0.7);
  const moving = data.playing && fc !== 'hierarchy' && fc !== 'presence';
  const particles = moving ? Math.min(4, 1 + Math.floor(Math.log2(1 + n))) + (data.active ? 1 : 0) : 0;
  const dur = fc === 'flow' ? 3.6 : 4.8;
  const cls = `cv-edge cv-edge--${l.kind} cv-fl--${fc} ${moving ? 'is-moving' : ''} ${data.dim ? 'is-dim' : ''} ${data.hot ? 'is-hot' : ''} ${data.active ? 'is-active' : ''}`;
  // default "each" activation is implied (its label is empty); only distinctive policies (k of N, batch, async) get a label
  const label = l.kind === 'flow' ? l.label || undefined : undefined;
  return (
    <>
      <BaseEdge id={id} path={path} className={cls} style={{ strokeWidth: width }} interactionWidth={14} />
      {particles > 0 && (
        <g className={`cv-pts cv-pt--${fc} ${data.dim ? 'is-dim' : ''}`} aria-hidden="true">
          {Array.from({ length: particles }, (_, i) => (
            <circle key={i} r={i === particles - 1 && data.active ? 3.6 : 2.4} className={i === particles - 1 && data.active ? 'is-bright' : undefined}>
              <animateMotion dur={`${dur}s`} repeatCount="indefinite" path={path} begin={`${(-dur * (i + 0.5)) / particles}s`} />
            </circle>
          ))}
        </g>
      )}
      {(label || data.hover) && (
        <EdgeLabelRenderer>
          {data.hover ? (
            <span className="cv-edge-tip nodrag nopan" style={{ transform: `translate(-50%, -100%) translate(${lx}px, ${ly - 8}px)` }} role="tooltip">
              <b>{enumLabel('edge', fc, t('canvas.edge.link'))}</b>{label ? ` · ${label}` : ''}{l.access ? ` · ${enumLabel('access', l.access)}` : ''}
              <span>{t(n === 1 ? 'canvas.edge.events.one' : 'canvas.edge.events.other', { n })}{data.traffic?.bytes ? ` · ${(data.traffic.bytes / 1024).toFixed(1)} KB` : ''}</span>
              {data.traffic?.last && <span className="cv-edge-tip__last">{data.traffic.last}</span>}
            </span>
          ) : (
            <span className={`cv-edge-label nodrag nopan ${data.dim ? 'is-dim' : ''} ${data.hot ? 'is-hot' : ''}`}
              style={{ transform: `translate(-50%, -50%) translate(${lx}px, ${ly}px)` }}>{label}</span>
          )}
        </EdgeLabelRenderer>
      )}
    </>
  );
});

export const EDGE_TYPES = { mobius: MobiusEdge };
