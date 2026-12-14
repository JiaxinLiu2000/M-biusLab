<h1 align="center">Möbius Lab</h1>

<p align="center"><b>Measured, not claimed.</b><br>
A self-evolving research-agent platform: a team of agents that rewrites its own genomes, judged by a referee it can't see.</p>

<p align="center">
  <img alt="Java 21+" src="https://img.shields.io/badge/Java-21%2B-0a0b0d">
  <img alt="Spring Boot" src="https://img.shields.io/badge/Spring-Boot-3b62ff">
  <img alt="React + Vite" src="https://img.shields.io/badge/frontend-React%20%2B%20Vite-3b62ff">
  <img alt="Local Claude Code CLI" src="https://img.shields.io/badge/models-local%20Claude%20Code%20CLI-0a0b0d">
  <img alt="Bilingual UI" src="https://img.shields.io/badge/UI-%E4%B8%AD%E6%96%87%20%2F%20English-3b62ff">
</p>

Most research agents do what they are told once. **Möbius Lab's teams get better at the work, and have to prove it.** A
master agent turns a user's research goal and uploaded data into a design (team, tasks, locked success criteria),
deploys a team of sub-agents, and then runs an evolution loop — review → mutate (annealed edit budget) → safety review
→ validate → gate → keep or roll back — in which agents rewrite their own genomes (prompts, modular node graphs, tools, memory
policy). An independent referee owns the criteria and a held-out task set the agents never see, so every
"improvement" is measured, not claimed.

> The demo video, product film and promo run on **simulated data** (frontend demo mode); they show the product flow,
> not live results.

## Why Möbius Lab is different

Built for three problem statements of The Recursive Agents Hackathon:

| | |
|---|---|
| 🧬 **Version N+1 (primary)** | Each accepted mutation produces a new genome version with lineage, evidence chain and a held-out comparison against the baseline (`POST /api/evolution/{goalId}/final`). |
| ✅ **Done Means Done** | Success criteria are locked by the referee before work starts; a live task board (start/complete/fail/strike-replace) and user decision requests make completion explicit and auditable. |
| 🧠 **Shared Brain** | Agents share an Obsidian-vault + Qdrant memory with access policies, a shared workspace with locks, and an agent message bus inside a configurable team topology. |

## A research lab, piece by piece

### 🗺️ The canvas: master, team, lab

<img src="docs/img/canvas-overview-1920.png" alt="Canvas overview: master agent, sub-agent team and lab instruments" width="100%">

The master agent runs an internal council (planner / coordinator / criteria committee vote), a chat module (decision
triage) and a prep phase (uploads, web, design), then deploys the team with a long press. Teams follow a configurable
topology: hierarchy, groups and edges, EACH · ALL · K_OF_N · BATCH activation, sync/async, timeouts and triggers.

### 🧩 Inside an agent: modular nodes, traced end to end

<img src="docs/img/canvas-inside-1920.png" alt="Inside an agent: its modular node graph with per-node calls, latency and evolution history" width="100%">

Every agent is a graph of modular nodes: LLM, typed decision, code, tool, lab instrument, memory read/write and
sub-agent call nodes, each a versioned entry in a shared module catalog. The master agent composes them freely: it
deploys each sub-agent from a template graph, edits any genome through `AgentFactory` (safety-reviewed), and its
evolution loop adds, removes, rewires and reuses modules (`ADD_NODE` · `REMOVE_NODE` · `REUSE_MODULE`) or writes new
code modules.

Each node and the whole workflow are traced. Every node execution is its own span (`agentId/geneId`) inside the run's
trace; every workflow run is an idempotent `agent_run` record with cost and duration; the canvas shows per-node
calls/min, latency, failures and the node's own evolution history (`GET /api/agents/{id}`,
`GET /api/monitor/trace/{traceId}`). Evolution evaluates every candidate through this same traced runtime, so each
keep or rollback rests on recorded runs: score, per-category results and cost ratio against the parent, stored in the
evidence chain alongside the genome's lineage.

### 🔁 Evolution: only measured gains are kept

<img src="docs/img/panels-beat-result-1920.png" alt="Result: baseline vs evolved on held-out tasks" width="100%">

