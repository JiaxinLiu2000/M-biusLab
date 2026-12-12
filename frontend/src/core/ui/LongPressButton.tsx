// Press-and-hold button with a progress ring; fires onConfirm(holdMillis) when held for holdMs.
import { useEffect, useRef, useState, type ReactNode } from 'react';
import { useT } from '../i18n';

/** Hold-to-confirm control (mouse, touch, Space/Enter). Exposes data-demo-id for scripted presses. */
export function LongPressButton({ holdMs = 1200, onConfirm, children, label, demoId }: {
  holdMs?: number; onConfirm: (holdMillis: number) => void; children: ReactNode; label: string; demoId?: string;
}) {
  const t = useT();
  const [p, setP] = useState(0);
  const start = useRef<number | null>(null);
  const raf = useRef(0);
  const done = useRef(false);

  const tick = () => {
    if (start.current === null) return;
    const held = performance.now() - start.current;
    setP(Math.min(1, held / holdMs));
    if (held >= holdMs && !done.current) {
      done.current = true;
      onConfirm(Math.round(held));
    }
    if (!done.current) raf.current = requestAnimationFrame(tick);
  };
  const down = () => {
    if (start.current !== null) return;
    done.current = false;
    start.current = performance.now();
    raf.current = requestAnimationFrame(tick);
  };
  const up = () => {
    cancelAnimationFrame(raf.current);
    start.current = null;
    setP(0);
  };
  useEffect(() => () => cancelAnimationFrame(raf.current), []);
  const C = 2 * Math.PI * 10;
  return (
    <button type="button" className="ui-hold" aria-label={t('common.holdToConfirm', { label })} data-demo-id={demoId}
      onPointerDown={down} onPointerUp={up} onPointerLeave={up}
      onKeyDown={(e) => (e.key === ' ' || e.key === 'Enter') && !e.repeat && down()} onKeyUp={up}>
      <svg width="24" height="24" viewBox="0 0 24 24" aria-hidden="true">
        <circle cx="12" cy="12" r="10" fill="none" stroke="currentColor" strokeOpacity="0.25" strokeWidth="1.25" />
        <circle cx="12" cy="12" r="10" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round"
          strokeDasharray={C} strokeDashoffset={C * (1 - p)} transform="rotate(-90 12 12)" />
      </svg>
      <span>{children}</span>
    </button>
  );
}
