# core/data

- `types.ts`: DTO mirrors (agents, genomes, canvas, tasks, decisions, monitor events, usage, memory graph, projects/design/council,
  evolution, devices, visual, knowledge, ui extensions, ui theme/layout, safety incidents/halt, researchers, cluster nodes).
- `source.ts`: `DataState` (all slices), `DataSource` interface, `SourceMsg`.
- `live.ts` `LiveSource`: REST via `http.ts` (`X-Mobius-Researcher` header) + SSE `/api/monitor/stream?researcher=` with one
  listener per event type; reloads the project snapshot (debounced) after state-changing events.
- `demo.ts` `DemoSource`: in-memory world. `reset(world)`, `mutate(patch | fn)`, `event(partial)`, `say(researcherId, role, text)`, `hooks`.
- `store.ts` `useMobius` (zustand). Source chosen by URL: `?demo=<id>` → Demo, else Live.

## Store
Data: `projects currentProjectId agents agentDetails genomes topology{edges,resources,permissions,recentMessages} design council
evolution{trees,decisions,runs} memoryGraph devices labTools usage monitorEvents(ring 500) tasks decisions chat{[researcherId]:ProjectMessage[]}
safety{incidents,halt} researchers meId clusterNodes theme layout`, plus `connection`, `demoScenario`.
UI (`s.ui`): `route openPanels selectedAgentId selectedNodeId camera{ids,zoom,durationMs,nonce} highlightedIds theme compareGenomes searchQuery chatDraft{text,researcherId}`.
Actions: `init reload(projectId) applyPatch pushEvent loadAgent(id) loadEvolution(goalId) setUi openRoute openPanel closePanel togglePanel
selectAgent focus(ids,{zoom,durationMs}) highlight setTheme setResearcher sendChat(text, researcherId?)`.
Selectors: `selectCurrentProject selectMe selectHalted`. Commands not wrapped by actions: `source.answerDecision/deploy/startEvolution/ackIncident/halt/resume/createProject`.

`ui.design` (`DesignId`, `DESIGN_IDS`) + `setDesign(id)`: `?design=` wins, else localStorage `mobius.ui.design`, else `notebook`; applied as `html[data-design]` by `useTheme`.
