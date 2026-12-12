// Topbar researcher chip and switcher: who is at this screen, their role, machine and last seen.
import { useEffect, useRef, useState } from 'react';
import { useMobius } from '../../core/data';
import { useT } from '../../core/i18n';
import { ago, initials } from './shared';

/** Round avatar with initials; `size` in px. */
export function Avatar({ name, size = 22 }: { name: string; size?: number }) {
  return <span className="cv-avatar" style={{ width: size, height: size, fontSize: Math.round(size * 0.42) }} aria-hidden="true">{initials(name)}</span>;
}

/** Topbar chip that opens the researcher list; picking one switches identity and chat thread. */
export function ResearcherSwitcher() {
  const t = useT();
  const researchers = useMobius((s) => s.researchers);
  const meId = useMobius((s) => s.meId);
  const nodes = useMobius((s) => s.clusterNodes);
  const [open, setOpen] = useState(false);
  const root = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (!open) return;
    const close = (e: MouseEvent) => !root.current?.contains(e.target as Node) && setOpen(false);
    const esc = (e: KeyboardEvent) => e.key === 'Escape' && setOpen(false);
    window.addEventListener('mousedown', close);
    window.addEventListener('keydown', esc);
    return () => { window.removeEventListener('mousedown', close); window.removeEventListener('keydown', esc); };
  }, [open]);
  const me = researchers.find((r) => r.id === meId);
  const name = me?.displayName ?? meId;
  const pick = (id: string) => {
    const st = useMobius.getState();
    st.setResearcher(id);
    st.setUi({ chatDraft: { text: st.ui.chatDraft.text, researcherId: id } });
    setOpen(false);
  };
  return (
    <div className="cv-switch" ref={root}>
      <button type="button" className="cv-switch__chip" aria-haspopup="listbox" aria-expanded={open} data-demo-id="researcher-switcher"
        onClick={() => setOpen(!open)} title={t('conversation.switch.title')}>
        <Avatar name={name} />
        <span>{name}</span>
      </button>
      {open && (
        <ul className="cv-switch__menu" role="listbox" aria-label={t('conversation.switch.list')}>
          {!researchers.length && <li className="cv-switch__empty">{t('conversation.switch.none', { id: meId })}</li>}
          {researchers.map((r) => {
            const machine = typeof r.preferences?.machine === 'string' ? r.preferences.machine : nodes.find((n) => n.local)?.hostname;
            return (
              <li key={r.id}>
                <button type="button" role="option" aria-selected={r.id === meId} data-demo-id={`researcher-${r.id}`}
                  className={`cv-switch__item ${r.id === meId ? 'is-me' : ''}`} onClick={() => pick(r.id)}>
                  <Avatar name={r.displayName} size={28} />
                  <span className="cv-switch__who">
                    <span>{r.displayName}{r.role && <span className="muted"> · {r.role}</span>}</span>
                    <span className="muted cv-small">{machine ? machine + ' · ' : ''}{r.id === meId ? t('conversation.switch.thisScreen') : ago(r.lastSeenAt)}</span>
                  </span>
                </button>
              </li>
            );
          })}
        </ul>
      )}
    </div>
  );
}
