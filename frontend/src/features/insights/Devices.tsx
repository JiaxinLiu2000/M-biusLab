// Devices route: device grid with read-outs and recent commands, access requests, register form, cluster nodes, clients.
import { useMemo, useState } from 'react';
import { useMobius } from '../../core/data/store';
import { api } from '../../core/data/http';
import type { ClusterNode, ConnectedClient, DeviceCommand, DeviceGrant, DeviceInfo } from '../../core/data/types';
import { Badge, Button, EmptyState, SvgIcon, StatusDot, Table } from '../../core/ui';
import { Card, Page, enumLabel, fmtAge, isDemo, useApi, useNow } from './shared';
import { useT } from '../../core/i18n';
import { demoClients, demoCommands, rand } from './mock';
import { gazeTrace } from '../../demo/fixtures/vision';

/** Eye-tracker read-out: horizontal gaze position (deg) over 2 s of reading, lab-grade vs headset sampling; blinks leave gaps. */
function GazeTraces({ seed }: { seed: number }) {
  const t = useT();
  const X0 = 18, Y1 = 50;
  const lines = [[1000, 0.01], [90, 0.35]].map(([hz, noise], k) =>
    gazeTrace(2, hz, noise, seed).filter((_, i) => hz < 200 || i % 10 === 0).map((g) => ({ x: X0 + (g.t / 2) * (140 - X0), y: Number.isNaN(g.x) ? null : 14 + k * 14 + 12 - ((g.x + 10) / 20) * 22 })));
  return (
    <svg viewBox="0 0 144 62" preserveAspectRatio="xMidYMid meet" className="ins-readout" role="img" aria-label={t('insights.devices.gaze.aria')}>
      <line x1={X0} y1={4} x2={X0} y2={Y1} className="ins-axis-line" /><line x1={X0} y1={Y1} x2={140} y2={Y1} className="ins-axis-line" />
      {[0, 0.5, 1, 1.5, 2].map((s, i) => { const x = X0 + (i / 4) * (140 - X0); return <g key={s}><line x1={x} x2={x} y1={Y1} y2={Y1 + 2} className="ins-axis-line" /><text x={x} y={Y1 + 8} textAnchor="middle" className="ins-axis">{s}</text></g>; })}
      <text x={2} y={8} className="ins-axis">x°</text><text x={140} y={Y1 - 3} textAnchor="end" className="ins-axis">{t('insights.devices.axis.time')}</text>
      {lines.map((l, k) => <polyline key={k} points={l.filter((p) => p.y !== null).map((p) => `${p.x},${p.y}`).join(' ')} fill="none" stroke="currentColor" strokeWidth={0.8} strokeLinejoin="round" opacity={1 - k * 0.35} className="ins-trace" style={{ animationDelay: k * 0.2 + 's' }} />)}
    </svg>
  );
}

/** 8×12 plate map with row (A–H) and column (1–12) labels; filled wells dispensed, outlined pending. */
function PlateMap({ seed }: { seed: number }) {
  const t = useT();
  const done = Math.floor(rand(seed) * 60) + 24;
  return (
    <svg viewBox="0 0 132 92" className="ins-readout" role="img" aria-label={t('insights.devices.plate.aria', { done })}>
      {Array.from({ length: 12 }, (_, c) => <text key={'c' + c} x={16 + c * 10} y={6} textAnchor="middle" className="ins-axis">{c + 1}</text>)}
      {'ABCDEFGH'.split('').map((r, i) => <text key={r} x={5} y={16 + i * 10} textAnchor="middle" className="ins-axis">{r}</text>)}
      <rect x={9.5} y={8.5} width={121} height={81} rx={3} fill="none" className="ins-axis-line" />
      {Array.from({ length: 96 }, (_, i) => {
        const r = Math.floor(i / 12), c = i % 12;
        return <circle key={i} cx={16 + c * 10} cy={14 + r * 10} r={3.6} className={i < done ? 'ins-well is-done' : 'ins-well'} />;
      })}
    </svg>
  );
}

