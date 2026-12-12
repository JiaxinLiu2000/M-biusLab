// Sparkline (SVG polyline) and BarList (labelled horizontal bars).
import { useT } from '../i18n';

/** Tiny line chart of a numeric series. */
export function Sparkline({ values, width = 96, height = 24, label }: { values: number[]; width?: number; height?: number; label?: string }) {
  const t = useT();
  if (values.length < 2) return <svg width={width} height={height} aria-label={label} role="img" />;
  const min = Math.min(...values);
  const span = Math.max(...values) - min || 1;
  const pts = values.map((v, i) => `${((i / (values.length - 1)) * (width - 2) + 1).toFixed(1)},${(height - 1 - ((v - min) / span) * (height - 2)).toFixed(1)}`);
  const last = pts[pts.length - 1].split(',');
  return (
    <svg width={width} height={height} role="img" aria-label={label ?? t('common.trend')} className="ui-spark">
      <polyline points={pts.join(' ')} fill="none" stroke="currentColor" strokeWidth={1.25} strokeLinecap="round" strokeLinejoin="round" />
      <circle cx={last[0]} cy={last[1]} r={1.8} fill="currentColor" />
    </svg>
  );
}

/** Horizontal bar list with values in mono. */
export function BarList({ items, format = (v) => String(v) }: { items: { label: string; value: number }[]; format?: (v: number) => string }) {
  const max = Math.max(1, ...items.map((i) => i.value));
  return (
    <ul className="ui-barlist">
      {items.map((i) => (
        <li key={i.label}>
          <span className="ui-barlist__label">{i.label}</span>
          <span className="ui-barlist__track"><span className="ui-barlist__bar" style={{ transform: `scaleX(${i.value / max})` }} /></span>
          <span className="ui-barlist__val mono">{format(i.value)}</span>
        </li>
      ))}
    </ul>
  );
}
