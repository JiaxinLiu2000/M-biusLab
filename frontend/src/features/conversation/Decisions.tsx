// Decisions panel: open user decisions as cards (device consent, halt, evolution stall, UI extension) and answered history.
import { useState } from 'react';
import { source, useMobius } from '../../core/data';
import type { UserDecision } from '../../core/data';
import { translate, useT } from '../../core/i18n';
import { Badge, Button, EmptyState, Glyph } from '../../core/ui';
import { clock } from './shared';

/** Kind of decision derived from its context keys. */
type DecisionKind = 'device' | 'halt' | 'evolution' | 'ui' | 'general';

/** Translated display label of a decision kind. */
const kindLabel = (kind: DecisionKind) => translate('conversation.decision.kind.' + kind);

/** Translated label of a backend option; the raw option is still what is sent. */
function optionLabel(o: string) {
  const key = 'conversation.option.' + o.toLowerCase().replace(/\s+/g, '-');
  const text = translate(key);
  return text === key ? o : text;
}

/** Classifies a decision by the context the backend attached. */
function kindOf(d: UserDecision): DecisionKind {
  const c = d.context ?? {};
  if (c.deviceId || c.grantId || c.kind === 'DEVICE_CONSENT') return 'device';
  if (c.incidentId) return 'halt';
  if (c.proposalId || c.screenshotUrl || c.extensionId) return 'ui';
  if (c.runId || c.goalId || /stall|evolution/i.test(d.question)) return 'evolution';
  return 'general';
}

/** Answered decisions kept for this session (the store only holds open ones). */
const answeredLog: UserDecision[] = [];

/** Context details rendered as compact key/value rows (only short scalar values). */
function Details({ d }: { d: UserDecision }) {
  const rows = Object.entries(d.context ?? {}).filter(([k, v]) => !/url$/i.test(k) && (typeof v === 'string' || typeof v === 'number') && String(v).length < 60);
  if (!rows.length) return null;
  return <dl className="cv-kv">{rows.slice(0, 5).map(([k, v]) => <div key={k}><dt>{k.replace(/([A-Z])/g, ' $1').toLowerCase()}</dt><dd className="mono">{String(v)}</dd></div>)}</dl>;
}

/** One open decision card with option buttons. */
function DecisionCard({ d, onAnswered }: { d: UserDecision; onAnswered: (d: UserDecision) => void }) {
  const t = useT();
  const [busy, setBusy] = useState<string | null>(null);
  const [err, setErr] = useState<string | null>(null);
  const kind = kindOf(d);
  const shot = typeof d.context?.screenshotUrl === 'string' ? d.context.screenshotUrl : null;
  const answer = async (opt: string) => {
    setBusy(opt); setErr(null);
    try {
      const done = await source.answerDecision(d.id, opt);
      useMobius.getState().applyPatch({ decisions: useMobius.getState().decisions.filter((x) => x.id !== d.id) });
      onAnswered({ ...d, ...done, status: 'ANSWERED', answer: opt, answeredAt: done?.answeredAt ?? new Date().toISOString() });
    } catch (e) { setErr((e as Error).message); }
    setBusy(null);
  };
  return (
    <article className={`cv-card cv-dec cv-dec--${kind} cv-rise`} data-demo-id={`decision-${d.id}`}>
      <header className="cv-dec__head">
        <span className="cv-tile" style={{ ['--tile' as string]: 'var(--warn)' }} aria-hidden="true"><Glyph name="decisions" size={14} /></span><span className="cv-form__title">{kind === 'general' ? kindLabel('general') : t('conversation.decision.approval', { kind: kindLabel(kind).toLowerCase() })}</span>
        <Badge tone={kind === 'halt' ? 'alert' : kind === 'device' ? 'warn' : 'default'}>{kind === 'halt' ? t('conversation.decision.critical') : t('conversation.decision.open')}</Badge>
      </header>
      <dl className="cv-kv cv-form__fields">
        <div><dt>{t('conversation.decision.requestedBy')}</dt><dd className="mono">{d.requestedBy}</dd></div>
        <div><dt>{t('conversation.decision.filed')}</dt><dd className="mono">{clock(d.createdAt)}</dd></div>
        <div><dt>{t('conversation.decision.form')}</dt><dd className="mono">{d.id.slice(0, 12)}</dd></div>
      </dl>
      <p className="cv-dec__q">{d.question}</p>
      {shot && <a className="cv-shot" href={shot} target="_blank" rel="noreferrer"><img src={shot} alt={t('conversation.decision.screenshot')} loading="lazy" /></a>}
      <Details d={d} />
      <div className="cv-form__sign">
        <span className="cv-form__line" aria-hidden="true">{t('conversation.decision.signature')}</span>
        <div className="cv-dec__opts">
          {d.options.map((o, i) => (
            <Button key={o} variant={i === 0 ? 'primary' : 'default'} disabled={!!busy} onClick={() => answer(o)} data-demo-id={`decision-${d.id}-${o.toLowerCase().replace(/\s+/g, '-')}`}>
              {busy === o ? t('conversation.decision.sending') : optionLabel(o)}
            </Button>
          ))}
        </div>
      </div>
      {err && <p className="cv-err">{err}</p>}
    </article>
  );
}

/** Decisions panel body. */
export function DecisionsPanel() {
  const t = useT();
  const open = useMobius((s) => s.decisions).filter((d) => d.status === 'OPEN');
  const [answered, setAnswered] = useState<UserDecision[]>(answeredLog);
  const [showHistory, setShowHistory] = useState(false);
  const onAnswered = (d: UserDecision) => { answeredLog.unshift(d); setAnswered([...answeredLog]); };
  return (
    <div className="cv-decisions">
      {!open.length && <EmptyState text={t('conversation.decision.empty')} />}
      {open.map((d) => <DecisionCard key={d.id} d={d} onAnswered={onAnswered} />)}
      {answered.length > 0 && (
        <div className="cv-answered">
          <button type="button" className="cv-answered__toggle" aria-expanded={showHistory} onClick={() => setShowHistory(!showHistory)}>
            <span className={`cv-rot ${showHistory ? 'is-open' : ''}`}><Glyph name="chevron" size={12} /></span>{t('conversation.decision.answered', { count: answered.length })}
          </button>
          {showHistory && (
            <ul>{answered.map((d) => <li key={d.id}><span>{d.question}</span><span className="mono">{d.answer ? optionLabel(d.answer) : ''}</span></li>)}</ul>
          )}
        </div>
      )}
    </div>
  );
}
