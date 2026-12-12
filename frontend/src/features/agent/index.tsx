// Agent feature: registers the inspector panel, the /agent workspace route and the /evolution page; demo fixture hook.
import { registerPanel, registerRoute } from '../../core/shell/registry';
import { useMobius, source, type MobiusState } from '../../core/data';
import { DemoSource } from '../../core/data/demo';
import { AgentWorkspace, EvolutionPage, Inspector } from './Agent';
import { agentFixture, FLOW_PATH } from './fixture';
import './agent.css';

registerPanel({ id: 'inspector', title: 'agent.panel.inspector', icon: 'inspector', defaultOpen: false, order: 40, render: () => <Inspector /> });
registerRoute({ path: '/agent', title: 'agent.route.agent', icon: 'agent', order: 15, rail: false, render: () => <AgentWorkspace /> });
registerRoute({ path: '/evolution', title: 'agent.route.evolution', icon: 'evolution', order: 20, rail: true, render: () => <EvolutionPage /> });

declare global {
  interface Window { mobiusAgentFixture?: (opts?: { flow?: boolean }) => void; mobiusAgentUi?: (patch: Partial<MobiusState['ui']>) => void }
}

/** Demo only: loads the local agent fixture into the demo world and optionally streams workflow data-flow events. */
if (source instanceof DemoSource) {
  const demo = source;
  let timer: ReturnType<typeof setInterval> | undefined;
  window.mobiusAgentFixture = ({ flow = true } = {}) => {
    const fx = agentFixture();
    demo.mutate(fx);
    useMobius.getState().applyPatch(fx);
    clearInterval(timer);
    if (!flow) return;
    let i = 0;
    timer = setInterval(() => {
      const from = FLOW_PATH[i % (FLOW_PATH.length - 1)];
      const to = FLOW_PATH[(i % (FLOW_PATH.length - 1)) + 1];
      demo.event({ type: 'DATA_FLOW', sourceKind: 'NODE', sourceId: `a_screener/${from}`, targetId: `a_screener/${to}`, agentId: 'a_screener', latencyMs: 30 + ((i * 37) % 400) });
      i += 1;
    }, 350);
  };
  window.mobiusAgentUi = (patch) => useMobius.getState().setUi(patch);
}
