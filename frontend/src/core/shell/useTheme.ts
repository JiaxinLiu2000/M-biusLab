// Applies the theme name to <html> and backend token overrides (/api/ui/theme) as CSS variables.
import { useEffect, useState } from 'react';
import { useMobius, api } from '../data';
import type { ThemeContent, UiDoc } from '../data';

const ALLOWED = /^--(surface(-2|-3)?|ink(-2)?|muted|line(-strong)?|accent|warn|alert|ok|radius-(chip|control|drawer)|space-[1-8]|fs-(11|12|13|15|20|28)|dur-(fast|base|slow))$/;
const SAFE_VALUE = /^[#a-zA-Z0-9 ().,%/-]{1,64}$/;

/** Writes allowed token overrides for the active theme onto the root element, skipping values equal to `base`. */
function applyTokens(content: ThemeContent | undefined, theme: 'paper' | 'ink', base?: ThemeContent) {
  const root = document.documentElement;
  [...root.style].filter((p) => p.startsWith('--')).forEach((p) => root.style.removeProperty(p));
  const tokens = content?.[theme] ?? {};
  const defaults = (base?.[theme] ?? {}) as Record<string, unknown>;
  for (const [k, v] of Object.entries(tokens)) {
    const name = k.startsWith('--') ? k : '--' + k;
    if (base && defaults[name] === v) continue;
    if (ALLOWED.test(name) && SAFE_VALUE.test(String(v))) root.style.setProperty(name, String(v));
  }
}

/** Keeps document theme in sync; supports /__preview__/theme/<id> proposals. */
export function useTheme() {
  const theme = useMobius((s) => s.ui.theme);
  const doc = useMobius((s) => s.theme);
  const design = useMobius((s) => s.ui.design);
  // Built-in backend defaults (version 0); null = unavailable (older backend), undefined = loading.
  const [defaults, setDefaults] = useState<ThemeContent | null | undefined>(undefined);
  useEffect(() => {
    api<UiDoc<ThemeContent>>('/ui/theme/defaults').then((d) => setDefaults(d.content)).catch(() => setDefaults(null));
  }, []);
  useEffect(() => {
    document.documentElement.dataset.theme = theme;
    document.documentElement.dataset.design = design;
    // Stored theme documents are full merges over the achromatic defaults (the mono palette). mono takes them whole;
    // other presets get only the tokens that differ from the defaults (validated for contrast by ThemeValidator).
    if (design === 'mono') applyTokens(doc?.content, theme);
    else applyTokens(defaults ? doc?.content : undefined, theme, defaults ?? undefined);
  }, [theme, doc, design, defaults]);
  useEffect(() => {
    const id = (window as unknown as { __MOBIUS_THEME_PREVIEW__?: string }).__MOBIUS_THEME_PREVIEW__;
    if (!id) return;
    api<UiDoc<ThemeContent>>('/ui/theme/proposals/' + encodeURIComponent(id)).then((d) => useMobius.setState({ theme: d })).catch(() => {});
  }, []);
  // Live theme/layout changes arrive as STATE_CHANGE sourceId "uitheme".
  const last = useMobius((s) => s.monitorEvents[s.monitorEvents.length - 1]);
  useEffect(() => {
    if (last?.type !== 'STATE_CHANGE' || last.sourceId !== 'uitheme') return;
    if (last.targetId === 'ui/theme') api<UiDoc<ThemeContent>>('/ui/theme').then((d) => useMobius.setState({ theme: d })).catch(() => {});
    if (last.targetId === 'ui/layout') api('/ui/layout').then((d) => useMobius.setState({ layout: d as never })).catch(() => {});
  }, [last]);
}
