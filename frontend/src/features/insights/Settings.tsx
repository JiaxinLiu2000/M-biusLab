// Settings route: safety settings and policy editor, theme/layout history with rollback, UI extensions, researchers, API keys.
import { useEffect, useState } from 'react';
import { useMobius } from '../../core/data/store';
import { api } from '../../core/data/http';
import type { Health, PolicyDocument, Researcher, SafetySettings, UiProposal } from '../../core/data/types';
import { Badge, Button, DesignPicker, EmptyState, StatusDot, Table } from '../../core/ui';
import { Card, Page, enumLabel, fmtAge, isDemo, useApi } from './shared';
import { useT } from '../../core/i18n';
import { demoHealth, demoPolicy, demoProposals, demoSettings, demoThemeHistory } from './mock';

interface UiDocRow { id?: string; kind: string; version: number; status: string; content: unknown; createdBy?: string; reason?: string; createdAt?: string; screenshotPath?: string | null }

/** Runs a mutating call in live mode; in demo mode only reports success. */
async function mutate(path: string, body: unknown, method = 'POST'): Promise<string | null> {
  if (isDemo()) return null;
  try { await api(path, { method, body }); return null; } catch (e) { return (e as Error).message; }
}

/** Safety toggles and thresholds. */
function SafetySettingsCard() {
  const t = useT();
  const [s, , reload] = useApi<SafetySettings>('/safety/settings', {}, demoSettings);
  const [local, setLocal] = useState<SafetySettings>({});
  const [msg, setMsg] = useState('');
  useEffect(() => setLocal(s ?? {}), [s]);
  const save = async (patch: SafetySettings) => {
    setLocal((l) => ({ ...l, ...patch }));
    const err = await mutate('/safety/settings', patch, 'PUT');
    setMsg(err ?? t('insights.settings.saved'));
    if (!err) reload();
  };
  return (
    <Card title="insights.settings.safety.title" demoId="settings-safety" note={msg}>
      <div className="ins-form">
        <label className="ins-check"><input type="checkbox" checked={!!local.allowNetwork} onChange={(e) => save({ allowNetwork: e.target.checked })} /> {t('insights.settings.safety.network')}</label>
        <label className="ins-check"><input type="checkbox" checked={!!local.requireUserForAgentDelete} onChange={(e) => save({ requireUserForAgentDelete: e.target.checked })} /> {t('insights.settings.safety.delete')}</label>
        <label className="ins-num">{t('insights.settings.safety.llm')} <input type="number" min={0} max={1} step={0.05} value={local.llmReviewThreshold ?? 0} onChange={(e) => setLocal({ ...local, llmReviewThreshold: +e.target.value })} onBlur={() => save({ llmReviewThreshold: local.llmReviewThreshold })} className="mono" /></label>
        <label className="ins-num">{t('insights.settings.safety.escalate')} <input type="number" min={0} max={1} step={0.05} value={local.highRiskThreshold ?? 0} onChange={(e) => setLocal({ ...local, highRiskThreshold: +e.target.value })} onBlur={() => save({ highRiskThreshold: local.highRiskThreshold })} className="mono" /></label>
      </div>
    </Card>
  );
}

/** Policy document editor (markdown text). */
function PolicyCard() {
  const t = useT();
  const [doc, loading, reload] = useApi<PolicyDocument | null>('/safety/policy', null, demoPolicy);
  const [text, setText] = useState('');
  const [msg, setMsg] = useState('');
  useEffect(() => setText(doc?.content ?? ''), [doc]);
  const dirty = doc ? text !== doc.content : text.length > 0;
  const save = async () => {
    const err = await mutate('/safety/policy', { content: text, reason: 'edited in settings' }, 'PUT');
    setMsg(err ?? t('insights.settings.policy.saved'));
    if (!err) reload();
  };
  return (
    <Card title="insights.settings.policy.title" span={2} demoId="settings-policy" note={doc ? t('insights.settings.policy.note', { version: doc.version, by: doc.updatedBy, age: fmtAge(doc.updatedAt) }) : undefined}>
      {loading ? null : <>
        <textarea className="ins-code ins-code--tall" value={text} onChange={(e) => setText(e.target.value)} spellCheck={false} aria-label={t('insights.settings.policy.aria')} placeholder={t('insights.settings.policy.placeholder')} />
        <div className="ins-row"><Button variant="primary" disabled={!dirty} onClick={save}>{t('insights.settings.policy.save')}</Button><Button variant="ghost" disabled={!dirty} onClick={() => setText(doc?.content ?? '')}>{t('insights.settings.policy.discard')}</Button>{msg && <span className="muted">{msg}</span>}</div>
      </>}
    </Card>
  );
}

