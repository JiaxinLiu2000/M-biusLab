// Default registrations: rail routes and the five dock panel slots. Defaults are plain read-only views that feature
// modules replace by calling registerPanel/registerRoute with the same id/path.
import { getPanel, getRoute, registerPanel, registerRoute } from './registry';
import { Badge, EmptyState, StatusDot } from '../ui';
import { useMobius } from '../data';
import { translate, useT } from '../i18n';
import type { ReactNode } from 'react';

/** Minimal canvas placeholder: agents as outlined chips. */
function DefaultCanvas() {
  const agents = useMobius((s) => s.agents);
  const hi = useMobius((s) => s.ui.highlightedIds);
  const sel = useMobius((s) => s.ui.selectedAgentId);
  const t = useT();
  if (!agents.length) return <EmptyState text={t('shell.empty.agents')} />;
  return (
    <div className="dflt-canvas">
      {agents.map((a) => (
        <button key={a.id} type="button" data-agent-id={a.id} onClick={() => useMobius.getState().selectAgent(a.id)}
          className={`dflt-agent ${hi.includes(a.id) ? 'is-hi' : ''} ${sel === a.id ? 'is-sel' : ''}`}>
          <StatusDot status={a.status === 'RUNNING' ? 'running' : a.status === 'FAILED' ? 'failed' : 'idle'} />
          <span>{a.role}</span>
          <span className="muted mono">{a.kind.toLowerCase()}</span>
        </button>
      ))}
    </div>
  );
}

/** Default chat: thread of the current researcher plus the live draft. */
function DefaultChat() {
  const me = useMobius((s) => s.meId);
  const draft = useMobius((s) => s.ui.chatDraft);
  const rid = draft.researcherId ?? me;
  const msgs = useMobius((s) => s.chat[rid]) ?? [];
  const t = useT();
  return (
    <div className="dflt-list">
      {!msgs.length && !draft.text && <EmptyState text={t('shell.empty.messages')} />}
      {msgs.map((m) => <p key={m.id} className={`dflt-msg dflt-msg--${m.role.toLowerCase()}`}><span className="muted">{m.role === 'USER' ? rid : t(`shell.role.${m.role}`)}</span> {m.content}</p>)}
      {draft.text && <p className="dflt-msg dflt-msg--draft">{draft.text}<span className="dflt-caret" /></p>}
    </div>
  );
}

/** Default task list. */
function DefaultTasks() {
  const tasks = useMobius((s) => s.tasks);
  const t = useT();
  if (!tasks.length) return <EmptyState text={t('shell.empty.tasks')} />;
  return <ul className="dflt-list">{tasks.map((k) => <li key={k.id}><StatusDot status={k.status === 'RUNNING' ? 'running' : k.status === 'FAILED' ? 'failed' : k.status === 'DONE' ? 'ok' : 'idle'} /> {k.title}</li>)}</ul>;
}

/** Default open decisions. */
function DefaultDecisions() {
  const ds = useMobius((s) => s.decisions);
  const t = useT();
  if (!ds.length) return <EmptyState text={t('shell.empty.decisions')} />;
  return <ul className="dflt-list">{ds.map((d) => <li key={d.id}>{d.question} {d.options.map((o) => <Badge key={o}>{o}</Badge>)}</li>)}</ul>;
}

/** Default activity feed (last 30 monitor events). */
function DefaultActivity() {
  const evs = useMobius((s) => s.monitorEvents);
  const t = useT();
  if (!evs.length) return <EmptyState text={t('shell.empty.activity')} />;
  return <ul className="dflt-list">{evs.slice(-30).reverse().map((e) => <li key={e.eventId}><span className="mono muted">{e.type}</span> {e.summary}</li>)}</ul>;
}

/** Default inspector: selected agent id and role. */
function DefaultInspector() {
  const id = useMobius((s) => s.ui.selectedAgentId);
  const a = useMobius((s) => s.agents.find((x) => x.id === id));
  const t = useT();
  if (!a) return <EmptyState text={t('shell.empty.inspector')} />;
  return <p><strong>{a.role}</strong> <span className="mono muted">{a.id}</span></p>;
}

// Titles are i18n keys; Dock/Rail/Outlet resolve them with translate() when rendering, so they follow the language.
const ROUTES: Array<[string, string, string]> = [
  ['/canvas', 'shell.route.canvas', 'canvas'],
  ['/knowledge', 'shell.route.knowledge', 'knowledge'],
  ['/evolution', 'shell.route.evolution', 'evolution'],
  ['/insights', 'shell.route.insights', 'insights'],
  ['/devices', 'shell.route.devices', 'devices'],
  ['/workspace', 'shell.route.workspace', 'workspace'],
  ['/settings', 'shell.route.settings', 'settings'],
];
// Vite hoists the eager feature glob above this module, so defaults must not replace feature registrations.
ROUTES.forEach(([path, title, icon], i) => getRoute(path) ??
  registerRoute({ path, title, icon, order: i * 10, rail: true, render: path === '/canvas' ? () => <DefaultCanvas /> : () => <EmptyState text={translate('shell.route.unavailable', { title: translate(title) })} /> }),
);

const PANELS: Array<[string, string, string, boolean, () => ReactNode]> = [
  ['chat', 'shell.panel.chat', 'chat', true, () => <DefaultChat />],
  ['tasks', 'shell.panel.tasks', 'tasks', true, () => <DefaultTasks />],
  ['decisions', 'shell.panel.decisions', 'decisions', false, () => <DefaultDecisions />],
  ['activity', 'shell.panel.activity', 'activity', false, () => <DefaultActivity />],
  ['inspector', 'shell.panel.inspector', 'inspector', false, () => <DefaultInspector />],
];
PANELS.forEach(([id, title, icon, defaultOpen, render], i) => getPanel(id) ?? registerPanel({ id, title, icon, defaultOpen, order: i * 10, render }));
