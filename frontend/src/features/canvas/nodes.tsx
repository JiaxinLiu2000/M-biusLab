// Custom React Flow nodes: master hub, sub-agent card, lab region, instrument tile, store cylinder, tool pill, endpoint hexagon, person chip, machine tile.
import { memo, type CSSProperties, type ReactNode } from 'react';
import { Handle, Position, type NodeProps, type Node } from '@xyflow/react';
import { SvgIcon, type Status } from '../../core/ui';
import { useT } from '../../core/i18n';
import { enumLabel, type Item, type Trigger } from './model';

export type ItemData = {
  item: Item; halted: boolean; dim: boolean; hot: boolean; selected: boolean; enterFrom?: { dx: number; dy: number };
  /** Metric callout lines drawn outside the node (Metrics layer). */
  metrics?: string[];
  /** Capacity / utilisation 0..1 for stores and instruments. */
  meter?: number;
  onToggle?: (groupId: string) => void;
};
export type ItemNode = Node<ItemData>;

const SIDES = [['t', Position.Top], ['b', Position.Bottom], ['l', Position.Left], ['r', Position.Right]] as const;
/** Invisible handles on all four sides; edges pick the pair facing each other. */
function Ports() {
  return (
    <>
      {SIDES.map(([k, p]) => <Handle key={'s' + k} id={'s' + k} type="source" position={p} className="cv-port" isConnectable={false} />)}
      {SIDES.map(([k, p]) => <Handle key={'t' + k} id={'t' + k} type="target" position={p} className="cv-port" isConnectable={false} />)}
    </>
  );
}

/** Class list shared by every node body (dim / hot / entrance). */
function stateClass(d: ItemData) {
  return `${d.dim ? 'is-dim' : ''} ${d.hot ? 'is-hot' : ''} ${d.selected ? 'is-sel' : ''} ${d.enterFrom ? 'is-enter' : ''}`;
}
/** Entrance offset (new agents travel out of their creator). */
function enterStyle(d: ItemData, extra?: CSSProperties): CSSProperties | undefined {
  const e = d.enterFrom ? { '--cv-dx': `${d.enterFrom.dx}px`, '--cv-dy': `${d.enterFrom.dy}px` } : undefined;
  return e || extra ? ({ ...e, ...extra } as CSSProperties) : undefined;
}
/** Maps a status to the instrument LED state name. */
function ledOf(s: Status): string {
  return s === 'failed' ? 'alert' : s === 'halted' ? 'halted' : s === 'running' ? 'running' : s === 'warn' ? 'warn' : s === 'ok' ? 'ok' : 'idle';
}
/** Instrument LED dot (status kept for screen readers). */
function Led({ status, label }: { status: Status; label?: string }) {
  useT();
  const text = label ?? enumLabel('status', status);
  return <span className="sl-led cv-led" data-state={ledOf(status)} role="img" aria-label={text} title={text} />;
}
/** Status of a free-form resource status string. */
function resStatus(s: string | null | undefined): Status | null {
  const st = (s ?? '').toUpperCase();
  return !st ? null : /FAIL|ERROR|OFFLINE|DOWN/.test(st) ? 'failed' : /BUSY|RUNNING|ACTIVE/.test(st) ? 'running' : /PENDING|WARN/.test(st) ? 'warn' : /OK|READY|ONLINE/.test(st) ? 'ok' : 'idle';
}

/** Annotation label outside the node with a hairline leader (Metrics layer). */
function Callout({ lines, side = 'below' }: { lines?: string[]; side?: 'below' | 'left' | 'above' }) {
  if (!lines?.length) return null;
  return (
    <span className={`cv-callout cv-callout--${side}`} aria-label={lines.join(', ')}>
      {lines.map((l) => <span key={l} className="cv-callout__l">{l}</span>)}
    </span>
  );
}

/** Trigger badge: scheduled clock, event bolt, batch stack (on-demand shows nothing). */
function TriggerBadge({ t }: { t: Trigger }) {
  const tr = useT();
  if (t === 'ON_DEMAND') return null;
  const path: Record<Exclude<Trigger, 'ON_DEMAND'>, ReactNode> = {
    SCHEDULED: <><circle cx="8" cy="8" r="5.5" /><path d="M8 5v3.2l2 1.3" /></>,
    EVENT: <path d="M9 2.5 4.5 9H8l-1 4.5L11.5 7H8z" />,
    BATCH: <><rect x="3" y="3" width="8" height="6" rx="1" /><path d="M5 11h8V5" /></>,
  };
  const label = enumLabel('trigger', t);
  return (
    <span className="cv-trig" title={tr('canvas.node.triggerTitle', { label })}>
      <svg width="12" height="12" viewBox="0 0 16 16" fill="none" stroke="currentColor" strokeWidth="1.4" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">{path[t as Exclude<Trigger, 'ON_DEMAND'>]}</svg>
      {label}
    </span>
  );
}

