// Safety officer: floating status button (bottom-right), WARN toasts, and a drawer with chat, incidents, policy and manual halt.
import { useEffect, useMemo, useRef, useState } from 'react';
import { api, apiOr, selectCurrentProject, source, useMobius } from '../../core/data';
import type { PolicyDocument, SafetyChatMessage, SafetyIncident, SafetySettings } from '../../core/data';
import { translate, useLang, useT } from '../../core/i18n';
import { Badge, Button, Drawer, EmptyState, Glyph, Tabs } from '../../core/ui';
import { Markdown } from './Markdown';
import { clock, enumLabel } from './shared';

/** Overall officer status shown on the button. */
type OfficerStatus = 'calm' | 'watching' | 'warning' | 'halted';

/** Translated display label of an officer status. */
const statusText = (s: OfficerStatus) => translate('conversation.safety.' + s);

/** Derives the officer status from halt state, open incidents and recent safety verdicts. */
function useOfficerStatus(): OfficerStatus {
  const halted = useMobius((s) => !!s.safety.halt?.halted);
  const warn = useMobius((s) => s.safety.incidents.some((i) => i.status === 'OPEN' && i.severity !== 'INFO'));
  const lastVerdict = useMobius((s) => [...s.monitorEvents].reverse().find((e) => e.type === 'SAFETY_VERDICT')?.ts);
  const running = useMobius((s) => s.agents.some((a) => a.status === 'RUNNING'));
  if (halted) return 'halted';
  if (warn) return 'warning';
  if (running || (lastVerdict && Date.now() - new Date(lastVerdict).getTime() < 60_000)) return 'watching';
  return 'calm';
}

/** Shows "Safety officer → master: ..." for each new WARN incident for 6 s. */
function WarnToasts() {
  const t = useT();
  const incidents = useMobius((s) => s.safety.incidents);
  const seen = useRef<Set<string> | null>(null);
  const [toasts, setToasts] = useState<SafetyIncident[]>([]);
  useEffect(() => {
    if (!seen.current) { seen.current = new Set(incidents.map((i) => i.id)); return; }
    const fresh = incidents.filter((i) => !seen.current!.has(i.id));
    fresh.forEach((i) => seen.current!.add(i.id));
    const warns = fresh.filter((i) => i.severity === 'WARN' && i.status === 'OPEN');
    if (warns.length) setToasts((t) => [...t, ...warns]);
    // Timers are not tied to effect cleanup: later incident updates must not cancel the dismissal.
    const ids = warns.map((w) => w.id);
    if (ids.length) window.setTimeout(() => setToasts((t) => t.filter((x) => !ids.includes(x.id))), 6000);
    // Drop toasts whose incident is no longer open (acknowledged/resolved) or gone (seek rebuild).
    setToasts((t) => t.filter((x) => incidents.some((i) => i.id === x.id && i.status === 'OPEN')));
  }, [incidents]);
  return (
    <div className="cv-toasts" aria-live="assertive">
      {toasts.map((toast) => (
        <div key={toast.id} className="cv-toast" role="alert" data-demo-id="safety-toast">
          <span className="cv-toast__from">{t('conversation.safety.toastFrom')}</span>
          <span>{toast.message}</span>
        </div>
      ))}
    </div>
  );
}

