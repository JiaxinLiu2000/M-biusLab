// Discovers applied UI extensions (src/extensions/<id>/) and mounts them by manifest slot.
import { lazy, Suspense, type ComponentType } from 'react';
import { registerPanel, registerRoute, registerSlot } from '../shell/registry';
import { EmptyState, Spinner } from '../ui';
import { useT } from '../i18n';

/** Extension manifest (manifest.json). */
export interface ExtensionManifest { id: string; title: string; slot: 'panel' | 'canvas-overlay' | 'page'; description?: string }

const components = import.meta.glob('../../extensions/*/index.tsx') as Record<string, () => Promise<{ default: ComponentType }>>;
const manifests = import.meta.glob('../../extensions/*/manifest.json', { eager: true, import: 'default' }) as Record<string, ExtensionManifest>;

/** Mounts one extension component into the matching slot. */
export function mountExtension(manifest: ExtensionManifest, Comp: ComponentType) {
  const render = () => <Comp />;
  if (manifest.slot === 'page') registerRoute({ path: '/x/' + manifest.id, title: manifest.title, icon: 'dot', order: 900, rail: true, render });
  else if (manifest.slot === 'canvas-overlay') registerSlot('canvas-overlay', render);
  else registerPanel({ id: 'x-' + manifest.id, title: manifest.title, icon: 'dot', order: 900, render });
}

/** Registers every applied extension (lazy-loaded). */
export function registerExtensions() {
  for (const [path, load] of Object.entries(components)) {
    const dir = path.slice(0, path.lastIndexOf('/'));
    const m = manifests[dir + '/manifest.json'];
    if (!m) continue;
    const Lazy = lazy(load);
    mountExtension(m, () => (
      <Suspense fallback={<Spinner />}>
        <Lazy />
      </Suspense>
    ));
  }
}

/** Shown if an extension crashes. */
export function ExtensionError() {
  const t = useT();
  return <EmptyState tone="alert" text={t('shell.extension.failed')} />;
}