/** Generic read-out: a numeric gauge from a seeded value. */
function Gauge({ seed, label }: { seed: number; label: string }) {
  const v = rand(seed);
  return (
    <div className="ins-gauge"><span className="mono">{(v * 100).toFixed(1)}</span><span className="muted">{label}</span>
      <span className="ins-meter"><span className="ins-meter__bar" style={{ transform: `scaleX(${v})` }} /></span></div>
  );
}

/** Read-out picked from device name/driver, with a serif figure caption. */
function Readout({ d, seed }: { d: DeviceInfo; seed: number }) {
  const t = useT();
  const s = (d.name + ' ' + d.driver).toLowerCase();
  const [fig, cap] = /eye|gaze|headset|tracker/.test(s) ? [<GazeTraces seed={seed} />, t('insights.devices.gaze.caption')]
    : /robot|opentrons|pipett|liquid|plate/.test(s) ? [<PlateMap seed={seed} />, t('insights.devices.plate.caption')]
    : d.kind === 'DATABASE' ? [<Gauge seed={seed} label={t('insights.devices.gauge.queries')} />, t('insights.devices.gauge.queriesCaption')]
    : [<Gauge seed={seed} label={t('insights.devices.gauge.util')} />, t('insights.devices.gauge.utilCaption')];
  return <figure className="ins-figure">{fig}<figcaption>{cap}</figcaption></figure>;
}

/** One device tile: icon, status, driver, granted agents, read-out and recent commands. */
function DeviceTile({ d, i }: { d: DeviceInfo; i: number }) {
  const t = useT();
  const agents = useMobius((s) => s.agents);
  const [cmds] = useApi<DeviceCommand[]>(`/devices/${encodeURIComponent(d.id)}/commands?limit=5`, [], () => demoCommands(d.id), [d.id]);
  const online = /online|ready|idle|ok|running/i.test(d.status);
  const busy = /running|busy|acquir/i.test(d.status);
  return (
    <article className="ins-device" data-demo-id={'device-' + d.id} style={{ animationDelay: i * 50 + 'ms' }}>
      <header>
        <span className={'ins-device__icon' + (busy ? ' is-busy' : '')}><SvgIcon id={d.iconId ? d.iconId : 'devices'} size={56} title={enumLabel(d.kind)} /></span>
        <div className="ins-device__title"><strong title={d.name}>{d.name}</strong><span className="mono muted">{enumLabel(d.kind)} · {d.driver}</span></div>
        <StatusDot status={busy ? 'running' : online ? 'ok' : /error|fail/i.test(d.status) ? 'failed' : 'idle'} label={enumLabel(d.status)} />
      </header>
      <span className="sl-plate">{t('insights.devices.spec')} {String(i + 1).padStart(2, '0')} · {d.id}</span>
      <Readout d={d} seed={i + d.id.length} />
      <p className="ins-device__grants"><span className="sl-kicker">{t('insights.devices.access')}{' '}</span>{d.grantedAgentIds.length ? d.grantedAgentIds.map((id) => agents.find((a) => a.id === id)?.role ?? id).join(', ') : t('insights.devices.noAccess')}</p>
      <span className="sl-kicker">{t('insights.devices.labLog')}</span>
      <ul className="ins-cmds">
        {(Array.isArray(cmds) ? cmds : []).slice(0, 3).map((c) => (
          <li key={c.commandId}><span>{c.command}</span><span className={c.status === 'FAILED' ? 'ins-tone-alert' : 'muted'}>{c.status === 'FAILED' ? c.error ?? t('insights.devices.cmd.failed') : enumLabel(c.status)}</span><span className="muted">{c.durationMs} ms</span></li>
        ))}
        {!cmds.length && <li className="muted">{t('insights.devices.noEntries')}</li>}
      </ul>
    </article>
  );
}