/** Master hub (double ring, council seats on the top edge) or sub-agent card (lab colour bar, trigger, tools). */
export const AgentNode = memo(function AgentNode({ data }: NodeProps<ItemNode>) {
  const t = useT();
  const it = data.item;
  if (it.kind !== 'agent') return null;
  const a = it.agent;
  const status: Status = data.halted ? 'halted' : a.status === 'FAILED' ? 'failed' : a.status === 'RUNNING' ? 'running' : 'idle';
  const statusText = enumLabel('status', data.halted ? 'halted' : a.lifecycle !== 'ACTIVE' ? a.lifecycle : a.status);
  const common = `cv-st-${status} ${a.lifecycle === 'RETIRED' ? 'is-retired' : ''} ${it.placeholder ? 'is-placeholder' : ''} ${stateClass(data)}`;
  if (a.kind === 'MASTER') {
    return (
      <div className={`cv-agent cv-master ${common}`} style={enterStyle(data)} data-demo-id={`canvas-agent-${a.id}`} data-agent-id={a.id}>
        <Ports />
        {it.council && (
          <span className="cv-council" aria-label={t('canvas.node.council')}>
            {it.council.map((s) => <span key={s.name} className={`cv-seat cv-seat--${(s.vote ?? 'none').toLowerCase()}`} title={`${enumLabel('seat', s.name, s.name)}${s.vote ? ': ' + enumLabel('vote', s.vote) : ''}`}>{enumLabel('seat', s.name, s.name).slice(0, 1)}</span>)}
          </span>
        )}
        <span className="cv-master__icon"><SvgIcon id={a.iconId ?? 'agent'} size={34} title={a.role} /></span>
        <span className="cv-master__body">
          <span className="cv-master__kick"><span>{t('canvas.node.master')}</span><Led status={status} label={statusText} /><span className="cv-master__st">{statusText}</span></span>
          <span className="cv-master__role">{a.role}</span>
          <span className="cv-master__goal" title={it.goal ?? undefined}>{it.goal ? <><b>{t('canvas.node.goal')}</b> {it.goal}</> : t('canvas.node.noGoal')}</span>
          <span className="cv-master__meta"><span>{t('canvas.node.gen')} <b>{a.generation ?? '—'}</b></span><span>{t('canvas.node.score')} <b>{a.score != null ? a.score.toFixed(2) : '—'}</b></span><span>{t('canvas.node.councilN', { n: 5 })}</span></span>
        </span>
        <Callout lines={data.metrics} side="left" />
      </div>
    );
  }
  const cat = it.cat ? `var(--cat-${it.cat})` : 'var(--kind-agent)';
  return (
    <div className={`cv-agent cv-sub ${common}`} style={enterStyle(data, { '--cv-cat': cat } as CSSProperties)} data-demo-id={`canvas-agent-${a.id}`} data-agent-id={a.id}>
      <Ports />
      <span className="cv-sub__head">
        <span className="cv-sub__icon"><SvgIcon id={a.iconId ?? 'agent'} size={18} title={a.role} /></span>
        <span className="cv-sub__role">{a.role}</span>
        <Led status={status} label={statusText} />
      </span>
      <span className="cv-sub__meta">
        <span className="cv-sub__st">{statusText}</span>
        <span>G<b>{a.generation ?? 0}</b></span>
        <span>{a.score != null ? a.score.toFixed(2) : '—'}</span>
        <TriggerBadge t={it.trigger} />
      </span>
      {it.tools.length > 0 && (
        <span className="cv-sub__tools">{it.tools.slice(0, 2).map((tool) => <span key={tool} className="cv-chip" title={t('canvas.node.toolTitle', { name: tool })}>{tool}</span>)}{it.tools.length > 2 && <span className="cv-chip">+{it.tools.length - 2}</span>}</span>
      )}
      <Callout lines={data.metrics} />
    </div>
  );
});

