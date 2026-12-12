// Animated icon presets: bundled copies (core/icons/presets) first, then /api/visual/icons/{id}.svg; inlined so they inherit currentColor.
import { useEffect, useState } from 'react';
import { GLYPHS, Glyph } from './icons';

const BUNDLED = Object.fromEntries(
  Object.entries(import.meta.glob('../icons/presets/*.svg', { query: '?raw', import: 'default', eager: true }) as Record<string, string>)
    .map(([path, svg]) => [path.slice(path.lastIndexOf('/') + 1, -4), svg]),
);

const cache = new Map<string, Promise<string | null>>();

/** Bundled preset SVG source for an id (accepts `preset-<name>` or `<name>`), or null. */
export function bundledIcon(id: string): string | null {
  return BUNDLED[id] ?? BUNDLED[id.replace(/^preset-/, '')] ?? null;
}

/** Fetches a backend preset SVG once per id; resolves null on any failure. */
function loadIcon(id: string): Promise<string | null> {
  let p = cache.get(id);
  if (!p) {
    p = fetch('/api/visual/icons/' + encodeURIComponent(id) + '.svg')
      .then((r) => (r.ok && (r.headers.get('content-type') ?? '').includes('svg') ? r.text() : null))
      .then((t) => (t && /^\s*(<\?xml[^>]*>\s*)?<svg[\s>]/.test(t) && !/<script|\son\w+=/i.test(t) ? t : null))
      .catch(() => null);
    cache.set(id, p);
  }
  return p;
}

/** Icon by id: local glyph, bundled preset, else backend preset; inline SVG tinted by CSS `color`. */
export function SvgIcon({ id, size = 18, title }: { id: string; size?: number; title?: string }) {
  const local = id in GLYPHS;
  const bundled = local ? null : bundledIcon(id);
  const [src, setSrc] = useState<string | null>(null);
  useEffect(() => {
    if (local || bundled) return;
    let alive = true;
    loadIcon(id).then((svg) => { if (alive && svg) setSrc(svg); });
    return () => { alive = false; };
  }, [id, local, bundled]);
  const svg = bundled ?? src;
  if (local || !svg) return <Glyph name={local ? id : 'dot'} size={size} title={title} />;
  return (
    <span className="ui-svgicon" role={title ? 'img' : undefined} aria-label={title} aria-hidden={title ? undefined : true}
      style={{ width: size, height: size }} dangerouslySetInnerHTML={{ __html: svg }} />
  );
}
