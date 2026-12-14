// Chat panel: per-researcher threads, markdown-light messages with streaming reveal, composer bound to ui.chatDraft,
// attachments, preparation actions with inline result cards, and the long-press deploy control.
import { useEffect, useMemo, useRef, useState } from 'react';
import { api, apiOr, selectCurrentProject, source, useMobius } from '../../core/data';
import type { DesignVersion, PrepResult, ProjectMessage, ProjectUpload } from '../../core/data';
import { useT } from '../../core/i18n';
import { Button, EmptyState, Glyph, IconButton, LongPressButton, Spinner } from '../../core/ui';
import { Markdown } from './Markdown';
import { Avatar } from './Researchers';
import { clock, enumLabel, reducedMotion, researcherName, uploadFile } from './shared';

/** Message ids already present when the app first rendered chat; only later assistant messages stream in. */
const seen = new Set<string>();
let seeded = false;

/** Reveals text progressively (about 400 chars/s) once; reduced motion shows it at once. */
function Reveal({ id, text }: { id: string; text: string }) {
  // Decided once per mount: `seen` is filled by the effect, so reading it on every render would flip `animate`
  // to false mid-animation and freeze the message at the few characters revealed so far.
  const animate = useRef(!seen.has(id) && !reducedMotion()).current;
  const [n, setN] = useState(animate ? 0 : text.length);
  useEffect(() => {
    seen.add(id);
    if (!animate) {
      setN(text.length);
      return;
    }
    const t0 = performance.now();
    let raf = 0;
    const step = () => {
      const c = Math.min(text.length, Math.round(((performance.now() - t0) / 1000) * 400));
      setN(c);
      if (c < text.length) raf = requestAnimationFrame(step);
    };
    raf = requestAnimationFrame(step);
    return () => cancelAnimationFrame(raf);
  }, [id, text, animate]);
  return n >= text.length ? <Markdown text={text} /> : <div className="cv-md"><p>{text.slice(0, n)}<span className="cv-caret" /></p></div>;
}

/** Strips the backend's "[SAFETY]"-style prefix from system notices. */
function noticeText(m: ProjectMessage) {
  return m.content.replace(/^\[[A-Z]+\]\s*/, '');
}

/** One chat message row; role decides the label and layout. */
function Message({ m, who }: { m: ProjectMessage; who: string }) {
  const t = useT();
  if (m.role === 'SYSTEM') {
    const safety = /^\[SAFETY\]/i.test(m.content);
    return <div className={`cv-notice ${safety ? 'cv-notice--safety' : ''}`} role="note">{safety && <Glyph name="safety" size={14} />}<span>{noticeText(m)}</span></div>;
  }
  if (m.role === 'USER') {
    return (
      <div className="cv-msg cv-msg--user">
        <div className="cv-msg__meta cv-log"><Avatar name={who} size={18} /><span className="cv-msg__who cv-serif-name">{who}</span><span className="cv-log__sep">·</span><span className="cv-log__role">{t('conversation.role.researcher')}</span><span className="cv-log__sep">·</span><span className="mono">{clock(m.createdAt)}</span></div>
        <div className="cv-msg__bubble"><Markdown text={m.content} /></div>
        {(m.forwarded || m.triage) && <div className="cv-triage">{m.forwarded ? t('conversation.triage.forwarded') : enumLabel('conversation.triage', m.triage ?? '')}</div>}
      </div>
    );
  }
  const chatModule = m.role === 'CHAT_MODULE';
  const long = m.content.length > 160;
  return (
    <div className={`cv-msg cv-msg--agent ${chatModule ? 'cv-msg--module' : ''} ${long ? 'cv-msg--long' : ''}`}>
      <div className="cv-msg__meta cv-log">
        <span className="mono">{clock(m.createdAt)}</span><span className="cv-log__sep">·</span>
        <span className="cv-tile" style={{ ['--tile' as string]: chatModule ? 'var(--kind-agent)' : 'var(--kind-master)' }} aria-hidden="true"><Glyph name={chatModule ? 'chat' : 'agent'} size={14} /></span>
        <span className="cv-msg__who">{chatModule ? t('conversation.role.chatModule') : t('conversation.role.master')}</span><span className="cv-log__sep">·</span>
        <span className="cv-log__role">{chatModule ? t('conversation.role.sideChannel') : t('conversation.role.orchestrator')}</span>
        {chatModule && <span className="muted cv-msg__sub">{t('conversation.role.sideNote')}</span>}
      </div>
      <Reveal id={m.id} text={m.content} />
    </div>
  );
}

