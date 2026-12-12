// Activity panel: live monitor event feed with agent/type filters, compact rows grouped by trace.
import { useMemo, useState } from 'react';
import { useMobius } from '../../core/data';
import type { MonitorEvent } from '../../core/data';
import { useT } from '../../core/i18n';
import { EmptyState } from '../../core/ui';
import { eventLabel } from './shared';

const FAILING = /FAIL|DENIED|ERROR/i;

/** Activity panel body. */
export function ActivityPanel() {
  const t = useT();
  const events = useMobius((s) => s.monitorEvents);
  const [agent, setAgent] = useState('');
  const [type, setType] = useState('');
  const agents = useMemo(() => [...new Set(events.map((e) => e.agentId).filter(Boolean) as string[])].sort(), [events]);
  const types = useMemo(() => [...new Set(events.map((e) => e.type))].sort(), [events]);
  // Newest first; consecutive events of the same trace collapse into one group.
  const groups = useMemo(() => {
    const out: Array<{ trace: string | null; items: MonitorEvent[] }> = [];
    for (const e of events.slice(-200).reverse()) {
      if ((agent && e.agentId !== agent) || (type && e.type !== type)) continue;
      const last = out[out.length - 1];
      if (last && e.traceId && last.trace === e.traceId) last.items.push(e);
      else out.push({ trace: e.traceId ?? null, items: [e] });
    }
    return out;
  }, [events, agent, type]);
  return (
    <div className="cv-activity">
      <div className="cv-filters">
        <label><span className="muted">{t('conversation.activity.agent')}</span>
          <select value={agent} onChange={(e) => setAgent(e.target.value)} aria-label={t('conversation.activity.filterAgent')}>
            <option value="">{t('conversation.activity.all')}</option>{agents.map((a) => <option key={a}>{a}</option>)}
          </select>
        </label>
        <label><span className="muted">{t('conversation.activity.type')}</span>
          <select value={type} onChange={(e) => setType(e.target.value)} aria-label={t('conversation.activity.filterType')}>
            <option value="">{t('conversation.activity.all')}</option>{types.map((ty) => <option key={ty} value={ty}>{eventLabel(ty)}</option>)}
          </select>
        </label>
      </div>
      {!groups.length && <EmptyState text={events.length ? t('conversation.activity.emptyFiltered') : t('conversation.activity.empty')} />}
      <ol className="cv-feed">
        {groups.map((g) => (
          <li key={g.items[0].eventId} className={`cv-trace ${g.items.length > 1 ? 'is-group' : ''}`}>
            {g.items.length > 1 && <div className="cv-trace__id mono muted">{t('conversation.activity.trace', { id: g.trace?.slice(-8) ?? '', count: g.items.length })}</div>}
            {g.items.map((e) => (
              <div key={e.eventId} className={`cv-ev ${FAILING.test(e.status) || e.type === 'TASK_FAIL' ? 'is-fail' : ''} ${e.type === 'SAFETY_VERDICT' ? 'is-safety' : ''}`}>
                <span className="mono muted cv-ev__t">{new Date(e.ts).toLocaleTimeString([], { hour12: false })}</span>
                <span className="cv-ev__type mono">{eventLabel(e.type)}</span>
                <span className="cv-ev__sum" title={e.summary ?? ''}>{e.agentId && <span className="cv-ev__agent">{e.agentId}</span>}{e.summary ?? e.sourceId}</span>
                {e.latencyMs > 0 && <span className="mono muted cv-ev__ms">{e.latencyMs} ms</span>}
              </div>
            ))}
          </li>
        ))}
      </ol>
    </div>
  );
}
