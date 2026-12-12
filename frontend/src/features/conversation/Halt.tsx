// Global halt overlay (slot "halt"): caution-tape frame around the viewport, blocked content, and one incident card.
import { useEffect, useState } from 'react';
import { api, source, useMobius } from '../../core/data';
import type { DemoSource, HaltState } from '../../core/data';
import { translate, useT } from '../../core/i18n';
import { Button } from '../../core/ui';
import { clock, enumLabel } from './shared';

/** Halt answers understood by POST /api/safety/halt/{projectId}/decide (raw backend values, never translated). */
const ANSWERS = { resume: 'Resume', rollback: 'Roll back last change', keep: 'Keep halted' } as const;

/** Applies a halt decision (live: decide endpoint; demo: resume locally with a system note). */
async function decide(projectId: string, key: keyof typeof ANSWERS) {
  const st = useMobius.getState();
  if (source.kind === 'live') {
    const h = await api<HaltState>(`/safety/halt/${projectId}/decide`, { body: { answer: ANSWERS[key], note: null } });
    st.applyPatch({ safety: { ...st.safety, halt: h } });
    return;
  }
  if (key === 'keep') return;
  const demo = source as DemoSource;
  await demo.resume(projectId);
  demo.say(st.meId, 'SYSTEM', key === 'rollback' ? translate('conversation.halt.demoRolledBack') : translate('conversation.halt.demoResumed'));
}

/** Halt overlay; stays mounted 400 ms after resume for the exit transition. */
export function HaltOverlay() {
  const t = useT();
  const halt = useMobius((s) => s.safety.halt);
  const incident = useMobius((s) => s.safety.incidents.find((i) => i.id === s.safety.halt?.incidentId) ?? null);
  const evidence = useMobius((s) => [...s.monitorEvents].reverse().find((e) => e.type === 'SAFETY_VERDICT' && e.status !== 'OK') ?? null);
  const halted = !!halt?.halted;
  const [mounted, setMounted] = useState(halted);
  const [kept, setKept] = useState(false);
  const [busy, setBusy] = useState<string | null>(null);
  const [err, setErr] = useState<string | null>(null);
  useEffect(() => {
    if (halted) { setMounted(true); setKept(false); return; }
    const t = window.setTimeout(() => setMounted(false), 400);
    return () => window.clearTimeout(t);
  }, [halted]);
  if (!mounted) return null;
  const last = halt?.halted ? halt : null;
  const pid = halt?.projectId ?? '';
  const act = async (key: keyof typeof ANSWERS) => {
    setBusy(key); setErr(null);
    try { await decide(pid, key); if (key === 'keep') setKept(true); } catch (e) { setErr((e as Error).message); }
    setBusy(null);
  };
  const rules = incident?.ruleIds ?? [];
  return (
    <div className={`cv-halt ${halted ? 'is-on' : 'is-leaving'}`} role="alertdialog" aria-modal="true" aria-labelledby="cv-halt-title">
      <div className="cv-halt__shade" />
      <div className="cv-halt__tape cv-halt__tape--top" aria-hidden="true" />
      <div className="cv-halt__tape cv-halt__tape--bottom" aria-hidden="true" />
      <div className="cv-halt__tape cv-halt__tape--left" aria-hidden="true" />
      <div className="cv-halt__tape cv-halt__tape--right" aria-hidden="true" />
      <div className="cv-halt__label">{t('conversation.halt.title')}</div>
      {kept ? (
        <button type="button" className="cv-halt__pill" onClick={() => setKept(false)} data-demo-id="incident-reopen">{t('conversation.halt.stays')}</button>
      ) : (
        <article className="cv-halt__card" data-demo-id="incident-card">
          <header>
            <span className="cv-halt__sev">{t('conversation.halt.incident', { severity: enumLabel('conversation.sev', incident?.severity ?? 'CRITICAL') })}</span>
            <span className="muted cv-small mono">{last?.haltedBy ? t('conversation.halt.haltedBy', { who: last.haltedBy }) : t('conversation.halt.halted')}{last?.haltedAt ? ' · ' + clock(last.haltedAt) : ''}</span>
          </header>
          <h2 id="cv-halt-title">{incident?.message ?? last?.reason ?? t('conversation.halt.defaultMsg')}</h2>
          <table className="sl-table cv-jtable cv-halt__facts">
            <tbody>
              <tr><th scope="row">{t('conversation.halt.rule')}</th><td className="mono">{rules.length ? rules.join(', ') : t('conversation.halt.hardRule')}</td></tr>
              <tr><th scope="row">{t('conversation.halt.agent')}</th><td className="mono">{incident?.agentId ?? evidence?.agentId ?? t('conversation.halt.unknown')}</td></tr>
              {evidence?.summary && <tr><th scope="row">{t('conversation.halt.evidence')}</th><td>{evidence.summary}</td></tr>}
              {!!last?.stoppedRuns.length && <tr><th scope="row">{t('conversation.halt.stopped')}</th><td className="mono">{t('conversation.halt.runs', { count: last.stoppedRuns.length })}</td></tr>}
            </tbody>
          </table>
          <p className="cv-halt__rec"><span className="cv-kick">{t('conversation.halt.recommended')}</span>{incident?.recommendedAction ?? t('conversation.halt.defaultAction')}</p>
          <div className="cv-halt__actions">
            <Button variant="primary" disabled={!!busy || !halted} onClick={() => act('rollback')} data-demo-id="incident-rollback">{busy === 'rollback' ? t('conversation.halt.rollingBack') : t('conversation.halt.rollback')}</Button>
            <Button disabled={!!busy || !halted} onClick={() => act('resume')} data-demo-id="incident-resume">{busy === 'resume' ? t('conversation.halt.resuming') : t('conversation.halt.resume')}</Button>
            <Button variant="ghost" disabled={!!busy || !halted} onClick={() => act('keep')} data-demo-id="incident-keep">{t('conversation.halt.keep')}</Button>
          </div>
          {err && <p className="cv-err">{err}</p>}
        </article>
      )}
    </div>
  );
}
