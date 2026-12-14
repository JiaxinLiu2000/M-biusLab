// Agent feature: registers the inspector panel, the /agent workspace route and the /evolution page.
import { registerPanel, registerRoute } from '../../core/shell/registry';
import { AgentWorkspace, EvolutionPage, Inspector } from './Agent';
import './agent.css';

registerPanel({ id: 'inspector', title: 'agent.panel.inspector', icon: 'inspector', defaultOpen: false, order: 40, render: () => <Inspector /> });
registerRoute({ path: '/agent', title: 'agent.route.agent', icon: 'agent', order: 15, rail: false, render: () => <AgentWorkspace /> });
registerRoute({ path: '/evolution', title: 'agent.route.evolution', icon: 'evolution', order: 20, rail: true, render: () => <EvolutionPage /> });