/** Screenshot thumbnail for a proposal (live only). */
function Shot({ src }: { src: string | null }) {
  const t = useT();
  const [ok, setOk] = useState(true);
  if (!src || !ok || isDemo()) return <span className="ins-shot ins-shot--none">{t('insights.settings.noShot')}</span>;
  return <img className="ins-shot" src={src} alt={t('insights.settings.shotAlt')} onError={() => setOk(false)} loading="lazy" />;
}

/** Theme and layout: current tokens, proposal history, rollback. */
function ThemeCard() {
  const t = useT();
  const theme = useMobius((s) => s.theme);
  const layout = useMobius((s) => s.layout);
  const [hist, , reload] = useApi<UiDocRow[]>('/ui/theme/history', [], demoThemeHistory);
  const [msg, setMsg] = useState('');
  const rollback = async (kind: 'theme' | 'layout') => {
    const err = await mutate(`/ui/${kind}/rollback`, { requestedBy: 'user', reason: 'rolled back in settings' });
    setMsg(err ?? t(kind === 'theme' ? 'insights.settings.theme.rolledTheme' : 'insights.settings.theme.rolledLayout'));
    if (!err) { reload(); void useMobius.getState().reload(); }
  };
  const tokens = Object.entries({ ...(theme?.content.paper ?? {}), ...(theme?.content.ink ?? {}) });
  return (
    <Card title="insights.settings.theme.title" span={2} demoId="settings-theme" note={msg} actions={<>
      <Button onClick={() => rollback('theme')} disabled={!theme?.version && !isDemo()}>{t('insights.settings.theme.rollbackTheme')}</Button>
      <Button onClick={() => rollback('layout')} disabled={!layout?.version && !isDemo()}>{t('insights.settings.theme.rollbackLayout')}</Button>
    </>}>
      <p className="ins-line">{t('insights.settings.theme.version', { v: theme?.version ?? 0, builtIn: theme?.version ? '' : t('insights.settings.theme.builtIn') })} · {t('insights.settings.layout.version', { v: layout?.version ?? 0, builtIn: layout?.version ? '' : t('insights.settings.theme.builtIn') })}</p>
      {tokens.length > 0 && <ul className="ins-chips">{tokens.map(([k, v]) => <li key={k} className="mono">{k}: {v}</li>)}</ul>}
      <Table<UiDocRow> rows={Array.isArray(hist) ? hist : []} rowKey={(r) => r.kind + r.version} empty={t('insights.settings.theme.empty')} columns={[
        { key: 'v', label: t('insights.settings.theme.colVersion'), mono: true, render: (r) => 'v' + r.version },
        { key: 's', label: t('insights.col.status'), render: (r) => <Badge tone={/DENIED|FAILED/.test(r.status) ? 'alert' : r.status === 'ACTIVE' || r.status === 'APPLIED' ? 'solid' : 'default'}>{enumLabel(r.status)}</Badge> },
        { key: 'b', label: t('insights.settings.by'), render: (r) => r.createdBy ?? '' },
        { key: 'r', label: t('insights.col.reason'), render: (r) => r.reason ?? '' },
        { key: 'i', label: t('insights.settings.theme.colShot'), render: (r) => <Shot src={r.id ? `/api/ui/proposals/${r.id}/screenshot` : null} /> },
        { key: 't', label: t('insights.settings.theme.colWhen'), align: 'right', render: (r) => fmtAge(r.createdAt) },
      ]} />
    </Card>
  );
}

/** Applied UI extensions and proposals with rollback. */
function ExtensionsCard() {
  const t = useT();
  const [rows, , reload] = useApi<UiProposal[]>('/ui-extensions/applied', [], demoProposals);
  const [msg, setMsg] = useState('');
  const rollback = async (p: UiProposal) => {
    const err = await mutate(`/ui-extensions/${encodeURIComponent(p.extensionId)}/rollback`, { requestedBy: 'user', reason: 'rolled back in settings' });
    setMsg(err ?? t('insights.settings.ext.rolled', { title: p.title }));
    if (!err) reload();
  };
  return (
    <Card title="insights.settings.ext.title" demoId="settings-extensions" note={msg}>
      {(Array.isArray(rows) ? rows : []).length ? <ul className="ins-ext">
        {rows.map((p) => (
          <li key={p.id}>
            <Shot src={p.screenshotPath ? `/api/ui-extensions/proposals/${p.id}/screenshot` : null} />
            <div><strong>{p.title}</strong> <span className="mono muted">{p.extensionId} v{p.version}</span>
              <p>{p.description}</p>
              {p.reasons.length > 0 && <p className="ins-tone-alert">{p.reasons.join(' ')}</p>}
              <span className="muted">{t('insights.settings.ext.requestedBy', { by: p.requestedBy })}</span></div>
            <div className="ins-ext__side">
              <Badge tone={p.status === 'DENIED' || p.status === 'SCREENSHOT_FAILED' ? 'alert' : p.status === 'NEEDS_USER' ? 'warn' : p.status === 'APPLIED' ? 'solid' : 'default'}>{enumLabel(p.status)}</Badge>
              {p.status === 'APPLIED' && <Button variant="ghost" onClick={() => rollback(p)}>{t('insights.settings.ext.rollback')}</Button>}
            </div>
          </li>
        ))}
      </ul> : <EmptyState text={t('insights.settings.ext.empty')} />}
    </Card>
  );
}

