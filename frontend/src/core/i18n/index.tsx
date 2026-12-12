// Bilingual UI (Chinese / English): one flat key space, namespace files under ./messages.
// Language lives outside React state so non-component code can read it; components subscribe with useLang/useT.
import { useSyncExternalStore } from 'react';
import { dictionaries } from './messages';

/** Supported interface languages. */
export type Lang = 'zh' | 'en';

const KEY = 'mobius.lang';
const subs = new Set<() => void>();

function initial(): Lang {
  const saved = typeof localStorage === 'undefined' ? null : localStorage.getItem(KEY);
  if (saved === 'zh' || saved === 'en') return saved;
  const nav = typeof navigator === 'undefined' ? '' : navigator.language;
  return nav.toLowerCase().startsWith('zh') ? 'zh' : 'en';
}

let lang: Lang = initial();
if (typeof document !== 'undefined') document.documentElement.lang = lang === 'zh' ? 'zh-CN' : 'en';

/** Current interface language (readable outside React). */
export function getLang(): Lang {
  return lang;
}

/** Switches the interface language and remembers the choice. */
export function setLang(next: Lang) {
  if (next === lang) return;
  lang = next;
  if (typeof localStorage !== 'undefined') localStorage.setItem(KEY, next);
  if (typeof document !== 'undefined') document.documentElement.lang = next === 'zh' ? 'zh-CN' : 'en';
  subs.forEach((s) => s());
}

function subscribe(fn: () => void) {
  subs.add(fn);
  return () => void subs.delete(fn);
}

/** Current language, re-rendering the component when it changes. */
export function useLang(): Lang {
  return useSyncExternalStore(subscribe, getLang, getLang);
}

/**
 * Translates one key. Unknown keys fall back to English and then to the key itself, so a missing
 * translation shows the key in development instead of an empty label.
 * Placeholders are written {name} and filled from {@code vars}.
 */
export function translate(key: string, vars?: Record<string, string | number>, at: Lang = lang): string {
  const text = dictionaries[at][key] ?? dictionaries.en[key] ?? key;
  if (!vars) return text;
  return text.replace(/\{(\w+)\}/g, (m, name: string) => (name in vars ? String(vars[name]) : m));
}

/** Translation function bound to the current language. */
export function useT() {
  const at = useLang();
  return (key: string, vars?: Record<string, string | number>) => translate(key, vars, at);
}

/** Top-bar language switch: shows the language you would switch to. */
export function LanguageToggle() {
  const at = useLang();
  const label = translate('shell.lang.toggle', undefined, at);
  return (
    <button type="button" className="ui-iconbtn shell-lang" aria-label={label} title={label}
      onClick={() => setLang(at === 'zh' ? 'en' : 'zh')}>{at === 'zh' ? 'EN' : '中'}</button>
  );
}
