// Shared helpers for the insights pages: data fetching (live API or demo mock), cards, stats, formatters.
import { useEffect, useState, type ReactNode } from 'react';
import { apiOr } from '../../core/data/http';
import { source, useMobius } from '../../core/data/store';
import { Glyph, Sparkline } from '../../core/ui';
import { translate, useLang, useT } from '../../core/i18n';

/** Domain → icon glyph and tint token, so each section's function reads at a glance. */
const DOMAINS: Record<string, [string, string]> = {
  usage: ['insights', 'var(--cat-1)'], endpoint: ['link', 'var(--kind-external)'], tool: ['canvas', 'var(--kind-tool)'],
  agent: ['agent', 'var(--kind-agent)'], safety: ['safety', 'var(--alert)'], verdict: ['safety', 'var(--alert)'], evolution: ['evolution', 'var(--cat-3)'],
  network: ['link', 'var(--kind-external)'], internet: ['link', 'var(--kind-external)'], flow: ['activity', 'var(--flow)'], knowledge: ['knowledge', 'var(--kind-memory)'],
  skill: ['knowledge', 'var(--kind-memory)'], growth: ['evolution', 'var(--kind-memory)'], graph: ['knowledge', 'var(--kind-memory)'],
  device: ['devices', 'var(--kind-device)'], access: ['devices', 'var(--kind-device)'], register: ['plus', 'var(--kind-device)'], cluster: ['devices', 'var(--kind-machine)'], machine: ['devices', 'var(--kind-machine)'],
  file: ['workspace', 'var(--kind-memory)'], workspace: ['workspace', 'var(--kind-memory)'], lock: ['workspace', 'var(--warn)'], sandbox: ['rocket', 'var(--kind-software)'],
  theme: ['sun', 'var(--accent)'], appearance: ['sun', 'var(--accent)'], extension: ['plus', 'var(--kind-software)'], researcher: ['user', 'var(--kind-person)'],
  backend: ['settings', 'var(--kind-external)'], health: ['activity', 'var(--ok)'], setting: ['settings', 'var(--accent)'], insight: ['insights', 'var(--accent)'],
};

/** Resolves the icon/tint for a section title (first matching keyword). */
export function domainOf(title: string): [string, string] {
  const t = title.toLowerCase();
  for (const k of Object.keys(DOMAINS)) if (t.includes(k)) return DOMAINS[k];
  return ['dot', 'var(--accent)'];
}

/** Display label for a backend enum value (translated when known, otherwise the lower-cased raw value). */
export function enumLabel(v: string): string {
  const k = 'insights.enum.' + v.toLowerCase().replace(/[\s-]+/g, '_');
  const r = translate(k);
  return r === k ? v.toLowerCase().replace(/_/g, ' ') : r;
}

/** Small rounded tile holding a glyph tinted by its domain colour. */
export function IconTile({ icon, tint, size = 24 }: { icon: string; tint: string; size?: number }) {
  return <span className="ins-tile" style={{ width: size, height: size, ['--tile' as string]: tint }} aria-hidden="true"><Glyph name={icon} size={Math.round(size * 0.62)} /></span>;
}

/** KPI strip: label, big number and a micro-chart tinted by series colour. */
export function KpiStrip({ items }: { items: { label: string; value: ReactNode; series?: number[]; tint: string; sub?: ReactNode }[] }) {
  return (
    <div className="ins-kpis" data-demo-id="insights-kpis">
      {items.map((k) => (
        <div key={k.label} className="ins-kpi" style={{ ['--tile' as string]: k.tint }}>
          <span className="ins-kpi__label">{k.label}</span>
          <span className="ins-kpi__value mono">{k.value}</span>
          {k.series && k.series.length > 1 ? <span className="ins-kpi__chart"><Sparkline values={k.series} width={120} height={28} label={k.label} /></span> : k.sub && <span className="ins-kpi__sub">{k.sub}</span>}
        </div>
      ))}
    </div>
  );
}

/** True when the active source is the in-memory demo world. */
export const isDemo = () => source.kind === 'demo';