interface AccessRow { id: string; deviceId: string; agentId: string; scope: string; reason: string; status: string; standing?: boolean }

/** Access requests: DEVICE_GRANT decisions (consent) plus standing grants on each device. */
function AccessCard() {
  const t = useT();
  const devices = useMobius((s) => s.devices);
  const agents = useMobius((s) => s.agents);
  const decisions = useMobius((s) => s.decisions);
  const grants = useMemo<AccessRow[]>(() => {
    const asks = decisions.filter((d) => d.context.kind === 'DEVICE_GRANT').map((d) => ({
      id: d.id, deviceId: String(d.context.deviceId ?? ''), agentId: d.requestedBy, scope: String(d.context.scope ?? 'READ'), reason: d.question,
      status: d.status === 'OPEN' ? 'PENDING' : /deny/i.test(d.answer ?? '') ? 'DENIED' : d.status === 'EXPIRED' ? 'EXPIRED' : 'GRANTED',
    }));
    const standing = devices.flatMap((d) => d.grantedAgentIds.filter((a) => !asks.some((x) => x.deviceId === d.id && x.agentId === a))
      .map((a) => ({ id: d.id + a, deviceId: d.id, agentId: a, scope: 'USE', reason: '', status: 'GRANTED', standing: true })));
    return [...asks, ...standing];
  }, [decisions, devices]);
  const name = (id: string) => agents.find((a) => a.id === id)?.role ?? id;
  return (
    <Card title="insights.devices.access.title" demoId="devices-requests">
      <Table<AccessRow> rows={grants} rowKey={(g) => g.id} empty={t('insights.devices.access.empty')} columns={[
        { key: 'a', label: t('insights.col.agent'), render: (g) => name(g.agentId) },
        { key: 'd', label: t('insights.devices.access.device'), render: (g) => devices.find((d) => d.id === g.deviceId)?.name ?? g.deviceId },
        { key: 's', label: t('insights.devices.access.scope'), mono: true, render: (g) => g.scope },
        { key: 'r', label: t('insights.col.reason'), render: (g) => (g.standing ? t('insights.devices.access.standing') : g.reason ?? '') },
        { key: 'st', label: t('insights.devices.access.consent'), render: (g) => <Badge tone={g.status === 'PENDING' ? 'warn' : g.status === 'DENIED' ? 'alert' : 'default'}>{enumLabel(g.status)}</Badge> },
      ]} />
    </Card>
  );
}

const SPEC_EXAMPLE = JSON.stringify({ id: 'plate-reader-1', kind: 'HARDWARE', name: 'Plate reader', driver: 'http', type: 'plate-reader',
  connection: { baseUrl: 'http://10.0.0.21:8000' }, commands: [{ name: 'read', description: 'Read absorbance', args: [], mutating: false, method: 'POST', path: '/read' }] }, null, 2);

/** Register device form with a JSON spec. */
function RegisterCard() {
  const t = useT();
  const [text, setText] = useState(SPEC_EXAMPLE);
  const [msg, setMsg] = useState<{ tone: 'ok' | 'alert'; text: string } | null>(null);
  const submit = async () => {
    let spec: unknown;
    try { spec = JSON.parse(text); } catch { setMsg({ tone: 'alert', text: t('insights.devices.register.invalid') }); return; }
    if (isDemo()) { setMsg({ tone: 'ok', text: t('insights.devices.register.demo') }); return; }
    try { await api('/devices', { body: spec }); setMsg({ tone: 'ok', text: t('insights.devices.register.done') }); }
    catch (e) { setMsg({ tone: 'alert', text: (e as Error).message }); }
  };
  return (
    <Card title="insights.devices.register.title" demoId="devices-register">
      <textarea className="ins-code" value={text} onChange={(e) => setText(e.target.value)} rows={10} spellCheck={false} aria-label={t('insights.devices.register.aria')} />
      <div className="ins-row"><Button variant="primary" onClick={submit}>{t('insights.devices.register.button')}</Button>{msg && <span className={'ins-tone-' + msg.tone}>{msg.text}</span>}</div>
    </Card>
  );
}