/** Researchers list and add form. */
function ResearchersCard() {
  const t = useT();
  const researchers = useMobius((s) => s.researchers);
  const meId = useMobius((s) => s.meId);
  const [name, setName] = useState('');
  const [role, setRole] = useState('');
  const [msg, setMsg] = useState('');
  const add = async () => {
    if (!name.trim()) return;
    const id = name.trim().toLowerCase().replace(/[^a-z0-9]+/g, '-');
    const err = await mutate('/researchers', { id, displayName: name.trim(), role: role.trim() || null, description: null, preferences: {} });
    setMsg(err ?? t('insights.settings.researchers.added', { name: name.trim() }));
    if (!err) { setName(''); setRole(''); void useMobius.getState().reload(); }
  };
  return (
    <Card title="insights.settings.researchers.title" demoId="settings-researchers" note={msg}>
      <Table<Researcher> rows={researchers} rowKey={(r) => r.id} empty={t('insights.settings.researchers.empty')} columns={[
        { key: 'n', label: t('insights.settings.researchers.name'), render: (r) => <span>{r.displayName}{r.id === meId && <Badge>{t('insights.settings.researchers.you')}</Badge>}</span> },
        { key: 'r', label: t('insights.agents.role'), render: (r) => r.role ?? '' },
        { key: 's', label: t('insights.settings.researchers.lastSeen'), align: 'right', render: (r) => fmtAge(r.lastSeenAt) },
      ]} />
      <form className="ins-row" onSubmit={(e) => { e.preventDefault(); void add(); }}>
        <input className="ins-input" placeholder={t('insights.settings.researchers.name')} value={name} onChange={(e) => setName(e.target.value)} aria-label={t('insights.settings.researchers.nameAria')} />
        <input className="ins-input" placeholder={t('insights.agents.role')} value={role} onChange={(e) => setRole(e.target.value)} aria-label={t('insights.settings.researchers.roleAria')} />
        <Button type="submit">{t('insights.settings.researchers.add')}</Button>
      </form>
    </Card>
  );
}

/** Backend health and the model providers it can reach (the local Claude CLI; there are no API keys). */
function HealthCard() {
  const t = useT();
  const [h] = useApi<Health | null>('/health', null, demoHealth);
  return (
    <Card title="insights.settings.keys.title" demoId="settings-keys">
      {!h ? <EmptyState text={t('insights.settings.keys.unreachable')} tone="alert" /> : <>
        <ul className="ins-keys">
          <li><StatusDot status={h.status === 'UP' ? 'ok' : 'warn'} /> {t('insights.settings.keys.backend', { status: enumLabel(h.status) })} <span className="mono muted">{h.version}</span></li>
          <li><StatusDot status={h.db ? 'ok' : 'failed'} /> {t('insights.settings.keys.db')}</li>
          <li><StatusDot status={h.qdrant ? 'ok' : 'failed'} /> {t('insights.settings.keys.vector')}</li>
          <li><StatusDot status={h.docker.available ? 'ok' : 'warn'} /> {t('insights.settings.keys.docker')}</li>
        </ul>
        <ul className="ins-keys">
          {Object.entries(h.providers ?? {}).map(([k, v]) => <li key={k}><StatusDot status={v ? 'ok' : 'failed'} /> <span className="mono">{k}</span> <span className="muted">{v ? t('insights.settings.keys.configured') : t('insights.settings.keys.missing')}</span></li>)}
        </ul>
      </>}
    </Card>
  );
}

/** Appearance: the shared design-preset picker; selection goes through the store's setDesign. */
function AppearanceCard() {
  const t = useT();
  return (
    <Card title="insights.settings.appearance.title" span={3} demoId="settings-appearance" note={t('insights.settings.appearance.note')}>
      <DesignPicker variant="full" />
    </Card>
  );
}

/** The /settings page. */
export function SettingsPage() {
  const t = useT();
  return (
    <Page title="insights.settings.title" demoId="settings-page" summary={t('insights.settings.summary')}>
      <AppearanceCard />
      <PolicyCard />
      <SafetySettingsCard />
      <ThemeCard />
      <HealthCard />
      <ExtensionsCard />
      <ResearchersCard />
    </Page>
  );
}
