// Side drawer with backdrop; Escape closes.
import { useEffect, type ReactNode } from 'react';
import { IconButton } from './Button';
import { useT } from '../i18n';

/** Modal drawer sliding from the right (or left). */
export function Drawer({ open, title, onClose, side = 'right', width = 480, children }: {
  open: boolean; title: string; onClose: () => void; side?: 'left' | 'right'; width?: number; children: ReactNode;
}) {
  const t = useT();
  useEffect(() => {
    if (!open) return;
    const k = (e: KeyboardEvent) => e.key === 'Escape' && onClose();
    window.addEventListener('keydown', k);
    return () => window.removeEventListener('keydown', k);
  }, [open, onClose]);
  if (!open) return null;
  return (
    <div className="ui-drawer-root">
      <div className="ui-drawer-backdrop" onClick={onClose} />
      <aside role="dialog" aria-modal="true" aria-label={title} className={`ui-drawer ui-drawer--${side}`} style={{ width }}>
        <header className="ui-drawer__head">
          <h2>{title}</h2>
          <IconButton icon="close" label={t('common.close')} onClick={onClose} />
        </header>
        <div className="ui-drawer__body">{children}</div>
      </aside>
    </div>
  );
}
