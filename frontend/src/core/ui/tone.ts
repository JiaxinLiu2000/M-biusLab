// Functional colour per area: maps route/panel icon keys to a design token so every area reads at a glance.
import type { CSSProperties } from 'react';

/** Token (without `--`) that tints an area keyed by its icon or id; unknown keys fall back to the accent. */
export const AREA_TONE: Record<string, string> = {
  canvas: 'kind-agent',
  knowledge: 'kind-memory',
  evolution: 'cat-3',
  insights: 'cat-1',
  devices: 'kind-device',
  workspace: 'kind-software',
  settings: 'muted',
  agent: 'kind-agent',
  chat: 'kind-agent',
  tasks: 'kind-tool',
  decisions: 'kind-master',
  activity: 'flow',
  inspector: 'kind-software',
};

/** Inline style exposing `--tone` / `--tone-soft` for an area key (consumed by `.has-tone` CSS). */
export function toneStyle(key: string): CSSProperties {
  const t = AREA_TONE[key] ?? 'accent';
  return { '--tone': `var(--${t})`, '--tone-soft': `color-mix(in srgb, var(--${t}) 14%, transparent)` } as CSSProperties;
}
