// Travelling message dots: monitor events (data flow, messages, tool calls, memory I/O) ride the drawn edge path source → target on one rAF loop.
import { useEffect, useRef } from 'react';
import { ViewportPortal, useReactFlow, type InternalNode } from '@xyflow/react';
import { useMobius } from '../../core/data';
import { eventEnds } from './metrics';

const MAX_DOTS = 200;
const TRAVEL_MS = 1300;
const FLOW_TYPES: Record<string, true> = { DATA_FLOW: true, MESSAGE_SENT: true, TOOL_CALL: true, MEMORY_READ: true, MEMORY_WRITE: true };

interface Dot { path: SVGPathElement | null; rev: boolean; x0: number; y0: number; x1: number; y1: number; t0: number; kind: string }

/** Centre of a node in flow coordinates (fallback when no edge is drawn). */
function centre(n: InternalNode) {
  return { x: n.internals.positionAbsolute.x + (n.measured.width ?? 0) / 2, y: n.internals.positionAbsolute.y + (n.measured.height ?? 0) / 2 };
}

/** Dot layer; calls onActive(linkId) whenever a message uses a drawn link. */
export function FlowDots({ playing, pairToLink, visible, onActive }: {
  playing: boolean; pairToLink: Map<string, string>; visible: (id: string) => string | null; onActive: (linkId: string) => void;
}) {
  const rf = useReactFlow();
  const dots = useRef<Dot[]>([]);
  const circles = useRef<(SVGCircleElement | null)[]>([]);
  const live = useRef({ playing, pairToLink, visible, onActive });
  live.current = { playing, pairToLink, visible, onActive };

  // spawn dots for new events
  useEffect(() => {
    const reduced = matchMedia('(prefers-reduced-motion: reduce)').matches;
    let seen = new Set(useMobius.getState().monitorEvents.map((e) => e.eventId));
    return useMobius.subscribe((s, prev) => {
      if (s.monitorEvents === prev.monitorEvents) return;
      const next = new Set<string>();
      for (const e of s.monitorEvents) {
        next.add(e.eventId);
        if (seen.has(e.eventId) || !FLOW_TYPES[e.type]) continue;
        const L = live.current;
        const [from, to] = eventEnds(e, (id) => !!rf.getInternalNode(id), L.visible);
        if (!from || !to || from === to) continue;
        const fwd = L.pairToLink.get(from + '>' + to);
        const back = fwd ? undefined : L.pairToLink.get(to + '>' + from);
        const linkId = fwd ?? back;
        if (linkId) L.onActive(linkId);
        if (!L.playing || reduced) continue;
        const path = linkId ? document.querySelector<SVGPathElement>(`.cv-root .react-flow__edge[data-id="${CSS.escape(linkId)}"] path.cv-edge`) : null;
        const a = centre(rf.getInternalNode(from)!);
        const b = centre(rf.getInternalNode(to)!);
        if (dots.current.length >= MAX_DOTS) dots.current.shift();
        dots.current.push({ path, rev: !!back, x0: a.x, y0: a.y, x1: b.x, y1: b.y, t0: performance.now(), kind: e.type });
      }
      seen = next;
    });
  }, [rf]);

  // one animation loop drives the fixed circle pool
  useEffect(() => {
    let raf = 0;
    const ease = (t: number) => (t < 0.5 ? 2 * t * t : 1 - (-2 * t + 2) ** 2 / 2);
    const frame = (now: number) => {
      dots.current = dots.current.filter((d) => now - d.t0 < TRAVEL_MS);
      if (!live.current.playing) dots.current = [];
      for (let i = 0; i < MAX_DOTS; i++) {
        const c = circles.current[i];
        if (!c) continue;
        const d = dots.current[i];
        if (!d) { if (c.style.opacity !== '0') c.style.opacity = '0'; continue; }
        const t = ease(Math.min(1, (now - d.t0) / TRAVEL_MS));
        let px = d.x0 + (d.x1 - d.x0) * t;
        let py = d.y0 + (d.y1 - d.y0) * t;
        if (d.path?.isConnected) {
          const len = d.path.getTotalLength();
          const p = d.path.getPointAtLength(len * (d.rev ? 1 - t : t));
          px = p.x; py = p.y;
        }
        c.setAttribute('cx', String(px));
        c.setAttribute('cy', String(py));
        c.setAttribute('class', `cv-dot cv-dot--${d.kind.toLowerCase()}`);
        c.style.opacity = String(t < 0.1 ? t * 10 : t > 0.9 ? (1 - t) * 10 : 1);
      }
      raf = requestAnimationFrame(frame);
    };
    raf = requestAnimationFrame(frame);
    return () => cancelAnimationFrame(raf);
  }, []);

  return (
    <ViewportPortal>
      <svg className="cv-dots" width="1" height="1" aria-hidden="true">
        {Array.from({ length: MAX_DOTS }, (_, i) => (
          <circle key={i} ref={(el) => { circles.current[i] = el; }} r={3.5} cx={0} cy={0} style={{ opacity: 0 }} />
        ))}
      </svg>
    </ViewportPortal>
  );
}