/** Safety chat thread (GET/POST /api/safety/chat); demo answers locally from the policy summary. */
function OfficerChat() {
  const t = useT();
  const [msgs, setMsgs] = useState<SafetyChatMessage[]>([]);
  const [text, setText] = useState('');
  const [busy, setBusy] = useState(false);
  const listRef = useRef<HTMLDivElement>(null);
  useEffect(() => { if (source.kind === 'live') void apiOr<SafetyChatMessage[]>('/safety/chat?limit=50', []).then(setMsgs); }, []);
  useEffect(() => { listRef.current?.scrollTo({ top: listRef.current.scrollHeight }); }, [msgs.length]);
  const mk = (role: string, content: string): SafetyChatMessage => ({ id: 'l' + Date.now() + role, role, content, proposalStatus: 'NONE', createdAt: new Date().toISOString() });
  const send = async () => {
    const q = text.trim();
    if (!q) return;
    setText('');
    setMsgs((m) => [...m, mk('user', q)]);
    setBusy(true);
    try {
      const reply = source.kind === 'live'
        ? await api<SafetyChatMessage>('/safety/chat', { body: { message: q } })
        : mk('officer', t('conversation.safety.demoReply'));
      setMsgs((m) => [...m, reply]);
    } catch (e) { setMsgs((m) => [...m, mk('system', t('conversation.safety.unavailable', { error: (e as Error).message }))]); }
    setBusy(false);
  };
  const apply = async (id: string) => {
    try { await api(`/safety/chat/${id}/apply-proposal`, { method: 'POST', body: {} }); setMsgs((m) => m.map((x) => (x.id === id ? { ...x, proposalStatus: 'APPLIED' } : x))); } catch { /* shown by status unchanged */ }
  };
  return (
    <div className="cv-ochat">
      <div className="cv-ochat__list" ref={listRef}>
        {!msgs.length && <EmptyState text={t('conversation.safety.chatEmpty')} />}
        {msgs.map((m) => (
          <div key={m.id} className={`cv-omsg cv-omsg--${m.role.toLowerCase()}`}>
            <span className="cv-msg__who">{m.role.toLowerCase() === 'user' ? t('conversation.safety.you') : m.role.toLowerCase() === 'system' ? t('conversation.safety.system') : t('conversation.safety.officer')}</span>
            <Markdown text={m.content} />
            {m.proposedPolicy && m.proposalStatus === 'PENDING' && <Button onClick={() => apply(m.id)}>{t('conversation.safety.applyPolicy')}</Button>}
            {m.proposalStatus === 'APPLIED' && <span className="muted cv-small">{t('conversation.safety.policyApplied')}</span>}
          </div>
        ))}
      </div>
      <form className="cv-ochat__form" onSubmit={(e) => { e.preventDefault(); void send(); }}>
        <input value={text} onChange={(e) => setText(e.target.value)} placeholder={t('conversation.safety.messageOfficer')} aria-label={t('conversation.safety.messageOfficer')} data-demo-id="safety-chat-input" />
        <Button variant="primary" type="submit" disabled={busy || !text.trim()}>{t('conversation.safety.send')}</Button>
      </form>
    </div>
  );
}

/** Incident list with severity and acknowledge. */
function Incidents() {
  const t = useT();
  const incidents = useMobius((s) => s.safety.incidents);
  if (!incidents.length) return <EmptyState text={t('conversation.safety.noIncidents')} />;
  const ack = async (i: SafetyIncident) => {
    try {
      const done = await source.ackIncident(i.id);
      if (done && source.kind === 'live') useMobius.getState().applyPatch({ safety: { ...useMobius.getState().safety, incidents: useMobius.getState().safety.incidents.map((x) => (x.id === i.id ? done : x)) } });
    } catch { /* stays open */ }
  };
  return (
    <ul className="cv-incidents">
      {incidents.map((i) => (
        <li key={i.id} className={`cv-inc cv-inc--${i.severity.toLowerCase()}`}>
          <div className="cv-inc__head">
            <span className="sl-kicker cv-kick">{t('conversation.halt.incident', { severity: enumLabel('conversation.sev', i.severity) })}</span>
            <span className="muted cv-small mono">{clock(i.createdAt)} · {enumLabel('conversation.incstatus', i.status)}</span>
          </div>
          <p className="cv-inc__msg">{i.message}</p>
          <table className="sl-table cv-jtable cv-inc__fields">
            <tbody>
              <tr><th scope="row">{t('conversation.halt.agent')}</th><td className="mono">{i.agentId ?? t('conversation.safety.system.agent')}</td></tr>
              {i.ruleIds.length > 0 && <tr><th scope="row">{t('conversation.halt.rule')}</th><td className="mono">{i.ruleIds.join(', ')}</td></tr>}
              {i.recommendedAction && <tr><th scope="row">{t('conversation.safety.action')}</th><td>{i.recommendedAction}</td></tr>}
            </tbody>
          </table>
          {i.status === 'OPEN' && <Button variant="ghost" onClick={() => ack(i)}>{t('conversation.safety.acknowledge')}</Button>}
        </li>
      ))}
    </ul>
  );
}

