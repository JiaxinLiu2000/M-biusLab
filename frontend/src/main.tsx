// App entry: styles, default registrations, feature modules, extensions, demo mode.
import { createRoot } from 'react-dom/client';
import { StrictMode } from 'react';
import '@fontsource-variable/source-serif-4/wght.css';
import '@fontsource-variable/source-serif-4/wght-italic.css';
import '@fontsource/ibm-plex-sans/400.css';
import '@fontsource/ibm-plex-sans/500.css';
import '@fontsource/ibm-plex-sans/600.css';
import '@fontsource/ibm-plex-mono/400.css';
import '@fontsource/ibm-plex-mono/500.css';
import './core/styles/tokens.css';
import './core/styles/base.css';
import './core/ui/ui.css';
import './core/styles/academic.css';
import './core/shell/shell.css';
import './core/demo/demo.css';
import './core/shell/defaults';
import { AppShell } from './core/shell/AppShell';
import { registerExtensions } from './core/extensions/registry';
import { installDemo } from './core/demo/api';
import { DemoHud } from './core/demo/DemoHud';
import { useMobius } from './core/data';

// Feature modules register panels/routes/slots on import (src/features/*/index.ts[x]).
import.meta.glob('./features/*/index.{ts,tsx}', { eager: true });
registerExtensions();

const demo = useMobius.getState().demoScenario;
if (demo) installDemo(demo);

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <AppShell />
    {demo && <DemoHud />}
  </StrictMode>,
);