Agents are genomes: prompts, node graphs, tools and memory policy, stored with lineage and lifecycle. The evolution
loop is multi-objective and can grow multiple trees; every keep or rollback carries its evidence chain and a held-out
comparison owned by the referee.

### 📊 Insights: every call traced and metered

<img src="docs/img/panels-insights-1920.png" alt="Insights panel: usage, cost, cache hits and monitor stream" width="100%">

Every LLM and tool call goes through MonitorBus: spans, an SSE stream, traffic and cost metering, cache-hit stats, a
3D memory graph and workspace files.

## Architecture

```mermaid
flowchart TB
  user([User]) --> api[api: REST + SSE]
  api --> master[master: council + chat module + prep phase]
  master --> factory[agent: AgentFactory]
  master --> evo[evolution: EvolutionEngine]
  master --> topo[topology: TeamTopology engine + triggers]
  factory --> genome[genome: Genome / ModuleCatalog / lifecycle]
  topo --> runner[runtime: AgentRunner / node graph executor]
  runner --> llm[llm: LlmGateway -> local Claude CLI]
  runner --> mem[memory: Obsidian + Qdrant]
  runner --> lab[lab: LabRegistry + Docker sandbox]
  runner --> ws[workspace: private + shared w/ locks]
  llm --> prompt[prompt: PromptLibrary]
  evo --> referee[safety.referee: locked criteria + held-out]
  factory & prompt & lab & topo & evo --> gate[safety: SafetyGate rules+screen+LLM]
  subgraph observability
    monitor[monitor: MonitorBus]
  end
  runner & llm & mem & lab & topo & gate & master --> monitor
  api --> tasks[tasks: TaskBoard + decisions]
```

Each package has its own `README.md`; the full design is in [`docs/DESIGN.md`](docs/DESIGN.md). A full write-up of one
real run on the local Claude CLI — council rejections, 29 candidate evaluations, the kept genome and its cost — is in
[`docs/demo-promoter-run.md`](docs/demo-promoter-run.md) (Chinese).

<details>
<summary><b>Packages (<code>ai.mobiuslab.*</code>)</b></summary>

| Package | Responsibility |
|---|---|
| `common` | Ids, Actor, ErrorCode/MobiusException, Json (canonical serialization + sha256), Backoff, MobiusProperties, `audit.RevisionLog` |
| `monitor` | MonitorBus/Span/MonitorStats; async batched persistence, ring buffer, subscriptions |
| `llm` | LlmGateway: one local Claude Code CLI transport for chat, typed decisions and web search; structured output validation with 3 retries, model/price registry, traffic and cost metering, cache-hit stats |
| `prompt` | PromptLibrary: versions, call counts, rendering (stable prefix first, variables by volatility), safety-reviewed proposals, seed prompts |
| `safety` | SafetyGate: hard-coded rules + fast pre-screen + LLM review; safety policy; safety-officer chat; protected paths |
| `safety.referee` | Referee: locked criteria, held-out tasks (referee-only storage), scoring, favoritism monitoring; no shared memory |
| `genome` | Genome storage/lineage/lifecycle, module catalog (ADAS archive), MemoryAccessPolicy |
| `agent` | AgentFactory (master only): create/edit/delete sub-agents and self-edit, all safety-reviewed |
| `runtime` | Node runtime: Node types, graph executor, AgentRunner, idempotent run records |
| `topology` | Team topology (hierarchy/groups/edges, EACH·ALL·K_OF_N·BATCH activation, sync/async, timeouts), triggers (schedule/listen/batch), deduplicating agent message bus |
| `memory` | MemoryService: Obsidian vault, Qdrant index, HashingEmbedder, permissions, expiry/compaction, graph view, custom backends |
| `workspace` | WorkspaceManager: path confinement, shared-area read/write locks + file locks |
| `lab` | LabRegistry (concurrency policy, queueing, idempotency, timeouts), DockerSandbox, built-in lab tools |
| `tasks` | Live task board (4 daily operations + restructuring during conversation), user decision requests |
| `api` | REST + SSE: monitor stream, usage/cost, memory graph, workspace files, task board, decisions, safety settings |
| `master` | Master agent: internal council (planner/coordinator/criteria committee vote), chat module (fast triage), prep phase (uploads/web/design), long-press deploy |
| `evolution` | Evolution loop: review → mutate (annealed edit budget) → safety review → validate → gate → keep/rollback; multi-objective, multiple trees; evidence chain |