/** Thread start indices per researcher (messages only append, so indices are stable), kept in localStorage. */
function useThreads(rid: string) {
  const key = 'mobius.ui.chat.threads.' + rid;
  const read = () => { try { return JSON.parse(localStorage.getItem(key) ?? '[]') as number[]; } catch { return []; } };
  const [starts, setStarts] = useState<number[]>(read);
  useEffect(() => setStarts(read()), [rid]); // eslint-disable-line react-hooks/exhaustive-deps
  const save = (next: number[]) => { setStarts(next); try { localStorage.setItem(key, JSON.stringify(next)); } catch { /* ignore */ } };
  return [starts, save] as const;
}

/** Inline cards for preparation results: critique, alternatives with pilot scores, predictions, recommendation. */
function PrepCards({ prep }: { prep: PrepResult }) {
  const t = useT();
  const best = prep.pilots.reduce<string | null>((b, p) => (!b || p.accuracy > (prep.pilots.find((x) => x.approach === b)?.accuracy ?? -1) ? p.approach : b), null);
  return (
    <div className="cv-prep" data-demo-id="prep-cards">
      {prep.critique && (
        <section className="cv-card cv-paper cv-rise">
          <h4><span className="cv-paper__n">1</span>{t('conversation.prep.critique')} <span className="cv-paper__meta">{t('conversation.prep.severity', { level: enumLabel('conversation.risk', prep.critique.severity.toUpperCase()) })}</span></h4>
          <ol className="cv-paper__list">{[...prep.critique.objections, ...prep.critique.risks, ...prep.critique.missingControls].slice(0, 6).map((o, i) => <li key={i}>{o}</li>)}</ol>
        </section>
      )}
      {prep.alternatives.length > 0 && (
        <section className="cv-card cv-paper cv-rise" style={{ animationDelay: '50ms' }}>
          <h4><span className="cv-paper__n">2</span>{t('conversation.prep.alternatives')}</h4>
          <table className="sl-table cv-jtable">
            <caption>{t('conversation.prep.caption')}</caption>
            <thead><tr><th>{t('conversation.prep.approach')}</th><th className="num">{t('conversation.prep.acc')}</th><th className="num">n</th><th className="num">{t('conversation.prep.cost')}</th></tr></thead>
            <tbody>
              {prep.alternatives.map((a) => {
                const pilot = prep.pilots.find((p) => p.approach === a.name);
                const cost = pilot?.costUsd;
                return (
                  <tr key={a.name} className={pilot && pilot.approach === best ? 'is-best' : ''}>
                    <td><strong>{a.name}</strong>{pilot && pilot.approach === best && <sup>†</sup>}<span className="cv-jtable__idea">{a.idea}</span></td>
                    <td className="num">{pilot ? pilot.accuracy.toFixed(2) : '–'}</td>
                    <td className="num">{pilot ? pilot.sampled : '–'}</td>
                    <td className="num">{typeof cost === 'number' ? `$${cost.toFixed(2)}` : '–'}</td>
                  </tr>
                );
              })}
            </tbody>
          </table>
          {best && <p className="cv-jtable__note">{t('conversation.prep.best')}</p>}
        </section>
      )}
      {prep.predictions.length > 0 && (
        <section className="cv-card cv-paper cv-rise" style={{ animationDelay: '100ms' }}>
          <h4><span className="cv-paper__n">3</span>{t('conversation.prep.prediction')}</h4>
          <table className="sl-table cv-jtable">
            <thead><tr><th>{t('conversation.prep.approach')}</th><th className="num">{t('conversation.prep.expected')}</th><th className="num">{t('conversation.prep.conf')}</th></tr></thead>
            <tbody>{prep.predictions.map((p) => <tr key={p.approach}><td>{p.approach}</td><td className="num">{p.expectedScore?.toFixed(2) ?? '–'}</td><td className="num">{p.confidence != null ? `${Math.round(p.confidence * 100)}%` : '–'}</td></tr>)}</tbody>
          </table>
        </section>
      )}
      {prep.recommendation && <section className="cv-card cv-paper cv-card--rec cv-rise" style={{ animationDelay: '150ms' }}><h4><span className="cv-paper__n">4</span>{t('conversation.prep.recommendation')}</h4><p>{prep.recommendation}</p></section>}
    </div>
  );
}