/** Fetches `path` in live mode (fallback on error) or returns `demo()` in demo mode; refetches when deps change. */
export function useApi<T>(path: string | null, fallback: T, demo: () => T, deps: unknown[] = []): [T, boolean, () => void] {
  const [data, setData] = useState<T>(fallback);
  const [loading, setLoading] = useState(true);
  const [tick, setTick] = useState(0);
  useEffect(() => {
    let alive = true;
    if (isDemo()) { setData(demo()); setLoading(false); return; }
    if (!path) { setData(fallback); setLoading(false); return; }
    setLoading(true);
    void apiOr<T>(path, fallback).then((d) => { if (alive) { setData(d); setLoading(false); } });
    return () => { alive = false; };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [path, tick, ...deps]);
  return [data, loading, () => setTick((t) => t + 1)];
}

/** Current project id (or null). */
export const useProjectId = () => useMobius((s) => s.currentProjectId);

/** Report section: numbered small-caps head (CSS counter), body, and a serif "Fig. n —" caption from `note`; `title` is a message key. */
export function Card({ title, demoId, actions, children, span = 1, note }: {
  title: string; demoId?: string; actions?: ReactNode; children: ReactNode; span?: 1 | 2 | 3; note?: string;
}) {
  const t = useT();
  const [icon, tint] = domainOf(translate(title, undefined, 'en'));
  return (
    <section className={`ins-card ins-span-${span}`} data-demo-id={demoId}>
      <header className="ins-card__head">
        <IconTile icon={icon} tint={tint} />
        <h2>{t(title)}</h2>
        {actions && <div className="ins-card__actions">{actions}</div>}
      </header>
      <div className="ins-card__body">{children}</div>
      <p className="ins-card__caption"><span className="ins-card__fig">{t('insights.fig')}</span>{note || t(title)}{t('insights.end')}</p>
    </section>
  );
}

/** Big number with a label. */
export function Stat({ label, value, tone, sub }: { label: string; value: ReactNode; tone?: 'warn' | 'alert' | 'ok'; sub?: ReactNode }) {
  return (
    <div className={`ins-stat ${tone ? 'ins-stat--' + tone : ''}`}>
      <span className="ins-stat__label">{label}</span>
      <span className="ins-stat__value mono">{value}</span>
      {sub && <span className="ins-stat__sub">{sub}</span>}
    </div>
  );
}

/** Report wrapper: small-caps date/run kicker, serif title (`title` is a message key), abstract-style summary. */
export function Page({ title, summary, children, demoId, kpis }: { title: string; summary?: ReactNode; children: ReactNode; demoId?: string; kpis?: ReactNode }) {
  const t = useT();
  const lang = useLang();
  const [icon, tint] = domainOf(translate(title, undefined, 'en'));
  const date = new Date().toLocaleDateString(lang === 'zh' ? 'zh-CN' : 'en-US', { year: 'numeric', month: 'long', day: 'numeric' });
  return (
    <div className="ins-page" data-demo-id={demoId}>
      <header className="ins-page__head">
        <p className="ins-page__kicker">{t('insights.page.kicker', { date, run: useProjectId() ?? t('insights.page.local') })}</p>
        <h1 className="ins-page__title"><IconTile icon={icon} tint={tint} size={36} />{t(title)}</h1>
        {summary && <p className="ins-page__summary">{summary}</p>}
      </header>
      {kpis}
      <div className="ins-grid">{children}</div>
    </div>
  );
}

/** Thin progress meter (0..1) with optional warn threshold tick. */
export function Meter({ value, warnAt, tone }: { value: number; warnAt?: number; tone?: 'warn' | 'alert' }) {
  const v = Math.max(0, Math.min(1, value));
  return (
    <span className={`ins-meter ${tone ? 'ins-meter--' + tone : ''}`} role="meter" aria-valuenow={Math.round(v * 100)} aria-valuemin={0} aria-valuemax={100}>
      <span className="ins-meter__bar" style={{ transform: `scaleX(${v})` }} />
      {warnAt !== undefined && <span className="ins-meter__tick" style={{ left: `${warnAt * 100}%` }} />}
    </span>
  );
}

/** Compact number: 1.2k, 3.4M. */
export function fmtNum(n: number): string {
  if (!Number.isFinite(n)) return '0';
  const a = Math.abs(n);
  if (a >= 1e6) return (n / 1e6).toFixed(1) + 'M';
  if (a >= 1e3) return (n / 1e3).toFixed(1) + 'k';
  return String(Math.round(n));
}
/** Bytes as KB/MB. */
export function fmtBytes(n: number): string {
  if (n >= 1 << 20) return (n / (1 << 20)).toFixed(1) + ' MB';
  if (n >= 1024) return (n / 1024).toFixed(1) + ' KB';
  return n + ' B';
}
/** Dollar amount with cents. */
export const fmtUsd = (n: number) => '$' + n.toFixed(2);
/** Percent with no decimals. */
export const fmtPct = (n: number) => Math.round(n * 100) + '%';
/** Relative age like "12s ago", "4m ago". */
export function fmtAge(iso?: string | null, now = Date.now()): string {
  if (!iso) return translate('insights.age.never');
  const s = Math.max(0, Math.round((now - Date.parse(iso)) / 1000));
  if (s < 60) return translate('insights.age.s', { n: s });
  if (s < 3600) return translate('insights.age.m', { n: Math.round(s / 60) });
  if (s < 86400) return translate('insights.age.h', { n: Math.round(s / 3600) });
  return translate('insights.age.d', { n: Math.round(s / 86400) });
}
/** Short clock time HH:MM:SS. */
export const fmtTime = (iso: string) => new Date(iso).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', second: '2-digit', hour12: false });

/** Re-renders every `ms` (for ages / heartbeats). */
export function useNow(ms = 5000) {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => { const t = setInterval(() => setNow(Date.now()), ms); return () => clearInterval(t); }, [ms]);
  return now;
}

/** Parses a monitor event payload safely. */
export function parsePayload(p?: string | null): Record<string, unknown> {
  if (!p) return {};
  try { const v = JSON.parse(p); return v && typeof v === 'object' ? v : {}; } catch { return {}; }
}

/** Counts values into buckets of `bucketMs` ending now, oldest first. */
export function bucketize<T>(items: T[], ts: (t: T) => string, val: (t: T) => number, buckets = 20, bucketMs = 60_000, now = Date.now()): number[] {
  const out = new Array(buckets).fill(0);
  for (const it of items) {
    const idx = buckets - 1 - Math.floor((now - Date.parse(ts(it))) / bucketMs);
    if (idx >= 0 && idx < buckets) out[idx] += val(it);
  }
  return out;
}
