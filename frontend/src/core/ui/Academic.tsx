// Research-instrument primitives: auto-numbered journal figures and number+unit measures.
import { createContext, useContext, useRef, type ReactNode } from 'react';
import { useT } from '../i18n';

type Counter = { next: () => number };
const FigureCounterCtx = createContext<Counter | null>(null);

/** Per-page figure numbering scope; wrap a page so <Figure> without `n` numbers 1, 2, 3… */
export function FigureCounter({ children }: { children: ReactNode }) {
  const i = useRef(0);
  i.current = 0;
  return <FigureCounterCtx.Provider value={{ next: () => ++i.current }}>{children}</FigureCounterCtx.Provider>;
}

/** Journal figure: content plus serif-italic caption "Fig. n — caption". */
export function Figure({ n, title, caption, children, className }: { n?: number; title?: ReactNode; caption?: ReactNode; children: ReactNode; className?: string }) {
  const t = useT();
  const ctx = useContext(FigureCounterCtx);
  const auto = useRef<number | null>(null);
  if (n == null && auto.current == null && ctx) auto.current = ctx.next();
  const num = n ?? auto.current;
  return (
    <figure className={`sl-figure${className ? ` ${className}` : ''}`}>
      {title && <div className="sl-figure__title sl-serif">{title}</div>}
      {children}
      {(caption || num != null) && (
        <figcaption className="sl-caption">
          {num != null && <span className="sl-caption__n">{t('common.figure', { n: num })}</span>}
          {num != null && caption && ' — '}
          {caption}
        </figcaption>
      )}
    </figure>
  );
}

/** Mono tabular number with a muted unit suffix. */
export function Measure({ value, unit, decimals }: { value: number | null | undefined; unit?: string; decimals?: number }) {
  const v = value == null || Number.isNaN(value) ? '—' : decimals != null ? value.toFixed(decimals) : String(value);
  return <span className="sl-num">{v}{unit && <span className="sl-unit">{unit}</span>}</span>;
}
