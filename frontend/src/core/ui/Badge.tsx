// Badge chips and the StatusDot (idle / running pulse / failed / halted).
import type { ReactNode } from 'react';
import { useT } from '../i18n';

export type Status = 'idle' | 'running' | 'failed' | 'halted' | 'ok' | 'warn';

/** Node/entity kinds with a design colour (--kind-<kind>, --kind-<kind>-soft). */
export type Kind = 'master' | 'agent' | 'tool' | 'device' | 'software' | 'memory' | 'person' | 'machine' | 'external';

/** Small chip; `tone` for semantic states, `kind` for a soft kind-coloured fill. */
export function Badge({ tone = 'default', kind, children }: { tone?: 'default' | 'warn' | 'alert' | 'ok' | 'solid'; kind?: Kind; children: ReactNode }) {
  return <span className={`ui-badge ui-badge--${kind ? 'kind' : tone}`} data-kind={kind}>{children}</span>;
}

/** Status dot; running pulses, failed/halted use --alert. */
export function StatusDot({ status, label }: { status: Status; label?: string }) {
  const t = useT();
  const led = status === 'failed' ? 'alert' : status;
  return <span className="sl-led" data-state={led} role="img" aria-label={label ?? t(`common.dot.${status}`)} />;
}

/** Keyboard key hint. */
export function Kbd({ children }: { children: ReactNode }) {
  return <kbd className="ui-kbd">{children}</kbd>;
}
