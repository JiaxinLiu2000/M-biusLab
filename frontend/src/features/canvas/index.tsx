// Canvas feature: replaces the default /canvas route.
import { registerRoute } from '../../core/shell/registry';
import { CanvasPage } from './CanvasView';

registerRoute({ path: '/canvas', title: 'shell.route.canvas', icon: 'canvas', order: 0, rail: true, render: () => <CanvasPage /> });