/** Policy summary: current document and thresholds. */
function Policy() {
  const t = useT();
  const [doc, setDoc] = useState<PolicyDocument | null>(null);
  const [settings, setSettings] = useState<SafetySettings | null>(null);
  useEffect(() => {
    if (source.kind !== 'live') return;
    void apiOr<PolicyDocument | null>('/safety/policy', null).then(setDoc);
    void apiOr<SafetySettings | null>('/safety/settings', null).then(setSettings);
  }, []);
  const text = doc?.content ?? (source.kind === 'demo' ? t('conversation.safety.demoPolicy') : '');
  return (
    <div className="cv-policy">
      {doc && <p className="muted cv-small">{t('conversation.safety.policyMeta', { version: doc.version, who: doc.updatedBy })} · <span className="mono">{doc.sha256.slice(0, 10)}</span></p>}
      {text ? <Markdown text={text.length > 2400 ? text.slice(0, 2400) + '…' : text} /> : <EmptyState text={t('conversation.safety.policyEmpty')} />}
      {settings && (
        <dl className="cv-kv">
          <div><dt>{t('conversation.safety.network')}</dt><dd className="mono">{settings.allowNetwork ? t('conversation.safety.allowed') : t('conversation.safety.blocked')}</dd></div>
          <div><dt>{t('conversation.safety.llmAbove')}</dt><dd className="mono">{settings.llmReviewThreshold ?? '–'}</dd></div>
          <div><dt>{t('conversation.safety.escAbove')}</dt><dd className="mono">{settings.highRiskThreshold ?? '–'}</dd></div>
        </dl>
      )}
    </div>
  );
}

/** Two-step manual halt of the current project. */
function HaltControl() {
  const t = useT();
  const project = useMobius(selectCurrentProject);
  const halted = useMobius((s) => !!s.safety.halt?.halted);
  const [armed, setArmed] = useState(false);
  if (!project) return <p className="muted cv-small">{t('conversation.safety.noProject')}</p>;
  if (halted) return <p className="cv-small">{t('conversation.safety.isHalted')}</p>;
  const halt = async () => {
    try {
      const h = await source.halt(project.id, t('conversation.safety.manualReason'));
      if (source.kind === 'live') useMobius.getState().applyPatch({ safety: { ...useMobius.getState().safety, halt: h } });
    } catch { /* backend reports via SSE */ }
    setArmed(false);
  };
  return (
    <div className="cv-haltctl">
      {armed
        ? <><Button variant="danger" onClick={halt} data-demo-id="safety-halt-confirm">{t('conversation.safety.stopNow')}</Button><Button variant="ghost" onClick={() => setArmed(false)}>{t('conversation.safety.cancel')}</Button></>
        : <Button variant="danger" onClick={() => setArmed(true)} data-demo-id="safety-halt-project">{t('conversation.safety.haltProject')}</Button>}
      <span className="muted cv-small">{t('conversation.safety.stopsRuns', { name: project.name })}</span>
    </div>
  );
}

/** Floating safety officer button plus its drawer and toasts (slot "safety"). */
export function SafetyOfficer() {
  const t = useT();
  const status = useOfficerStatus();
  const [open, setOpen] = useState(false);
  const [tab, setTab] = useState('chat');
  const openCount = useMobius((s) => s.safety.incidents.filter((i) => i.status === 'OPEN').length);
  const lang = useLang();
  // eslint-disable-next-line react-hooks/exhaustive-deps
  const tabs = useMemo(() => [{ id: 'chat', label: t('conversation.safety.tabChat') }, { id: 'incidents', label: t('conversation.safety.tabIncidents') + (openCount ? ' ' + openCount : '') }, { id: 'policy', label: t('conversation.safety.tabPolicy') }], [openCount, lang]);
  useEffect(() => {
    const w = window as unknown as { mobiusSafety?: { open: (t?: string) => void; close: () => void } };
    w.mobiusSafety = { open: (t) => { setTab(t ?? 'chat'); setOpen(true); }, close: () => setOpen(false) };
  }, []);
  return (
    <>
      <WarnToasts />
      <button type="button" className={`cv-officer cv-officer--${status}`} data-demo-id="safety-button" aria-label={t('conversation.safety.aria', { status: statusText(status) })}
        onClick={() => setOpen(true)} title={`${t('conversation.safety.title')} · ${statusText(status)}`}>
        <span className="cv-officer__ring" aria-hidden="true" />
        <Glyph name="safety" size={20} />
        {openCount > 0 && <span className="cv-officer__count mono">{openCount}</span>}
      </button>
      <Drawer open={open} title={t('conversation.safety.title')} onClose={() => setOpen(false)} width={440}>
        <div className="cv-officer__status"><span className={`cv-sdot cv-sdot--${status}`} />{statusText(status)}</div>
        <Tabs tabs={tabs} value={tab} onChange={setTab} label={t('conversation.safety.sections')} />
        <div className="cv-officer__body">
          {tab === 'chat' && <OfficerChat />}
          {tab === 'incidents' && <Incidents />}
          {tab === 'policy' && <Policy />}
        </div>
        <HaltControl />
      </Drawer>
    </>
  );
}