</details>

## 🔬 Applied use case: low-vision lab

[low-vision lab (low vision, Northeastern University)](docs/use-case-low-vision.md), PI the low-vision lab PI: the team brings
gaze-contingent PRL training to VR headsets and tablets. Agents classify eye-movement events, simulate degradations,
run the gaze-contingent display and model the visual field. It ships with mock eye tracker, headset and display devices
(`sim-eye-tracker-lab`, `sim-vr-headset`, `sim-gaze-display`). Mock data parameters are drawn from the lab's papers
(see [Credits and citations](#-credits-and-citations)); how the demo uses them: [`docs/references.md`](docs/references.md).

**What the lab would get:** [project report (PDF)](results/low-vision-run/report.pdf) · [simulated run report](results/low-vision-run/README.md) — deliverables (headset
eye-movement classifier, pre-train/fine-tune pipeline, latency validation, degradation simulator, PRL tracking,
hardware test reports, knowledge base, audit trail) with figures and raw data — and the
[impact hypothesis](results/low-vision-run/impact.md): pain points, expected gains and a pilot plan to measure them.

## 🧠 Models

Every model call on the platform runs through the **Claude Code CLI installed on this machine** (`claude -p`). There is
no cloud model API and no API key: the CLI uses your own local Claude session.

| Role | Model id (CLI alias) | Used for |
|---|---|---|
| `master` | `opus` | master planning, council votes, evolution reflection and mutation (thinking on) |
| `worker` | `sonnet` | sub-agent workhorse, structured output, `vision.describe` images |
| `referee` | `sonnet` | referee scoring and safety review |
| `judge` / `decision` | `haiku` | referee panel judges, safety pre-screen, chat triage, typed decisions |

<details>
<summary><b>How the local transport works</b></summary>

- `llm.ClaudeCliClient` starts one `claude -p --output-format json` process per call in a scratch directory under
  `mobius.home/llm`, with `--safe-mode --no-session-persistence --strict-mcp-config --disable-slash-commands
  --permission-prompts none --tools ""`, so a platform call never inherits this repository's CLAUDE.md, MCP servers,
  hooks or settings. The system prompt goes in through `--system-prompt-file`, and a structured call appends its JSON
  Schema to that file rather than passing it as an argument: on Windows a process re-parses its command line and
  strips the quotes out of JSON. The gateway validates the reply against the schema either way.
- Token usage and the real cost come from the CLI's own envelope (`usage`, `total_cost_usd`); the price table in
  `models.yml` is only a fallback estimate.
- Every reply is written in one language, whatever language a request uses: `mobius.claude.output-language`
  (`MOBIUS_OUTPUT_LANGUAGE`, default `English`) is appended as the last line of every system prompt, so the lab's
  record — chat, design documents, council rationales, lessons — stays in that language.
- Typed decisions (`DecisionClient`, the old "System One" role) answer many independent questions about one state in a
  single schema-pinned call: a calibrated probability, one choice, or a rubric level — never prose.
- `web-search` and the prep-phase research use the same CLI with `--tools WebSearch` / `--tools WebFetch`; images are
  written to the call's scratch directory and read with `--tools Read`.
- Reasoning effort maps onto `--effort` (`opus` high, `sonnet` medium, `haiku` low; per-node `thinking` / `effort`
  overrides it).

</details>

---

## Getting started

### Requirements

- **Java 21+**, **Maven**, **Docker**.
- **Node.js** and npm for the frontend.
- **Claude Code CLI** on PATH (`claude`). No API key: every model call uses your local Claude session. Not needed for demo mode.

### Quick start

#### UI only (no backend, no models)

```bash
cd frontend && npm install && npm run dev   # http://localhost:55173
# demo mode with mock data: http://localhost:55173/?demo=film
# endless booth loop (live data flow, bounded memory): http://localhost:55173/?demo=live   (&tour=1 cycles the camera, &speed=2 faster)
```

#### Full stack

```bash
docker compose up -d                 # MySQL on :53306, Qdrant on :56333
cp .env.example .env                 # only DB/Qdrant/home paths; no model keys
mvn -DskipTests package
java -jar target/mobius-lab-*.jar    # http://localhost:58080, check GET /api/health
cd frontend && npm install && npm run dev   # http://localhost:55173 (proxies /api to :58080)
```

The frontend is Vite + React + TypeScript with a research-instrument design — see [`frontend/DESIGN.md`](frontend/DESIGN.md).

The whole interface is bilingual (English / 中文): it opens in English with the `notebook` design on warm paper, the
top bar switches language, design and theme, and each choice is remembered in `localStorage` (`mobius.lang`,
`mobius.ui.design`, `mobius.ui.theme`). Strings live in `frontend/src/core/i18n/messages/<namespace>.ts` (one flat key
space, both languages in the same file) and components read them with `useT()` / `translate()`. The agents themselves
write English whatever language you ask in — see `mobius.claude.output-language` above.

### Multi-computer lab

Run the backend with `server.address=0.0.0.0`; every researcher opens the same URL from their machine and identifies
with the researcher switcher (`X-Mobius-Researcher`); lab machines register with
[`scripts/lab-node-agent.sh`](scripts/lab-node-agent.sh).

## Demo

[`demo/`](demo/README.md) contains a genomic regulatory element task: classify 251-bp human DNA sequences as promoter vs
non-promoter (150 balanced sequences from Genomic Benchmarks `human_nontata_promoters`). Agents start with general
research, coding and planning skills plus a platform manual (seeded as linked knowledge-graph notes and skills,
retrieved on demand) but no genomics knowledge; the script drives the whole flow and prints baseline vs evolved
held-out accuracy. The model-dependent steps need the local `claude` CLI.

```bash
./demo/run-demo.sh                                           # bash
powershell -ExecutionPolicy Bypass -File demo\run-demo.ps1   # Windows
```

One real run of this demo is written up in [`docs/demo-promoter-run.md`](docs/demo-promoter-run.md) (Chinese): the
council rejected four deployment proposals over a label spelling that contradicted the locked criteria and over
permissions that could reach held-out labels; 29 candidate generations later the agent kept a genome that calls a
python module it wrote itself (TATA / CAAT / GC-box / Inr positions, offsets from the transcription start site, CpG
enrichment) and reasons over those features, moving VALIDATION accuracy from 0.700 to 0.800. 5171 local Claude calls,
$21.26 by the CLI's own accounting. Evolution takes 3-5 minutes per generation and several generations per
improvement, so the script's single pass is a walkthrough, not a finished result.

<details>
<summary><b>Product film and promo (mock data)</b></summary>

- **Product film** (3 min, mock data, `notebook` design): storyboard in
  [`demo/video/STORYBOARD.md`](demo/video/STORYBOARD.md); record with `node demo/video/record-segments.mjs` (per-beat,
  concatenated) and cut the 60-second version with `bash demo/video/cut-60s.sh demo/video/out/film-cut.mp4`.
- **Product demo** (< 2 min, narrated): script [`demo/video/promo/SCRIPT.md`](demo/video/promo/SCRIPT.md), shots in
  `demo/video/promo/edl/*.json`; `node demo/video/promo/tts.mjs 1.12` (Kokoro `af_heart`, one take per sentence),
  `node demo/video/promo/cards/render.mjs` (animated title/end cards), `node demo/video/promo/build.mjs` (writes the cut
  length to `work/total.txt`), `node demo/video/promo/gen-audio.mjs` (music bed sized to the cut, normalize to
  `work/music.wav` with `loudnorm=I=-18`), then `build.mjs` again → `demo/video/out/promo.mp4`. README hero and the
  autoplaying preview: `node docs/img/src/render.mjs`. The four screenshots above come from the same demo scenario:
  with the dev server running, `node docs/img/src/readme-shots.mjs`.

</details>

## API

<details>
<summary><b>Endpoint overview</b></summary>

| Group | Endpoints |
|---|---|
| Health / usage | `GET /api/health`, `GET /api/usage` |
| Projects (master) | `/api/projects` — create/list, `messages`, `uploads` (multipart `file`), `design`, `design/draft`, `design/{v}/approve`, `deploy`, `agents`, `council` |
| Evolution | `/api/evolution` — `start`, `runs/{id}`, `runs/{id}/stop`, `{goalId}/tree`, `{goalId}/decisions`, `{goalId}/final`, `{goalId}/objectives` |
| Task board | `/api/tasks/{boardId}` — items, `events`, start/complete/fail/strike-replace, `conversation`, `restructure`, `archive-completed` |
| Decisions | `/api/decisions` — pending user decisions and answers |
| Safety | `/api/safety` — policy, settings, safety-officer chat |
| Monitoring | `/api/monitor` — spans/events and SSE stream |
| Memory / workspace | `GET /api/memory/graph`, `GET /api/workspace/files`, `GET /api/workspace/file` |
| Canvas / agents | `GET /api/canvas/{projectId}`, `GET /api/agents/{id}`, `GET /api/agents/{id}/genomes` |
| Knowledge | `/api/knowledge/skills`, `/api/knowledge/seed-status` — platform manual + general skills seeded as notes |
| Devices | `/api/devices` — register, access (safety + user consent), commands; mock lab instruments |
| Safety incidents | `/api/safety/incidents`, `/api/safety/halt/{projectId}` (+ `resume`, `decide`) |
| UI | `/api/ui/theme`, `/api/ui/layout` (achromatic, safety-reviewed), `/api/ui-extensions`, `/api/visual` icons |
| People / cluster | `/api/researchers`, `/api/cluster/nodes`, `/api/cluster/clients` |

</details>

## Safety model

- Every self-modification (genome, prompt, lab tool, topology, mutation) passes the **SafetyGate**: hard-coded rules,
  then a fast pre-screen, then an LLM review; protected paths cannot be edited by agents.
- Only the master agent can create or edit agents (AgentFactory).
- The **referee** locks criteria before deployment and keeps held-out tasks in its own store; agents never see them and
  the referee shares no memory with agents. Favoritism is monitored.
- Code runs only in Docker sandboxes (`python:3.12-slim`) with timeouts; workspaces are path-confined.
- All changes are audited (RevisionLog, soft delete) and every LLM/tool call is traced via MonitorBus.

## Third-party components

Third-party components: Spring Boot, MySQL, Qdrant, Caffeine, networknt json-schema-validator, Resilience4j,
jSerialComm, the Docker `python:3.12-slim` image, Genomic Benchmarks data (Apache-2.0, Grešová et al. 2023); frontend:
React, Vite, @xyflow/react, zustand, elkjs, react-force-graph-3d, @fontsource (Source Serif 4, IBM Plex); design skills
vendored in `.claude/skills/` (hairline, taste-skill, MIT).

## 📚 Credits and citations

**Team:** Jiaxin Liu, Meixuan Li.

**Applied use case:** a project of [low-vision lab](docs/use-case-low-vision.md), Northeastern University — PI ***REMOVED***
Lee; Jiaxin Liu is a graduate researcher in the lab. The mock data parameters in the low-vision demo are drawn from
these papers (every other number is synthetic; see [`docs/references.md`](docs/references.md)):

- Liu, R., & Lee, M. (2016). Integrating oculomotor and perceptual training to induce a pseudofovea: A model system
  for studying central vision loss. *Journal of Vision, 16*(6):10, 1–21. https://doi.org/10.1167/16.6.10
- Yu, H., Shamsi, F., & Lee, M. (2022). Altered eye movements during reading under degraded viewing conditions:
  Background luminance, text blur, and text contrast. *Journal of Vision, 22*(10):4, 1–20.
  https://doi.org/10.1167/jov.22.10.4
- Yu, H., & Lee, M. (2023). Altered eye movements during reading with simulated central and peripheral visual field
  defects. *Investigative Ophthalmology & Visual Science, 64*(13):21. https://doi.org/10.1167/iovs.64.13.21

**Models:** every call runs on the locally installed Claude Code CLI.