/** Lab / team / unit region: soft lab-colour wash, header with name, manager and member count; click header to collapse. */
export const GroupNode = memo(function GroupNode({ data }: NodeProps<ItemNode>) {
  const t = useT();
  const it = data.item;
  if (it.kind !== 'group') return null;
  const kind = it.groupKind === 'LAB' ? 'lab' : it.groupKind === 'TEAM' ? 'team' : it.groupKind === 'UNIT' ? 'unit' : 'role';
  const gid = it.id.replace(/^g:/, '');
  return (
    <div className={`cv-group cv-group--${kind} ${it.collapsed ? 'is-collapsed' : ''} ${stateClass({ ...data, enterFrom: undefined })}`}
      style={{ '--cv-cat': `var(--cat-${it.cat})`, '--cv-cat-soft': `var(--cat-${it.cat}-soft)` } as CSSProperties} data-demo-id={`canvas-group-${gid}`}>
      <Ports />
      <button type="button" className="cv-group__head nodrag" aria-expanded={!it.collapsed} data-demo-id={`canvas-group-toggle-${gid}`}
        title={t(it.collapsed ? 'canvas.node.expandLab' : 'canvas.node.collapseLab')} onClick={() => data.onToggle?.(it.id)}>
        <span className="cv-group__sw" aria-hidden="true" />
        <span className="cv-group__titles">
          <span className="cv-group__name">{it.name}</span>
          <span className="cv-group__sub">{enumLabel('group', kind)}{it.manager ? ` · ${t('canvas.node.managedBy', { name: it.manager })}` : ''} · {t(it.members === 1 ? 'canvas.node.agents.one' : 'canvas.node.agents.other', { n: it.members })}</span>
        </span>
        {it.shared.length > 0 && !it.collapsed && <span className="cv-group__shared">{it.shared.map((tool) => <span key={tool} className="cv-chip">{tool}</span>)}</span>}
        <svg className="cv-group__chev" width="14" height="14" viewBox="0 0 16 16" fill="none" stroke="currentColor" strokeWidth="1.5" aria-hidden="true"><path d={it.collapsed ? 'M6 4l4 4-4 4' : 'M4 6l4 4 4-4'} /></svg>
      </button>
      <Callout lines={data.metrics} side="above" />
    </div>
  );
});

/** Cylinder outline for databases / memory stores (drawn behind the content). */
function Cylinder() {
  return (
    <svg className="cv-shape" viewBox="0 0 176 112" preserveAspectRatio="none" aria-hidden="true">
      <path className="cv-shape__body" d="M1 14 C1 4 175 4 175 14 V98 C175 108 1 108 1 98 Z" />
      <path className="cv-shape__rim" d="M1 14 C1 24 175 24 175 14" />
      <path className="cv-shape__rim cv-shape__rim--faint" d="M1 40 C1 50 175 50 175 40" />
    </svg>
  );
}
/** Stacked sheets for workspaces (drawn behind the content). */
function Stack() {
  return (
    <svg className="cv-shape" viewBox="0 0 176 96" preserveAspectRatio="none" aria-hidden="true">
      <rect className="cv-shape__body cv-shape__back" x="9" y="1" width="166" height="84" rx="4" />
      <rect className="cv-shape__body cv-shape__back" x="5" y="5" width="166" height="84" rx="4" />
      <rect className="cv-shape__body" x="1" y="10" width="166" height="85" rx="4" />
    </svg>
  );
}

const RES_GLYPH: Record<string, string> = { tool: 'settings', device: 'devices', software: 'canvas', memory: 'knowledge', workspace: 'workspace', external: 'link' };