/** Cluster machines and connected researchers. */
function ClusterCard() {
  const t = useT();
  const nodes = useMobius((s) => s.clusterNodes);
  const researchers = useMobius((s) => s.researchers);
  const [clients] = useApi<ConnectedClient[]>('/cluster/clients', [], demoClients, [researchers.length]);
  const wall = useNow(5000);
  // Demo fixtures live on their own clock: measure heartbeats against the newest one.
  const now = isDemo() ? Math.max(0, ...nodes.map((n) => Date.parse(n.lastHeartbeatAt ?? '') || 0)) + 4000 : wall;
  return (
    <Card title="insights.devices.cluster.title" span={2} demoId="devices-cluster" note={nodes.length ? t('insights.devices.cluster.note', { online: nodes.filter((n) => n.status === 'ONLINE').length, total: nodes.length }) : undefined}>
      <Table<ClusterNode> rows={nodes} rowKey={(n) => n.id} empty={t('insights.devices.cluster.empty')} columns={[
        { key: 's', label: '', render: (n) => <StatusDot status={n.status === 'ONLINE' ? 'ok' : 'failed'} label={enumLabel(n.status)} /> },
        { key: 'h', label: t('insights.devices.cluster.machine'), render: (n) => <span><span className="mono">{n.hostname}</span>{n.local && <Badge>{t('insights.devices.cluster.this')}</Badge>}</span> },
        { key: 'k', label: t('insights.col.kind'), mono: true, render: (n) => enumLabel(n.kind) },
        { key: 'c', label: t('insights.devices.cluster.capabilities'), render: (n) => [n.capabilities.cpu && n.capabilities.cpu + ' cpu', n.capabilities.ramGb && n.capabilities.ramGb + ' GB', n.capabilities.gpus?.length && n.capabilities.gpus.length + ' gpu', n.capabilities.os].filter(Boolean).join(' · ') },
        { key: 'd', label: t('insights.devices.cluster.devices'), align: 'right', mono: true, render: (n) => n.hostedDevices.length },
        { key: 'hb', label: t('insights.devices.cluster.heartbeat'), align: 'right', render: (n) => <span className={n.status === 'OFFLINE' ? 'ins-tone-alert' : ''}>{fmtAge(n.lastHeartbeatAt, now)}</span> },
      ]} />
      <h3 className="ins-sub">{t('insights.devices.cluster.researchers')}</h3>
      {clients.length ? <ul className="ins-chips">{clients.map((c) => <li key={c.id}><strong>{researchers.find((r) => r.id === c.researcherId)?.displayName ?? c.researcherId}</strong> <span className="mono muted">{c.remoteAddress ?? ''}</span></li>)}</ul>
        : <EmptyState text={t('insights.devices.cluster.noResearchers')} />}
    </Card>
  );
}

/** The /devices page. */
export function DevicesPage() {
  const t = useT();
  const devices = useMobius((s) => s.devices);
  const sorted = useMemo(() => [...devices].sort((a, b) => a.kind.localeCompare(b.kind)), [devices]);
  return (
    <Page title="insights.devices.title" demoId="devices-page" summary={devices.length ? t('insights.devices.summary', { n: devices.length, used: devices.filter((d) => d.grantedAgentIds.length).length }) : t('insights.devices.summaryEmpty')}>
      <Card title="insights.devices.rack.title" span={3} demoId="devices-grid" note={t('insights.devices.rack.note')}>
        {sorted.length ? <div className="ins-devices">{sorted.map((d, i) => <DeviceTile key={d.id} d={d} i={i} />)}</div>
          : <EmptyState text={t('insights.devices.rack.empty')} />}
      </Card>
      <ClusterCard />
      <AccessCard />
      <RegisterCard />
    </Page>
  );
}
