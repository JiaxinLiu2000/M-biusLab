// Design preset picker: swatch chips (accent + two categorical colours over the preset background) with names.
import { useMobius, DESIGN_IDS } from '../data';
import type { DesignId } from '../data';
import { useT } from '../i18n';

/** Radio group of design presets; `compact` shows swatches only (names in tooltips), `full` adds names and moods. */
export function DesignPicker({ variant = 'compact' }: { variant?: 'compact' | 'full' }) {
  const design = useMobius((s) => s.ui.design);
  const t = useT();
  const pick = (id: DesignId) => useMobius.getState().setDesign(id);
  const onKey = (e: React.KeyboardEvent, i: number) => {
    const d = e.key === 'ArrowRight' || e.key === 'ArrowDown' ? 1 : e.key === 'ArrowLeft' || e.key === 'ArrowUp' ? -1 : 0;
    if (!d) return;
    e.preventDefault();
    const next = DESIGN_IDS[(i + d + DESIGN_IDS.length) % DESIGN_IDS.length];
    pick(next);
    (e.currentTarget.parentElement?.querySelector(`[data-id='${next}']`) as HTMLElement | null)?.focus();
  };
  return (
    <div className={`ui-designs ui-designs--${variant}`} role="radiogroup" aria-label={t('shell.design')}>
      {DESIGN_IDS.map((id, i) => (
        <button key={id} type="button" role="radio" aria-checked={design === id} tabIndex={design === id ? 0 : -1} data-id={id}
          className="ui-designs__opt" title={`${t(`shell.design.${id}.name`)} — ${t(`shell.design.${id}.mood`)}`} onClick={() => pick(id)} onKeyDown={(e) => onKey(e, i)}>
          {variant === 'full'
            ? <span className="ui-designs__preview" data-design={id} aria-hidden="true">
                <span className="ui-designs__bar" />
                <span className="ui-designs__chips">{[1, 2, 3, 4, 5, 6].map((n) => <i key={n} style={{ background: `var(--cat-${n})` }} />)}</span>
              </span>
            : <span className="ui-designs__sw" data-design={id} aria-hidden="true"><i /><i /><i /></span>}
          {variant === 'full'
            ? <span className="ui-designs__txt"><b>{t(`shell.design.${id}.name`)}</b><small>{t(`shell.design.${id}.mood`)}</small></span>
            : <span className="ui-designs__name">{t(`shell.design.${id}.short`)}</span>}
        </button>
      ))}
    </div>
  );
}
