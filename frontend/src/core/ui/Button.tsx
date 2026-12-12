// Button and IconButton: outlined controls with focus rings.
import type { ButtonHTMLAttributes, ReactNode } from 'react';
import { Glyph } from './icons';

type Variant = 'default' | 'primary' | 'ghost' | 'danger';

/** Text button; primary is solid ink, others outlined. */
export function Button({ variant = 'default', className = '', ...rest }: ButtonHTMLAttributes<HTMLButtonElement> & { variant?: Variant }) {
  return <button type="button" className={`ui-btn ui-btn--${variant} ${className}`} {...rest} />;
}

/** Square icon-only button; label is required for accessibility. */
export function IconButton({ icon, label, active, className = '', children, ...rest }:
  ButtonHTMLAttributes<HTMLButtonElement> & { icon: string; label: string; active?: boolean; children?: ReactNode }) {
  return (
    <button type="button" aria-label={label} title={label} aria-pressed={active}
      className={`ui-iconbtn ${active ? 'is-active' : ''} ${className}`} {...rest}>
      <Glyph name={icon} />
      {children}
    </button>
  );
}