/** Resource node; shape by class: instrument tile, store cylinder, workspace stack, tool pill, endpoint hexagon. */
export const ResourceNode = memo(function ResourceNode({ data }: NodeProps<ItemNode>) {
  const t = useT();
  const it = data.item;
  if (it.kind !== 'resource') return null;
  const r = it.res;
  const st = resStatus(r.status);
  const base = `cv-res cv-res--${it.cls} ${st ? 'cv-rs-' + st : ''} ${stateClass(data)}`;
  const demo = `canvas-res-${r.id}`;
  const icon = r.iconId ?? RES_GLYPH[it.cls];
  if (it.cls === 'device' || it.cls === 'software') {
    return (
      <div className={base} data-demo-id={demo} title={r.description ?? undefined}>
        <Ports />
        <span className="cv-dev__kick"><span>{t(it.cls === 'device' ? 'canvas.node.instrument' : 'canvas.node.software')}</span>{st && <Led status={st} label={r.status ?? undefined} />}<span className="cv-dev__st">{r.status ? enumLabel('status', r.status) : ''}</span></span>
        <span className="cv-dev__art"><SvgIcon id={icon} size={72} title={r.name} /></span>
        <span className="cv-dev__name">{r.name}</span>
        <span className="cv-dev__drv">{r.description ?? r.deviceKind ?? ''}</span>
        {data.meter != null && <span className="cv-meter" title={t('canvas.node.utilisation', { pct: Math.round(data.meter * 100) })}><i style={{ width: `${Math.round(data.meter * 100)}%` }} /></span>}
        <Callout lines={data.metrics} />
      </div>
    );
  }
  if (it.cls === 'memory' || it.cls === 'workspace') {
    return (
      <div className={base} data-demo-id={demo} title={r.description ?? undefined}>
        <Ports />
        {it.cls === 'memory' ? <Cylinder /> : <Stack />}
        <span className="cv-store__body">
          <span className="cv-store__kick">{it.cls === 'memory' ? t('canvas.node.memoryStore') : t('canvas.node.workspace', { scope: enumLabel('scope', r.scope ?? 'shared') })}</span>
          <span className="cv-store__name"><SvgIcon id={icon} size={14} />{r.name}</span>
          {data.meter != null && <span className="cv-meter" title={t('canvas.node.capacity', { pct: Math.round(data.meter * 100) })}><i style={{ width: `${Math.max(4, Math.round(data.meter * 100))}%` }} /></span>}
        </span>
        <Callout lines={data.metrics} />
      </div>
    );
  }
  if (it.cls === 'tool') {
    return (
      <div className={base} data-demo-id={demo} title={r.description ?? r.name}>
        <Ports />
        <SvgIcon id={icon} size={14} />
        <span className="cv-tool__name">{r.name}</span>
        <Callout lines={data.metrics} />
      </div>
    );
  }
  return (
    <div className={base} data-demo-id={demo} title={r.description ?? undefined}>
      <Ports />
      <span className="cv-hex"><svg viewBox="0 0 40 44" aria-hidden="true"><path d="M20 1.5 38 11.5v21L20 42.5 2 32.5v-21z" /></svg><SvgIcon id={icon} size={16} /></span>
      <span className="cv-ext__body"><span className="cv-ext__kick">{t('canvas.node.externalAi')}</span><span className="cv-ext__name">{r.name}</span>{r.description && <span className="cv-ext__sub">{r.description}</span>}</span>
      <Callout lines={data.metrics} />
    </div>
  );
});

/** Researcher chip: round initials avatar, name and role. */
export const PersonNode = memo(function PersonNode({ data }: NodeProps<ItemNode>) {
  const it = data.item;
  if (it.kind !== 'person') return null;
  const p = it.person;
  const initials = p.displayName.replace(/^Dr\.\s*/, '').replace(/\(.*?\)/g, '').split(/\s+/).filter(Boolean).map((w) => w[0]).join('').slice(0, 2).toUpperCase();
  return (
    <div className={`cv-person ${stateClass(data)}`} data-demo-id={`canvas-person-${p.id}`} title={p.description ?? undefined}>
      <Ports />
      <span className="cv-person__av">{initials}</span>
      <span className="cv-person__txt"><span className="cv-person__name">{p.displayName}</span>{p.role && <span className="cv-person__role">{p.role}</span>}</span>
    </div>
  );
});

/** Cluster machine tile: server rack glyph, hostname and capacity line. */
export const MachineNode = memo(function MachineNode({ data }: NodeProps<ItemNode>) {
  const t = useT();
  const it = data.item;
  if (it.kind !== 'machine') return null;
  const m = it.machine;
  const c = m.capabilities;
  const spec = [c.cpu ? `${c.cpu} cpu` : '', c.ramGb ? `${c.ramGb} GB` : '', c.gpus?.length ? `${c.gpus.length} gpu` : ''].filter(Boolean).join(' · ');
  return (
    <div className={`cv-machine ${stateClass(data)}`} data-demo-id={`canvas-machine-${m.id}`} title={`${enumLabel('machine', m.kind)}${c.os ? ' · ' + c.os : ''}`}>
      <Ports />
      <svg className="cv-machine__glyph" width="26" height="30" viewBox="0 0 26 30" fill="none" aria-hidden="true">
        <rect x="1" y="1" width="24" height="8" rx="1.5" /><rect x="1" y="11" width="24" height="8" rx="1.5" /><rect x="1" y="21" width="24" height="8" rx="1.5" />
        <circle cx="5" cy="5" r="1" /><circle cx="5" cy="15" r="1" /><circle cx="5" cy="25" r="1" />
      </svg>
      <span className="cv-machine__body"><span className="cv-machine__host">{m.hostname}</span><span className="cv-machine__spec">{enumLabel('machine', m.kind)}{m.local ? ` · ${t('canvas.node.local')}` : ''}{spec ? ' · ' + spec : ''}</span></span>
      <Led status={m.status === 'ONLINE' ? 'ok' : 'failed'} label={enumLabel('status', m.status)} />
    </div>
  );
});

/** Node types keyed by React Flow type ('region' avoids React Flow's built-in 'group' styling). */
export const NODE_TYPES = { agent: AgentNode, region: GroupNode, resource: ResourceNode, person: PersonNode, machine: MachineNode };
