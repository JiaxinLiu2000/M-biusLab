// Insights feature: registers /insights, /knowledge, /devices, /workspace, /settings and the canvas HUD.
import { registerRoute, registerSlot } from '../../core/shell/registry';
import { useMobius } from '../../core/data/store';
import { useT } from '../../core/i18n';
import { InsightsPage } from './Insights';
import { KnowledgePage } from './Knowledge';
import { DevicesPage } from './Devices';
import { WorkspacePage } from './Workspace';
import { SettingsPage } from './Settings';
import { fmtNum, fmtUsd } from './shared';
import './insights.css';

registerRoute({ path: '/knowledge', title: 'shell.route.knowledge', icon: 'knowledge', order: 10, rail: true, render: () => <KnowledgePage /> });
registerRoute({ path: '/insights', title: 'shell.route.insights', icon: 'insights', order: 30, rail: true, render: () => <InsightsPage /> });
registerRoute({ path: '/devices', title: 'shell.route.devices', icon: 'devices', order: 40, rail: true, render: () => <DevicesPage /> });
registerRoute({ path: '/workspace', title: 'shell.route.workspace', icon: 'workspace', order: 50, rail: true, render: () => <WorkspacePage /> });
registerRoute({ path: '/settings', title: 'shell.route.settings', icon: 'settings', order: 60, rail: true, render: () => <SettingsPage /> });

/** Compact canvas HUD: running agents, calls/min, cost vs budget, notes. Click opens Insights. */
function CanvasHud() {
  const t = useT();
  const agents = useMobius((s) => s.agents);
  const usage = useMobius((s) => s.usage);
  const notes = useMobius((s) => s.memoryGraph.nodes.length);
  const openRoute = useMobius((s) => s.openRoute);
  if (!agents.length && !usage) return null;
  const cpm = usage?.byModel.reduce((a, r) => a + r.callsLastMinute, 0) ?? 0;
  const budget = usage?.budgetUsd || 50;
  const warn = !!usage && (usage.budgetWarning || usage.costUsd / budget >= 0.8);
  return (
    <button className="ins-hud" data-demo-id="canvas-hud" onClick={() => openRoute('/insights')} aria-label={t('insights.hud.open')}>
      <span><b className="mono">{agents.filter((a) => a.status === 'RUNNING').length}/{agents.length}</b> {t('insights.hud.running')}</span>
      <span><b className="mono">{cpm}</b> {t('insights.hud.callsMin')}</span>
      <span className={warn ? 'ins-tone-warn' : ''}><b className="mono">{fmtUsd(usage?.costUsd ?? 0)}</b> {t('insights.hud.of')} {fmtUsd(budget)}</span>
      <span><b className="mono">{fmtNum(notes)}</b> {t('insights.hud.notes')}</span>
    </button>
  );
}
registerSlot('canvas-overlay', () => <CanvasHud />);
