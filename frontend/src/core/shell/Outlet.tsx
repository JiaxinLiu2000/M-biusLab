// Center outlet: renders the registered route matching the current hash path (longest prefix wins).
import { useMobius } from '../data';
import { EmptyState } from '../ui';
import { useT } from '../i18n';
import { useRegistry } from './registry';

/** Route outlet plus the canvas-overlay slot on the canvas page. */
export function Outlet() {
  const route = useMobius((s) => s.ui.route);
  const { routes, slot } = useRegistry();
  const t = useT();
  const match = routes.filter((r) => route === r.path || route.startsWith(r.path + '/')).sort((a, b) => b.path.length - a.path.length)[0];
  return (
    <main className="shell-main" id="main">
      {match ? match.render() : <EmptyState text={t('shell.notFound')} />}
      {match?.path === '/canvas' && slot('canvas-overlay').map((r, i) => <div key={i} className="shell-overlay-layer">{r()}</div>)}
    </main>
  );
}
