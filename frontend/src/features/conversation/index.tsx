// Conversation feature: registers the chat/tasks/decisions/activity panels, the safety and halt slots and the researcher switcher.
import { registerPanel, registerSlot } from '../../core/shell/registry';
import { ActivityPanel } from './Activity';
import { ChatPanel } from './Chat';
import { DecisionsPanel } from './Decisions';
import { HaltOverlay } from './Halt';
import { ResearcherSwitcher } from './Researchers';
import { SafetyOfficer } from './Safety';
import { TasksPanel } from './Tasks';
import './conversation.css';

registerPanel({ id: 'chat', title: 'shell.panel.chat', icon: 'chat', defaultOpen: true, order: 0, render: () => <ChatPanel /> });
registerPanel({ id: 'tasks', title: 'shell.panel.tasks', icon: 'tasks', defaultOpen: true, order: 10, render: () => <TasksPanel /> });
registerPanel({ id: 'decisions', title: 'shell.panel.decisions', icon: 'decisions', order: 20, render: () => <DecisionsPanel /> });
registerPanel({ id: 'activity', title: 'shell.panel.activity', icon: 'activity', order: 30, render: () => <ActivityPanel /> });
registerSlot('safety', () => <SafetyOfficer />);
registerSlot('halt', () => <HaltOverlay />);
registerSlot('topbar-extra', () => <ResearcherSwitcher />);