/** Deploy control plus the locked criteria summary once the project is deployed. */
function DeployBlock() {
  const t = useT();
  const project = useMobius(selectCurrentProject);
  const design = useMobius((s) => s.design);
  const [err, setErr] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  if (!project) return null;
  const deployed = project.phase === 'DEPLOYED' || project.phase === 'DEPLOYING' || project.phase === 'DONE';
  const crit = design?.body.criteria;
  const confirm = async (ms: number) => {
    setBusy(true); setErr(null);
    try {
      const r = await source.deploy(project.id, ms);
      if (!r.deployed) setErr(t('conversation.deploy.stopped', { step: r.failedStep ?? t('conversation.deploy.aStep'), error: r.error ?? t('conversation.deploy.seeDecisions') }));
      else await useMobius.getState().reload(project.id);
    } catch (e) { setErr(String((e as Error).message)); }
    setBusy(false);
  };
  if (deployed) {
    return (
      <div className="cv-locked cv-rise" data-demo-id="criteria-locked">
        <span className="cv-lock" aria-hidden="true"><svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.25" strokeLinecap="round"><rect x="5" y="11" width="14" height="9" rx="1.5" /><path d="M8 11V8a4 4 0 0 1 8 0v3" /></svg></span>
        <span>{t('conversation.deploy.locked', { crit: crit ? t('conversation.deploy.lockedCrit', { count: crit.criteria.length, noise: crit.noiseThreshold }) : '', held: design?.body.heldOutCount != null ? t('conversation.deploy.lockedHeld', { count: design.body.heldOutCount }) : '', version: design?.version ?? 1 })}</span>
      </div>
    );
  }
  return (
    <div className="cv-deploy">
      <LongPressButton holdMs={1500} demoId="deploy" label={t('conversation.deploy.label')} onConfirm={confirm}>{busy ? t('conversation.deploy.deploying') : t('conversation.deploy.hold')}</LongPressButton>
      <span className="muted cv-small">{crit ? t('conversation.deploy.locksCrit', { count: crit.criteria.length }) : t('conversation.deploy.locks')}</span>
      {err && <span className="cv-err">{err}</span>}
    </div>
  );
}

