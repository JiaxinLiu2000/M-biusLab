// Left navigation rail built from registered rail routes plus dock panel toggles.
import { useMobius } from '../data';
import { Glyph, Tooltip, toneStyle } from '../ui';
import { useT } from '../i18n';
import { useRegistry } from './registry';

/** Vertical rail: pages on top, dock panel toggles below. Titles are i18n keys (plain text falls through). */
export function Rail() {
  const route = useMobius((s) => s.ui.route);
  const open = useMobius((s) => s.ui.openPanels);
  const { routes, panels } = useRegistry();
  const t = useT();
  const s = useMobius.getState;
  return (
    <nav className="shell-rail" aria-label={t('shell.nav.main')}>
      <ul>
        {routes.filter((r) => r.rail !== false).map((r) => (
          <li key={r.path}>
            <Tooltip text={t(r.title)}>
              <a href={'#' + r.path} style={toneStyle(r.icon)} className={`has-tone shell-rail__item ${route.startsWith(r.path) ? 'is-active' : ''}`}
                aria-current={route.startsWith(r.path) ? 'page' : undefined} aria-label={t(r.title)}>
                <Glyph name={r.icon} />
              </a>
            </Tooltip>
          </li>
        ))}
      </ul>
      <ul className="shell-rail__panels" aria-label={t('shell.panels')}>
        {panels.map((p) => (
          <li key={p.id}>
            <Tooltip text={t(p.title)}>
              <button type="button" style={toneStyle(p.icon)} className={`has-tone shell-rail__item ${open.includes(p.id) ? 'is-active' : ''}`} aria-pressed={open.includes(p.id)}
                aria-label={t('shell.panel.toggle', { title: t(p.title) })} onClick={() => s().togglePanel(p.id)} data-demo-id={'rail-' + p.id}>
                <Glyph name={p.icon} />
              </button>
            </Tooltip>
          </li>
        ))}
      </ul>
    </nav>
  );
}
