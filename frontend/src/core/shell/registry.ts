// Registries for dock panels, routes (pages) and named slots; other modules register at import time.
import { useSyncExternalStore, type ReactNode } from 'react';

/** A right-dock panel. Built-in slot ids: chat, tasks, decisions, activity, inspector. `title` is an i18n key (e.g. 'shell.panel.chat'); literal text also works because unknown keys render as-is. */
export interface PanelDef { id: string; title: string; icon: string; render: () => ReactNode; defaultOpen?: boolean; order?: number }
/** A routed page in the center outlet. `title` is an i18n key (e.g. 'shell.route.canvas'), resolved by Rail when rendered. */
export interface RouteDef { path: string; title: string; icon: string; render: () => ReactNode; order?: number; rail?: boolean }
/** Named single-component slots: safety (floating bottom-right), halt (global overlay), canvas-overlay, topbar-extra. */
export type SlotId = 'safety' | 'halt' | 'canvas-overlay' | 'topbar-extra';

const panels = new Map<string, PanelDef>();
const routes = new Map<string, RouteDef>();
const slots = new Map<SlotId, Array<() => ReactNode>>();
let version = 0;
const subs = new Set<() => void>();
function bump() {
  version += 1;
  subs.forEach((s) => s());
}

/** Registers (or replaces) a dock panel. */
export function registerPanel(def: PanelDef) {
  panels.set(def.id, def);
  bump();
}
/** Registers (or replaces) a page route. */
export function registerRoute(def: RouteDef) {
  routes.set(def.path, def);
  bump();
}
/** Adds a renderer to a named slot; returns an unregister function. */
export function registerSlot(id: SlotId, render: () => ReactNode) {
  const list = slots.get(id) ?? [];
  slots.set(id, [...list, render]);
  bump();
  return () => {
    slots.set(id, (slots.get(id) ?? []).filter((r) => r !== render));
    bump();
  };
}

/** Re-renders on registry changes. */
export function useRegistry() {
  useSyncExternalStore((cb) => (subs.add(cb), () => subs.delete(cb)), () => version);
  return {
    panels: [...panels.values()].sort((a, b) => (a.order ?? 100) - (b.order ?? 100)),
    routes: [...routes.values()].sort((a, b) => (a.order ?? 100) - (b.order ?? 100)),
    slot: (id: SlotId) => slots.get(id) ?? [],
  };
}
/** Panel lookup. */
export const getPanel = (id: string) => panels.get(id);
/** Route lookup. */
export const getRoute = (path: string) => routes.get(path);