/** Chat panel body. */
export function ChatPanel() {
  const t = useT();
  const meId = useMobius((s) => s.meId);
  const draft = useMobius((s) => s.ui.chatDraft);
  const rid = draft.researcherId ?? meId;
  const chat = useMobius((s) => s.chat);
  const [team, setTeam] = useState(false);
  const researchers = useMobius((s) => s.researchers);
  const project = useMobius(selectCurrentProject);
  const design = useMobius((s) => s.design);
  // Team view merges every researcher's thread by time; otherwise only the active researcher's thread.
  const msgs = useMemo(() => (team
    ? Object.values(chat).flat().sort((a, b) => a.createdAt.localeCompare(b.createdAt) || a.seq - b.seq)
    : chat[rid] ?? []), [chat, rid, team]);
  if (!seeded) { seeded = true; Object.values(useMobius.getState().chat).flat().forEach((m) => seen.add(m.id)); }

  const [starts, setStarts] = useThreads(team ? '_team' : rid);
  const [thread, setThread] = useState<number | null>(null); // null = latest
  const [showHistory, setShowHistory] = useState(false);
  const [files, setFiles] = useState<ProjectUpload[]>([]);
  const [note, setNote] = useState<string | null>(null);
  const [busy, setBusy] = useState<string | null>(null);
  const [prep, setPrep] = useState<PrepResult | null>(null);
  const listRef = useRef<HTMLDivElement>(null);
  const fileRef = useRef<HTMLInputElement>(null);

  // Thread segments: [startIndex, endIndex) over msgs.
  const bounds = useMemo(() => {
    const b = [0, ...starts.filter((i) => i > 0 && i <= msgs.length)];
    return b.map((s, i) => [s, i + 1 < b.length ? b[i + 1] : msgs.length] as const);
  }, [starts, msgs]);
  const active = thread ?? bounds.length - 1;
  const [from, to] = bounds[Math.min(active, bounds.length - 1)] ?? [0, msgs.length];
  const visible = active === bounds.length - 1 ? msgs.slice(from) : msgs.slice(from, to);

  useEffect(() => { setThread(null); }, [rid]);
  useEffect(() => {
    const el = listRef.current;
    if (el) el.scrollTo({ top: el.scrollHeight, behavior: reducedMotion() ? 'auto' : 'smooth' });
  }, [visible.length, draft.text]);
  useEffect(() => {
    if (source.kind !== 'live' || !project) return;
    void apiOr<PrepResult | null>(`/projects/${project.id}/prep`, null).then((p) => p && setPrep(p));
  }, [project?.id]); // eslint-disable-line react-hooks/exhaustive-deps

  const body = design?.body;
  const prepShown: PrepResult | null = prep ?? (body?.critique || body?.alternatives?.length
    ? { designId: design!.id, version: design!.version, critique: body.critique ?? { objections: [], risks: [], missingControls: [], severity: 'LOW' }, alternatives: body.alternatives ?? [], pilots: body.pilots ?? [], predictions: body.predictions ?? [], recommendation: body.recommendation ?? '' }
    : null);

  const send = async () => {
    const text = draft.text.trim();
    if (!text) return;
    const st = useMobius.getState();
    st.setUi({ chatDraft: { text: '', researcherId: draft.researcherId } });
    const withFiles = files.length ? `${text}\n\n${t('conversation.chat.attached', { files: files.map((f) => '`' + f.workspacePath + '`').join(', ') })}` : text;
    setFiles([]);
    try { await st.sendChat(withFiles, rid); } catch (e) { setNote(t('conversation.chat.notSent', { error: (e as Error).message })); }
  };
  const attach = async (list: FileList | null) => {
    if (!list?.length) return;
    if (!project || source.kind !== 'live') { setFiles((f) => [...f, ...[...list].map((x, i) => ({ id: 'local' + i + x.name, projectId: 'demo', fileName: x.name, workspacePath: 'uploads/' + x.name, sizeBytes: x.size, sha256: '', createdAt: new Date().toISOString() }))]); return; }
    setBusy('upload');
    try { for (const f of [...list]) { const u = await uploadFile(project.id, f); setFiles((x) => [...x, u]); } } catch (e) { setNote((e as Error).message); }
    setBusy(null);
  };
  const draftDesign = async () => {
    if (!project || source.kind !== 'live') { setNote(t('conversation.chat.draftNote')); return; }
    setBusy('draft');
    try { const d = await api<DesignVersion>(`/projects/${project.id}/design/draft`, { method: 'POST', body: {} }); useMobius.getState().applyPatch({ design: d }); setNote(t('conversation.chat.draftReady', { version: d.version })); } catch (e) { setNote(t('conversation.chat.draftFailed', { error: (e as Error).message })); }
    setBusy(null);
  };
  const runPrep = async () => {
    if (!project || source.kind !== 'live') { if (!prepShown) setNote(t('conversation.chat.prepNote')); return; }
    setBusy('prep');
    try { setPrep(await api<PrepResult>(`/projects/${project.id}/prep/run`, { method: 'POST', body: {} })); } catch (e) { setNote(t('conversation.chat.prepFailed', { error: (e as Error).message })); }
    setBusy(null);
  };
  const newThread = () => {
    if (!msgs.length || starts.includes(msgs.length)) return;
    setStarts([...starts, msgs.length]);
    setThread(null);
  };

  const name = researcherName(researchers, rid);
  const preDeploy = project && (project.phase === 'PREPARING' || project.phase === 'DESIGN_REVIEW');
  return (
    <div className="cv-chat">
      <div className="cv-chat__bar">
        <button type="button" className="cv-chat__thread" aria-expanded={showHistory} onClick={() => setShowHistory(!showHistory)} data-demo-id="chat-history">
          <Avatar name={team ? t('conversation.chat.team') : name} size={18} /><span>{team ? t('conversation.chat.allResearchers') : name}</span><span className="muted">· {bounds.length > 1 ? t('conversation.chat.threadOf', { n: active + 1, total: bounds.length }) : t('conversation.chat.thread')}</span>
          <Glyph name="chevron" size={12} />
        </button>
        <button type="button" className={`cv-chip ${team ? 'is-on' : ''}`} aria-pressed={team} onClick={() => { setTeam(!team); setThread(null); }} data-demo-id="chat-team">{t('conversation.chat.wholeTeam')}</button>
        <IconButton icon="plus" label={t('conversation.chat.newThread')} onClick={newThread} data-demo-id="chat-new-thread" />
      </div>
      {showHistory && (
        <ul className="cv-history" aria-label={t('conversation.chat.threadsOf', { name })}>
          {bounds.map(([s, e], i) => {
            const first = msgs.slice(s, e).find((m) => m.role === 'USER') ?? msgs[s];
            return (
              <li key={i}><button type="button" className={i === active ? 'is-active' : ''} onClick={() => { setThread(i === bounds.length - 1 ? null : i); setShowHistory(false); }}>
                <span className="cv-history__t">{first ? first.content.slice(0, 60) : t('conversation.chat.newThread')}</span>
                <span className="muted mono">{t('conversation.chat.msgCount', { count: e - s })}{first ? ' · ' + clock(first.createdAt) : ''}</span>
              </button></li>
            );
          })}
        </ul>
      )}
      <div className="cv-chat__list" ref={listRef} aria-live="polite">
        {!visible.length && !draft.text && <EmptyState text={project ? t('conversation.chat.emptyThread', { name }) : t('conversation.chat.emptyProject')} />}
        {visible.map((m) => <Message key={m.id} m={m} who={researcherName(researchers, m.researcherId ?? rid)} />)}
        {active === bounds.length - 1 && prepShown && preDeploy && <PrepCards prep={prepShown} />}
        {draft.text && <div className="cv-msg cv-msg--user cv-msg--draft"><div className="cv-msg__meta"><Avatar name={name} size={18} /><span className="cv-msg__who">{name}</span><span className="muted">{t('conversation.chat.typing')}</span></div></div>}
      </div>
      {note && <div className="cv-chat__note" role="status"><span>{note}</span><IconButton icon="close" label={t('conversation.chat.dismiss')} onClick={() => setNote(null)} /></div>}
      {preDeploy && (
        <div className="cv-chat__actions">
          <Button onClick={draftDesign} disabled={busy === 'draft'} data-demo-id="prep-draft">{busy === 'draft' ? t('conversation.chat.drafting') : t('conversation.chat.draftDesign')}</Button>
          <Button onClick={runPrep} disabled={busy === 'prep'} data-demo-id="prep-run">{busy === 'prep' ? t('conversation.chat.running') : t('conversation.chat.runPrep')}</Button>
        </div>
      )}
      <DeployBlock />
      <form className="cv-composer" onSubmit={(e) => { e.preventDefault(); void send(); }}>
        {files.length > 0 && <div className="cv-files">{files.map((f) => <span key={f.id} className="cv-file mono">{f.fileName}<button type="button" aria-label={t('conversation.chat.remove', { name: f.fileName })} onClick={() => setFiles(files.filter((x) => x !== f))}>×</button></span>)}</div>}
        <textarea data-demo-id="chat-composer" aria-label={t('conversation.chat.messageAs', { name })} placeholder={t('conversation.chat.placeholder', { name })} rows={2}
          value={draft.text} onChange={(e) => useMobius.getState().setUi({ chatDraft: { text: e.target.value, researcherId: draft.researcherId } })}
          onKeyDown={(e) => { if (e.key === 'Enter' && !e.shiftKey) { e.preventDefault(); void send(); } }} />
        <div className="cv-composer__row">
          <input ref={fileRef} type="file" multiple hidden onChange={(e) => { void attach(e.target.files); e.target.value = ''; }} />
          <Button variant="ghost" onClick={() => fileRef.current?.click()} data-demo-id="chat-attach" disabled={busy === 'upload'}>{busy === 'upload' ? <Spinner size={12} /> : t('conversation.chat.attach')}</Button>
          <span className="muted cv-small">{t('conversation.chat.newline')}</span>
          <Button variant="primary" type="submit" data-demo-id="chat-send" disabled={!draft.text.trim()}>{t('conversation.chat.send')}</Button>
        </div>
      </form>
    </div>
  );
}
