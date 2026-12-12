// Accessible tab list (arrow keys move between tabs).
import type { KeyboardEvent } from 'react';

/** Tabs header; the caller renders the active body. */
export function Tabs({ tabs, value, onChange, label }: {
  tabs: { id: string; label: string }[]; value: string; onChange: (id: string) => void; label: string;
}) {
  const onKey = (e: KeyboardEvent) => {
    const i = tabs.findIndex((t) => t.id === value);
    if (e.key === 'ArrowRight') onChange(tabs[(i + 1) % tabs.length].id);
    if (e.key === 'ArrowLeft') onChange(tabs[(i - 1 + tabs.length) % tabs.length].id);
  };
  return (
    <div role="tablist" aria-label={label} className="ui-tabs" onKeyDown={onKey}>
      {tabs.map((t) => (
        <button key={t.id} role="tab" type="button" aria-selected={t.id === value} tabIndex={t.id === value ? 0 : -1}
          className={`ui-tab ${t.id === value ? 'is-active' : ''}`} onClick={() => onChange(t.id)}>
          {t.label}
        </button>
      ))}
    </div>
  );
}
