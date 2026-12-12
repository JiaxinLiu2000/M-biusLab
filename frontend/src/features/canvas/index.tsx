// Canvas feature: replaces the default /canvas route and registers the local dev scenario `canvas-dev`.
import { registerRoute } from '../../core/shell/registry';
import { registerScenario } from '../../core/demo/engine';
import { CanvasPage } from './CanvasView';
import { canvasDev } from './fixture';

registerRoute({ path: '/canvas', title: 'shell.route.canvas', icon: 'canvas', order: 0, rail: true, render: () => <CanvasPage /> });
registerScenario(canvasDev);
