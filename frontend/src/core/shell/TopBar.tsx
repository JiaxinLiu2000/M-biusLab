// Top bar: project switcher, global search, researcher chip, connection status, theme toggle.
import { useMobius, selectCurrentProject, selectMe } from '../data';
import { Glyph, IconButton, StatusDot, Kbd, DesignPicker } from '../ui';
import { useRegistry } from './registry';
import { useT, LanguageToggle } from '../i18n';
import { useEffect, useRef } from 'react';

/** Connection state shown as a dot plus a word. */
function Connection() {
  const c = useMobius((s) => s.connection);
  const t = useT();
  const status = c === 'live' ? 'ok' : c === 'demo' ? 'running' : c === 'connecting' ? 'warn' : 'failed';
  const text = t(`shell.conn.${c}`);
  return <span className="shell-conn" aria-live="polite"><StatusDot status={status} label={text} />{text}</span>;
}

/** Top application bar. */
export function TopBar() {
  const projects = useMobius((s) => s.projects);
  const project = useMobius(selectCurrentProject);
  const me = useMobius(selectMe);
  const meId = useMobius((s) => s.meId);
  const researchers = useMobius((s) => s.researchers);
  const theme = useMobius((s) => s.ui.theme);
  const q = useMobius((s) => s.ui.searchQuery);
  const { slot } = useRegistry();
  const t = useT();
  const searchRef = useRef<HTMLInputElement>(null);
  useEffect(() => {
    const k = (e: KeyboardEvent) => {
      if (e.key === '/' && document.activeElement?.tagName !== 'INPUT' && document.activeElement?.tagName !== 'TEXTAREA') {
        e.preventDefault();
        searchRef.current?.focus();
      }
    };
    window.addEventListener('keydown', k);
    return () => window.removeEventListener('keydown', k);
  }, []);
  const s = useMobius.getState;
  const name = me?.displayName ?? meId;
  return (
    <header className="shell-top">
      <div className="shell-brand"><Glyph name="knowledge" size={18} /><span className="shell-brand__words"><span className="shell-brand__name">Möbius Lab</span><span className="shell-brand__sub">{t('shell.brand.sub')}</span></span></div>
      <label className="shell-select">
        <span className="sr-only">{t('shell.project')}</span>
        <select value={project?.id ?? ''} onChange={(e) => void s().reload(e.target.value)} disabled={!projects.length}>
          {!projects.length && <option value="">{t('shell.project.none')}</option>}
          {projects.map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
        </select>
        {project && <span className="shell-phase">{project.phase.toLowerCase().replace('_', ' ')}</span>}
      </label>
      <div className="shell-search">
        <Glyph name="search" size={15} />
        <input ref={searchRef} type="search" placeholder={t('shell.search.placeholder')} aria-label={t('shell.search.label')} value={q}
          onChange={(e) => s().setUi({ searchQuery: e.target.value })} />
        <Kbd>/</Kbd>
      </div>
      <div className="shell-top__right">
        {slot('topbar-extra').map((r, i) => <span key={i}>{r()}</span>)}
        <DesignPicker />
        <LanguageToggle />
        <Connection />
        <label className="shell-who" title={t('shell.researcher.title')}>
          <span className="shell-avatar" aria-hidden="true">{name.slice(0, 1).toUpperCase()}</span>
          <span className="sr-only">{t('shell.researcher')}</span>
          <select value={meId} onChange={(e) => s().setResearcher(e.target.value)}>
            {!researchers.some((r) => r.id === meId) && <option value={meId}>{name}</option>}
            {researchers.map((r) => <option key={r.id} value={r.id}>{r.displayName}</option>)}
          </select>
        </label>
        <IconButton icon={theme === 'paper' ? 'moon' : 'sun'} label={theme === 'paper' ? t('shell.theme.dark') : t('shell.theme.light')}
          onClick={() => s().setTheme(theme === 'paper' ? 'ink' : 'paper')} />
      </div>
    </header>
  );
}
