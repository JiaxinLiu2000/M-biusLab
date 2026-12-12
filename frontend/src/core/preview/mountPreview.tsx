// Preview harness entry: the shell with exactly one staged extension (used by /__preview__/<proposalId>).
import { createRoot } from 'react-dom/client';
import type { ComponentType } from 'react';
import '../styles/tokens.css';
import '../styles/base.css';
import '../ui/ui.css';
import '../shell/shell.css';
import '../shell/defaults';
import { AppShell } from '../shell/AppShell';
import { mountExtension, type ExtensionManifest } from '../extensions/registry';
import { useMobius } from '../data';

/** Mounts the shell and the staged extension in its manifest slot. */
export function mountPreview(Ext: ComponentType, info: { slot: ExtensionManifest['slot']; extensionId: string; proposalId: string }) {
  mountExtension({ id: info.extensionId, title: info.extensionId, slot: info.slot }, Ext);
  if (info.slot === 'page') useMobius.getState().openRoute('/x/' + info.extensionId);
  if (info.slot === 'panel') useMobius.setState((s) => ({ ui: { ...s.ui, openPanels: ['x-' + info.extensionId] } }));
  createRoot(document.getElementById('root')!).render(<AppShell />);
}
