// Floating key (bottom-right): node kinds with their shapes/colours and edge types, hairline figure caption; collapsible.
import type { ReactNode } from 'react';
import { useT } from '../../core/i18n';

/** Mini shape sample for one node kind. */
function Shape({ kind }: { kind: string }) {
  const c = `var(--kind-${kind})`;
  const s = `var(--kind-${kind}-soft)`;
  const common = { fill: s, stroke: c, strokeWidth: 1.25 };
  const shapes: Record<string, ReactNode> = {
    master: <><rect x="3" y="3" width="34" height="16" rx="4" {...common} /><rect x="5.5" y="5.5" width="29" height="11" rx="2.5" fill="none" stroke={c} strokeWidth={0.75} /></>,
    agent: <><rect x="6" y="5" width="28" height="12" rx="2" {...common} /><rect x="6" y="5" width="3" height="12" fill={c} /></>,
    device: <><rect x="9" y="1.5" width="22" height="19" rx="3" {...common} /><circle cx="20" cy="9" r="4" fill="none" stroke={c} /></>,
    software: <><rect x="9" y="1.5" width="22" height="19" rx="3" {...common} /><path d="M14 8h12M14 12h8" stroke={c} /></>,
    memory: <><path d="M10 5c0-3 20-3 20 0v12c0 3-20 3-20 0z" {...common} /><path d="M10 5c0 3 20 3 20 0" fill="none" stroke={c} /></>,
    tool: <rect x="6" y="7" width="28" height="8" rx="4" {...common} />,
    external: <path d="M20 2l8 4.5v9L20 20l-8-4.5v-9z" {...common} />,
    person: <circle cx="20" cy="11" r="7" {...common} />,
    machine: <><rect x="12" y="3" width="16" height="5" rx="1" {...common} /><rect x="12" y="9" width="16" height="5" rx="1" {...common} /><rect x="12" y="15" width="16" height="5" rx="1" {...common} /></>,
  };
  return <svg width="40" height="22" viewBox="0 0 40 22" aria-hidden="true">{shapes[kind]}</svg>;
}

/** Edge sample in its flow colour. */
function Line({ fc, dashed }: { fc: string; dashed?: boolean }) {
  return (
    <svg width="40" height="12" aria-hidden="true">
      <line x1="2" y1="6" x2="38" y2="6" className={`cv-lg__line cv-fl--${fc}`} strokeDasharray={dashed ? '5 4' : undefined} />
      {dashed && <circle cx="24" cy="6" r="2.4" className={`cv-lg__pt cv-pt--${fc}`} />}
    </svg>
  );
}

const NODES = ['master', 'agent', 'device', 'software', 'memory', 'tool', 'external', 'person', 'machine'];
const EDGES: [string, boolean][] = [
  ['hierarchy', false], ['flow', true], ['tool', true], ['device', true], ['memory', true], ['external', true],
];

/** The legend panel; `onClose` collapses it (toolbar Legend button reopens). */
export function Legend({ onClose }: { onClose: () => void }) {
  const t = useT();
  return (
    <figure className="cv-lg sl-figure" aria-label={t('canvas.legend.label')} data-demo-id="canvas-legend" onKeyDown={(e) => e.key === 'Escape' && onClose()}>
      <span className="cv-lg__title">
        <span>{t('canvas.legend.title')}</span>
        <button type="button" className="cv-lg__close" aria-label={t('canvas.legend.collapse')} onClick={onClose}>
          <svg width="12" height="12" viewBox="0 0 16 16" fill="none" stroke="currentColor" strokeWidth="1.5" aria-hidden="true"><path d="M4 6l4 4 4-4" /></svg>
        </button>
      </span>
      <div className="cv-lg__cols">
        <ul aria-label={t('canvas.legend.nodeKinds')}>{NODES.map((k) => <li key={k}><Shape kind={k} /><span>{t(`canvas.legend.node.${k}`)}</span></li>)}</ul>
        <ul aria-label={t('canvas.legend.linkKinds')}>
          {EDGES.map(([k, d]) => <li key={k}><Line fc={k} dashed={d} /><span>{t(`canvas.legend.edge.${k}`)}</span></li>)}
          <li><span className="cv-lg__swatch" aria-hidden="true" /><span>{t('canvas.legend.region')}</span></li>
          <li><span className="cv-lg__callout" aria-hidden="true">12k</span><span>{t('canvas.legend.callout')}</span></li>
        </ul>
      </div>
      <figcaption className="sl-caption cv-lg__cap"><b>{t('canvas.legend.fig')}</b> {t('canvas.legend.caption')}</figcaption>
    </figure>
  );
}
