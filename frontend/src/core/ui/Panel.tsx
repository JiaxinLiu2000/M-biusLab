// Collapsible panel that remembers its state in localStorage (mobius.ui.panel.<id>).
import { useState, type ReactNode } from 'react';
import { Glyph } from './icons';
import { toneStyle } from './tone';

/** Reads a remembered boolean UI flag. */
export function readFlag(key: string, fallback: boolean): boolean {
  try {
    const v = localStorage.getItem('mobius.ui.' + key);
    return v === null ? fallback : v === '1';
  } catch {
    return fallback;
  }
}

/** Persists a boolean UI flag. */
export function writeFlag(key: string, value: boolean) {
  try {
    localStorage.setItem('mobius.ui.' + key, value ? '1' : '0');
  } catch {
    /* storage unavailable */
  }
}

/** Panel with header, optional actions and a collapsible body. */
export function Panel({ id, title, icon, actions, defaultOpen = true, open: controlled, onToggle, children }: {
  id: string; title: string; icon?: string; actions?: ReactNode; defaultOpen?: boolean;
  open?: boolean; onToggle?: (open: boolean) => void; children: ReactNode;
}) {
  const [inner, setInner] = useState(() => readFlag('panel.' + id, defaultOpen));
  const open = controlled ?? inner;
  const toggle = () => {
    const next = !open;
    setInner(next);
    writeFlag('panel.' + id, next);
    onToggle?.(next);
  };
  return (
    <section className={`ui-panel has-tone ${open ? 'is-open' : ''}`} aria-labelledby={`panel-${id}-h`} data-panel={id} style={toneStyle(icon ?? id)}>
      <header className="ui-panel__head">
        <button type="button" className="ui-panel__toggle" aria-expanded={open} aria-controls={`panel-${id}-b`} onClick={toggle}>
          <span className="ui-panel__chev"><Glyph name="chevron" size={14} /></span>
          {icon && <span className="ui-tile"><Glyph name={icon} size={14} /></span>}
          <span id={`panel-${id}-h`} className="ui-panel__title">{title}</span>
        </button>
        {actions && <div className="ui-panel__actions">{actions}</div>}
      </header>
      {open && <div id={`panel-${id}-b`} className="ui-panel__body">{children}</div>}
    </section>
  );
}
