// Local hairline glyphs for UI controls (24x24, 1.25 stroke, round caps), same style as backend presets.
import type { ReactElement } from 'react';

/** Path data for each built-in glyph. */
export const GLYPHS: Record<string, ReactElement> = {
  canvas: <><rect x="3.5" y="3.5" width="7" height="7" rx="1.5" /><rect x="13.5" y="13.5" width="7" height="7" rx="1.5" /><path d="M10.5 7h3.5a3 3 0 0 1 3 3v3.5" /></>,
  knowledge: <><circle cx="6" cy="7" r="2.5" /><circle cx="18" cy="6" r="2.5" /><circle cx="12" cy="17" r="2.5" /><path d="M8.3 8.2l2.6 6.6M15.8 7.4l-2.7 7.3M8.5 6.8h7" /></>,
  evolution: <><path d="M12 21V11M12 11c0-4 -4-5-6-7M12 11c0-4 4-5 6-7M12 15c2 0 4-1 5-3" /></>,
  insights: <><path d="M4 20V10M10 20V4M16 20v-7M21 20H3" /></>,
  devices: <><rect x="3.5" y="5" width="17" height="11" rx="1.5" /><path d="M9 20h6M12 16v4" /></>,
  workspace: <><path d="M3.5 7.5a2 2 0 0 1 2-2h4l2 2h7a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2h-13a2 2 0 0 1-2-2z" /></>,
  settings: <><circle cx="12" cy="12" r="3" /><path d="M12 3v3M12 18v3M3 12h3M18 12h3M5.6 5.6l2.1 2.1M16.3 16.3l2.1 2.1M5.6 18.4l2.1-2.1M16.3 7.7l2.1-2.1" /></>,
  chat: <><path d="M4.5 6.5a2 2 0 0 1 2-2h11a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H10l-4 3.5v-3.5h0.5a2 2 0 0 1-2-2z" /></>,
  tasks: <><path d="M9 6.5h11M9 12h11M9 17.5h11" /><path d="M4 6.5l1 1 2-2M4 12l1 1 2-2M4 17.5l1 1 2-2" /></>,
  decisions: <><path d="M12 3v6M12 9l-6 6M12 9l6 6" /><circle cx="6" cy="17.5" r="2.5" /><circle cx="18" cy="17.5" r="2.5" /></>,
  activity: <><path d="M3 12h4l2.5-6 5 12 2.5-6h4" /></>,
  inspector: <><circle cx="10.5" cy="10.5" r="6" /><path d="M15 15l5.5 5.5" /></>,
  safety: <><path d="M12 3l7.5 3v5.5c0 4.5-3.2 8-7.5 9.5-4.3-1.5-7.5-5-7.5-9.5V6z" /><path d="M9 12l2 2 4-4" /></>,
  search: <><circle cx="11" cy="11" r="6.5" /><path d="M16 16l4.5 4.5" /></>,
  sun: <><circle cx="12" cy="12" r="4" /><path d="M12 2.5v2M12 19.5v2M2.5 12h2M19.5 12h2M5.3 5.3l1.4 1.4M17.3 17.3l1.4 1.4M5.3 18.7l1.4-1.4M17.3 6.7l1.4-1.4" /></>,
  moon: <><path d="M19.5 14.5A8 8 0 0 1 9.5 4.5a8 8 0 1 0 10 10z" /></>,
  close: <><path d="M6 6l12 12M18 6L6 18" /></>,
  chevron: <><path d="M9 6l6 6-6 6" /></>,
  plus: <><path d="M12 5v14M5 12h14" /></>,
  play: <><path d="M7 5l12 7-12 7z" /></>,
  pause: <><path d="M8 5v14M16 5v14" /></>,
  user: <><circle cx="12" cy="8.5" r="3.5" /><path d="M5 20c1-4 3.8-6 7-6s6 2 7 6" /></>,
  agent: <><rect x="5" y="7" width="14" height="11" rx="3" /><path d="M12 3.5V7M9.5 12h.01M14.5 12h.01" /></>,
  alert: <><path d="M12 4l9 16H3z" /><path d="M12 10v4M12 17h.01" /></>,
  rocket: <><path d="M12 3c3 2 5 5.5 5 9.5L15 16H9l-2-3.5C7 8.5 9 5 12 3z" /><circle cx="12" cy="10" r="1.8" /><path d="M9.5 16l-1.5 4M14.5 16l1.5 4" /></>,
  link: <><path d="M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1" /></>,
  dot: <><circle cx="12" cy="12" r="3" /></>,
};

/** Renders a local glyph by name inside an outlined 24x24 SVG. */
export function Glyph({ name, size = 18, title }: { name: string; size?: number; title?: string }) {
  return (
    <svg width={size} height={size} viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth={1.25}
      strokeLinecap="round" strokeLinejoin="round" role={title ? 'img' : undefined} aria-hidden={title ? undefined : true}
      aria-label={title}>
      {GLYPHS[name] ?? GLYPHS.dot}
    </svg>
  );
}
