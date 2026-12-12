// Dense data table with hairline rows.
import type { ReactNode } from 'react';
import { useT } from '../i18n';

export interface Column<T> { key: string; label: string; render: (row: T) => ReactNode; mono?: boolean; align?: 'left' | 'right' }

/** Table of rows; onRow makes rows clickable. */
export function Table<T>({ columns, rows, rowKey, onRow, empty }: {
  columns: Column<T>[]; rows: T[]; rowKey: (r: T) => string; onRow?: (r: T) => void; empty?: string;
}) {
  const t = useT();
  if (!rows.length) return <EmptyState text={empty ?? t('common.empty')} />;
  return (
    <table className="ui-table">
      <thead><tr>{columns.map((c) => <th key={c.key} style={{ textAlign: c.align }}>{c.label}</th>)}</tr></thead>
      <tbody>
        {rows.map((r) => (
          <tr key={rowKey(r)} onClick={onRow ? () => onRow(r) : undefined} tabIndex={onRow ? 0 : undefined}
            onKeyDown={onRow ? (e) => e.key === 'Enter' && onRow(r) : undefined} className={onRow ? 'is-clickable' : ''}>
            {columns.map((c) => <td key={c.key} className={c.mono ? 'mono' : ''} style={{ textAlign: c.align }}>{c.render(r)}</td>)}
          </tr>
        ))}
      </tbody>
    </table>
  );
}

/** One plain sentence for empty/error states. */
export function EmptyState({ text, tone = 'default', action }: { text: string; tone?: 'default' | 'alert'; action?: ReactNode }) {
  return <div className={`ui-empty ui-empty--${tone}`} role={tone === 'alert' ? 'alert' : undefined}><p>{text}</p>{action}</div>;
}

/** Thin rotating ring for loading states. */
export function Spinner({ size = 16, label }: { size?: number; label?: string }) {
  const t = useT();
  return (
    <svg className="ui-spinner" width={size} height={size} viewBox="0 0 24 24" role="status" aria-label={label ?? t('common.loading')}>
      <circle cx="12" cy="12" r="9" fill="none" stroke="currentColor" strokeOpacity="0.2" strokeWidth="1.5" />
      <path d="M12 3a9 9 0 0 1 9 9" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" />
    </svg>
  );
}
