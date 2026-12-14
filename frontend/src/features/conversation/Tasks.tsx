// Tasks panel: the board with four distinct item styles, original-plan progress and a "since you were away" summary.
import { useEffect, useMemo, useRef, useState } from 'react';
import { apiOr, selectCurrentProject, source, useMobius } from '../../core/data';
import type { TaskEvent, TaskItem } from '../../core/data';
import { useT } from '../../core/i18n';
import { Button, EmptyState } from '../../core/ui';
import { enumLabel, reducedMotion } from './shared';

/** Visual look of a task row. */
type TaskLook = 'done' | 'failed' | 'new' | 'struck' | 'running' | 'planned';

/** Visual style of an item: done / failed / new / struck / running / planned. */
function styleOf(t: TaskItem): TaskLook {
  if (t.status === 'STRUCK' || t.displayStyle === 'STRUCK') return 'struck';
  if (t.status === 'FAILED' || t.displayStyle === 'FAILED') return 'failed';
  if (t.status === 'DONE' || t.displayStyle === 'DONE') return 'done';
  if (t.displayStyle === 'NEW' || t.displayStyle === 'REPLACEMENT') return 'new';
  return t.status === 'RUNNING' ? 'running' : 'planned';
}

/** Leading mark per style (hairline check, cross, outlined dot). */
function Mark({ kind }: { kind: TaskLook }) {
  const p = { width: 14, height: 14, viewBox: '0 0 24 24', fill: 'none', stroke: 'currentColor', strokeWidth: 1.5, strokeLinecap: 'round' as const, strokeLinejoin: 'round' as const, 'aria-hidden': true };
  if (kind === 'done') return <svg {...p}><path d="M5 12.5l4.5 4.5L19 7.5" /></svg>;
  if (kind === 'failed') return <svg {...p}><path d="M6 6l12 12M18 6L6 18" /></svg>;
  if (kind === 'struck') return <svg {...p}><path d="M5 12h14" /></svg>;
  return <svg {...p}><circle cx="12" cy="12" r={kind === 'running' ? 4 : 5} fill={kind === 'running' ? 'currentColor' : 'none'} /></svg>;
}

const OP_LABEL: Record<string, string> = { ADD: 'added', ADDED: 'added', DONE: 'done', COMPLETE: 'done', FAIL: 'failed', FAILED: 'failed', STRIKE: 'struck', STRUCK: 'struck', STRIKE_REPLACE: 'replaced', START: 'started', STARTED: 'started', REPLACE: 'replaced', UPDATE: 'updated', RESTRUCTURE: 'restructured', ARCHIVE: 'archived' };

/** Changes since the researcher last marked the board seen: live via eventsSince, demo derived from item styles. */
function useSinceAway(boardId: string | undefined, tasks: TaskItem[]) {
  const key = 'mobius.ui.tasks.seen.' + (boardId ?? 'none');
  const [cursor, setCursor] = useState<string>(() => { try { return localStorage.getItem(key) ?? ''; } catch { return ''; } });
  const [events, setEvents] = useState<TaskEvent[]>([]);
  useEffect(() => { try { setCursor(localStorage.getItem(key) ?? ''); } catch { /* ignore */ } }, [key]);
  useEffect(() => {
    if (!boardId || source.kind !== 'live') return;
    void apiOr<TaskEvent[]>(`/tasks/${boardId}/events?after=${Number(cursor) || 0}&limit=200`, []).then(setEvents);
  }, [boardId, cursor, tasks.length]);
  const derived = useMemo(() => {
    if (source.kind === 'live') return events.map((e) => ({ op: OP_LABEL[e.op.toUpperCase()] ?? e.op.toLowerCase(), taskId: e.taskId ?? null }));
    const seenIds = new Set(cursor.split(',').filter(Boolean));
    return tasks.filter((t) => !seenIds.has(t.id + ':' + styleOf(t)) && ['done', 'failed', 'new', 'struck'].includes(styleOf(t)))
      .map((t) => ({ op: { done: 'done', failed: 'failed', new: 'added', struck: 'struck' }[styleOf(t) as 'done'] ?? 'updated', taskId: t.id }));
  }, [events, tasks, cursor]);
  const markSeen = () => {
    const next = source.kind === 'live' ? String(events.length ? Math.max(...events.map((e) => e.id)) : Number(cursor) || 0) : tasks.map((t) => t.id + ':' + styleOf(t)).join(',');
    try { localStorage.setItem(key, next); } catch { /* ignore */ }
    setCursor(next);
    setEvents([]);
  };
  return { changes: derived, markSeen };
}

