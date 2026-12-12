// Hover/focus tooltip bound to its child via aria-describedby.
import { useId, useState, type ReactNode } from 'react';

/** Wraps a control and shows a short text label above it. */
export function Tooltip({ text, children }: { text: string; children: ReactNode }) {
  const id = useId();
  const [show, setShow] = useState(false);
  return (
    <span className="ui-tip-anchor" aria-describedby={id} onMouseEnter={() => setShow(true)} onMouseLeave={() => setShow(false)}
      onFocus={() => setShow(true)} onBlur={() => setShow(false)}>
      {children}
      <span role="tooltip" id={id} className={`ui-tip ${show ? 'is-on' : ''}`}>{text}</span>
    </span>
  );
}
