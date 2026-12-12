// Caution-tape band (black/white stripes, --alert edge) for project halts and major warnings.
import type { ReactNode } from 'react';

/** Horizontal alert band; level warn uses --warn, halt uses --alert. */
export function CautionTape({ level = 'halt', children }: { level?: 'warn' | 'halt'; children?: ReactNode }) {
  return (
    <div className={`ui-tape ui-tape--${level}`} role="alert">
      <span className="ui-tape__stripes" aria-hidden="true" />
      {children && <span className="ui-tape__text">{children}</span>}
      <span className="ui-tape__stripes" aria-hidden="true" />
    </div>
  );
}