/** Tasks panel body. */
export function TasksPanel() {
  const t = useT();
  const tasks = useMobius((s) => s.tasks);
  const project = useMobius(selectCurrentProject);
  const list = useMemo(() => tasks.filter((t) => !t.archived).sort((a, b) => a.sortOrder - b.sortOrder), [tasks]);
  const byId = useMemo(() => Object.fromEntries(list.map((t) => [t.id, t])), [list]);
  const { changes, markSeen } = useSinceAway(project?.boardId ?? list[0]?.boardId, list);
  const listRef = useRef<HTMLUListElement>(null);
  const changed = new Set(changes.map((c) => c.taskId).filter(Boolean) as string[]);

  if (!list.length) return <EmptyState text={t('conversation.tasks.empty')} />;
  const original = list.filter((t) => t.displayStyle !== 'NEW' && t.displayStyle !== 'REPLACEMENT' && t.origin !== 'replacement');
  const done = original.filter((t) => styleOf(t) === 'done').length;
  const struck = original.filter((t) => styleOf(t) === 'struck').length;
  const pct = original.length ? done / Math.max(1, original.length - struck) : 0;
  const counts = changes.reduce<Record<string, number>>((m, c) => ({ ...m, [c.op]: (m[c.op] ?? 0) + 1 }), {});
  const scrollToChanges = () => {
    const el = listRef.current?.querySelector('.is-changed');
    el?.scrollIntoView({ behavior: reducedMotion() ? 'auto' : 'smooth', block: 'center' });
  };
  return (
    <div className="cv-tasks">
      <div className="cv-progress" aria-label={t('conversation.tasks.progress', { done, total: original.length - struck })}>
        <div className="cv-progress__row"><span className="sl-kicker cv-kick">{t('conversation.tasks.protocol')}</span><span className="mono">{done} / {original.length - struck}{struck ? <span className="muted"> · {t('conversation.tasks.struck', { count: struck })}</span> : null}</span></div>
        <div className="cv-progress__track"><div className="cv-progress__fill" style={{ transform: `scaleX(${Math.min(1, pct)})` }} /></div>
      </div>
      {changes.length > 0 && (
        <div className="cv-away" role="status" data-demo-id="tasks-since-away">
          <span>{t('conversation.tasks.away', { changes: Object.entries(counts).map(([op, n]) => `${n} ${enumLabel('conversation.op', op)}`).join(t('conversation.list.sep')) })}</span>
          <span className="cv-away__btns"><Button variant="ghost" onClick={scrollToChanges}>{t('conversation.tasks.show')}</Button><Button variant="ghost" onClick={markSeen}>{t('conversation.tasks.markSeen')}</Button></span>
        </div>
      )}
      <ul className="cv-tasklist" ref={listRef}>
        {list.map((tk, i) => {
          const kind = styleOf(tk);
          const repl = tk.replacedBy ? byId[tk.replacedBy] : undefined;
          return (
            <li key={tk.id} data-demo-id={`task-${tk.id}`} data-style={kind} className={`cv-task cv-task--${kind} ${changed.has(tk.id) ? 'is-changed' : ''}`}
              style={kind === 'new' ? { animationDelay: `${Math.min(i, 8) * 50}ms` } : undefined}>
              <span className="cv-task__mark"><Mark kind={kind} /></span>
              <span className="cv-task__body">
                <span className="cv-task__title">{tk.title}{kind === 'new' && <span className="cv-new">{t('conversation.tasks.new')}</span>}</span>
                {kind === 'struck' && (repl ? <span className="cv-task__repl">→ {repl.title}</span> : tk.detail && <span className="cv-task__repl">→ {tk.detail}</span>)}
                {kind === 'failed' && tk.detail && <span className="cv-task__detail">{tk.detail}</span>}
              </span>
              {tk.ownerAgentId && <span className="muted mono cv-small">{tk.ownerAgentId}</span>}
            </li>
          );
        })}
      </ul>
    </div>
  );
}
