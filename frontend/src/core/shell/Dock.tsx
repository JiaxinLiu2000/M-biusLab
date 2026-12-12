// Right dock: stacks the open registered panels; each is a collapsible Panel with a close button.
import { useMobius } from '../data';
import { IconButton, Panel } from '../ui';
import { useT } from '../i18n';
import { useRegistry } from './registry';

/** Renders open panels in registry order; hidden when none are open. Panel titles are i18n keys (plain text falls through). */
export function Dock() {
  const open = useMobius((s) => s.ui.openPanels);
  const width = useMobius((s) => s.layout?.content.dockWidth);
  const { panels } = useRegistry();
  const t = useT();
  const shown = panels.filter((p) => open.includes(p.id));
  if (!shown.length) return null;
  return (
    <aside className="shell-dock" aria-label={t('shell.panels')} style={width ? { width } : undefined}>
      {shown.map((p) => (
        <Panel key={p.id} id={p.id} title={t(p.title)} icon={p.icon}
          actions={<IconButton icon="close" label={t('shell.panel.close', { title: t(p.title) })} onClick={() => useMobius.getState().closePanel(p.id)} />}>
          {p.render()}
        </Panel>
      ))}
    </aside>
  );
}
