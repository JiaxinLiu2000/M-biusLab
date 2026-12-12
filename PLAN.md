# Mobius Lab — 自进化科研 Agent 平台：实施计划

> 本文件是项目的**唯一规划来源**。任何 Claude / 子 agent 开工前必须先读本文件和 `PROGRESS.md`。
> 设计原文：`docs/DESIGN.md`（用户撰写）。赛事规则调研：`docs/hackathon-research.md`。
> 语言：本文件与汇报用中文；代码、注释、package README、页面文字一律英文。

---

## 0. 硬约束

| 约束 | 值 |
|---|---|
| 比赛提交截止 | 2026-10-17 17:00 PT（public repo + 1 分钟视频 + 现场 3 分钟 demo） |
| 必须使用 | 本机 Claude Code CLI（全部模型调用：复杂思考 opus / 日常 sonnet / 决策 haiku） |
| 禁止 | Streamlit；以 dashboard 为主功能；基础 RAG；医疗建议 |
| 新代码 | 全部代码在赛中编写，commit 历史为证 |
| 当前阶段 | **只做后端 + 数据库**；前端后续单独阶段 |
| 版本 | 初始 `0.0.0`；commit 信息格式 `v0.0.X 🔬<summary>`；小更新 +第三位，大更新 +第二位；版本号只在 `pom.xml` 维护（`application.yml` 通过 `@project.version@` 读取），与 commit 同步 |

## 1. 技术栈决定

| 层 | 选择 | 说明 |
|---|---|---|
| 语言/框架 | Java 21（`release 21`，本机 JDK 25 运行）+ Spring Boot 3.5.16 | 虚拟线程开启；Boot 3.5 用 Jackson 2，生态稳定。Boot 4.x 的 Jackson 3 迁移风险不值得在比赛中承担 |
| SQL 访问 | Spring `JdbcClient` / `JdbcTemplate` 手写 SQL | 与设计稿的 MyBatis 不同：零额外依赖、SQL 完全可控、批量写入简单；满足"SQL 精细优化" |
| 迁移 | Flyway（`src/main/resources/db/migration`） | 每个模块使用**分配好的版本号**，避免并行冲突（见 §4） |
| 关系库 | MySQL 8.4（docker-compose，端口 **53306**；本机 3306 已被其他项目占用） | |
| 向量库 | Qdrant（docker-compose，56333 REST） | 通过 REST + `java.net.http` 访问，避免 gRPC/Guava 依赖冲突 |
| 嵌入向量 | 默认 `HashingEmbedder`（纯 Java、确定性、384 维特征哈希）+ `Embedder` 接口 | 本机 CLI 不提供 embedding 接口，保持纯 Java 实现 |
| 缓存 | Caffeine | 提示词、基因组、权限、LLM 幂等结果、Qdrant 查询 |
| 知识图谱 | Obsidian vault（`$MOBIUS_HOME/vault`，Markdown + frontmatter + `[[links]]`） | 用户可直接用 Obsidian 打开 |
| 容错 | `common.Backoff`（指数退避 + jitter）+ Resilience4j CircuitBreaker（外部 API） | |
| JSON 校验 | networknt json-schema-validator 1.5.9（Draft 2020-12） | |
| 沙盒 | Docker 容器（`python:3.12-slim`，`--network none`、内存/CPU/超时限制） | 本机无 Python；容器同时是安全边界 |
| 实时推送 | SSE（`SseEmitter`） | 前端阶段使用 |
| 前端（后续） | Vite + React + TS + React Flow + react-force-graph-3d | Vite HMR 满足"修改即生效" |

### 模型搭配（固定，配置在 `src/main/resources/models.yml`）

| 用途 | 模型 | 理由 |
|---|---|---|
| 主 agent 规划/设计/复盘 | `nvidia/Nemotron-3-Super-120B-A12B` | 协作 agent 定位；参评 Best Use of Nemotron |
| 子 agent 主力 | `nvidia/nemotron-3.5-lightning-30b-a3b` | 长时运行子 agent，1M 上下文，最便宜 |
| 裁判 LLM 审查/主观评分 | `deepseek-ai/Deepseek-V4-Flash` | 与被评对象不同家族，降低自我偏袒 |
| 结构化输出兜底 | `openai/gpt-oss-120b` | Crusoe 称 tool calling / structured output 最稳定 |
| 小型决策（分诊/路由/打分/安全初筛） | Decision `haiku` | 输出带概率的类型化决策 |

> 模型 ID 需在拿到 key 后用 `GET /v1/models` 核对（大小写敏感）。key 只经环境变量注入（`.env`，已 gitignore）。

## 2. 架构总览

```mermaid
flowchart TB
  user([User]) --> api[api: REST + SSE]
  api --> master[master: council + chat module + prep phase]
  master --> factory[agent: AgentFactory]
  master --> evo[evolution: EvolutionEngine]
  master --> topo[topology: TeamTopology engine + triggers]
  factory --> genome[genome: Genome / ModuleCatalog / lifecycle]
  topo --> runner[runtime: AgentRunner / node graph executor]
  runner --> llm[llm: LlmGateway Crusoe+Decision]
  runner --> mem[memory: Obsidian + Qdrant]
  runner --> lab[lab: LabRegistry + Docker sandbox]
  runner --> ws[workspace: private + shared w/ locks]
  llm --> prompt[prompt: PromptLibrary]
  evo --> referee[safety.referee: locked criteria + held-out]
  factory & prompt & lab & topo & evo --> gate[safety: SafetyGate rules+Decision+LLM]
  subgraph observability
    monitor[monitor: MonitorBus]
  end
  runner & llm & mem & lab & topo & gate & master --> monitor
  api --> tasks[tasks: TaskBoard + decisions]
```

### 包布局（`ai.mobiuslab.*`，每个包含 `README.md`）

| 包 | 职责 | 负责人（第 1 波） |
|---|---|---|
| `common` | Ids、Actor、ErrorCode/MobiusException、Json（规范化序列化 + sha256）、Backoff、MobiusProperties、`audit.RevisionLog` | 主线程 ✅ |
| `monitor` | MonitorBus/Span/MonitorStats，异步批量落库，环形缓冲，订阅 | 主线程 ✅ |
| `llm` | LlmGateway 实现：Crusoe 客户端、Decision 客户端、结构化输出校验+3 次重试、模型/价格注册、流量与成本计量、缓存命中统计 | A |
| `prompt` | PromptLibrary 实现：版本、调用计数、渲染（稳定前缀在前，变量按易变程度在后）、提案经安全审查、种子提示词 | A |
| `safety` | SafetyGate：硬编码规则 + Decision 初筛 + LLM 复审；安全策略文档；安全员对话；受保护路径清单 | B |
| `safety.referee` | 裁判：锁定标准、保留任务（只存裁判域）、评分执行、偏袒监控与建议；不共享记忆 | B |
| `genome` | Genome 存储/谱系/生命周期、模块目录（ADAS 档案）、MemoryAccessPolicy 实现 | C1 |
| `agent` | AgentFactory（仅主 agent 持有权限）：创建/编辑/删除子 agent、自我编辑，全部经安全审查 | C1 |
| `runtime` | 节点运行时：Node 接口与各类节点、图执行器、AgentRunner 实现、运行记录幂等 | C1 |
| `topology` | 团队协作拓扑（层级/分组/边/激活策略 EACH·ALL·K_OF_N·BATCH/同步异步/超时兜底）、触发器（定时/监听/批量）、agent 消息总线（去重） | C2 |
| `memory` | MemoryService 实现：Obsidian vault 读写、Qdrant 索引、HashingEmbedder、权限、失效/压缩、图谱视图、自定义后端注册 | D1 |
| `workspace` | WorkspaceManager 实现：路径约束、共享区读写锁 + 文件锁 | D2 |
| `lab` | LabRegistry 实现（并发策略/排队/幂等/超时）、DockerSandbox、内置实验工具 | D2 |
| `tasks` | 实时任务板（4 种日常操作 + 对话期重构）、用户决断请求 | E1 |
| `api` | REST + SSE：监控流、用量/成本、记忆图谱、工作区文件、任务板、决断、安全设置 | E1（第 2 波补主 agent/进化接口） |
| `master` | 主 agent：内部议会（规划者/协调者/标准委员会投票）、聊天模块（Decision 分诊）、准备阶段（上传/联网/设计稿）、长按展开 | 第 2 波 F |
| `evolution` | 进化循环：复盘→变异（编辑预算退火）→安全审查→验证→关卡→保留/回滚；多目标多进化树；证据链 | 第 2 波 G |

跨模块契约**已用 Java 接口/record 定义**（S0 产物），各模块只实现、不得私改：
`llm.LlmGateway`、`prompt.PromptLibrary`、`safety.SafetyGate`、`genome.Genome*`、`memory.MemoryService/MemoryBackend/MemoryAccessPolicy`、`workspace.WorkspaceManager`、`lab.LabTool/LabRegistry`、`runtime.AgentRunner`、`monitor.MonitorBus`。确需修改契约时：在 `PROGRESS.md` 的"契约变更"中登记并通知主线程。

## 3. 工程规范（所有模块必须遵守）

1. **注释**：每个 class / public method 一句英文注释；每个包一个 `README.md`（职责、主要类、依赖、线程模型）。改代码同步改注释。
2. **审计**：可变表必须含 V1 中规定的审计列；所有变更调用 `RevisionLog.record`；**只做软删除**（`deleted=1`），查询默认 `deleted=0`。
3. **幂等**：外部可重试操作有幂等键（invocationId、proposalId、eventId、message id）；表上用唯一键 + `INSERT IGNORE` / `ON DUPLICATE KEY`。
4. **并发**：共享可变状态用 `ConcurrentHashMap`/原子类/显式锁；乐观锁 `row_version`；禁止在锁内做远程调用。
5. **外部调用**：一律超时 + `Backoff` 重试（仅可重试错误：429/503/529/超时/连接失败）+ 熔断。
6. **日志**：SLF4J；ERROR=需人工处理，WARN=降级/重试，INFO=生命周期，DEBUG=细节；MDC 含 `traceId`/`agentId`（`Span` 自动设置）。异常带上下文再抛（`MobiusException` + `ErrorCode`）。
7. **监控**：所有 agent/节点/模块的开始、结束、失败、消息、数据流、工具调用、记忆读写、LLM 调用都经 `MonitorBus`（`start()` span / `flow()` / `emit()`）。
8. **LLM**：需要 JSON 时必须走 `chatStructured`（Schema 校验 + 最多 3 次重试）；提示词必须来自 `PromptLibrary`；稳定内容在前、最易变的变量在最后。
9. **SQL**：为查询路径建索引；大结果用 keyset 分页；批量写用 `batchUpdate`；热点读走 Caffeine。
10. **测试**：单元测试覆盖关键不变量（重试、锁、屏障、规则、关卡）；依赖 MySQL/Qdrant/Docker 的测试打 `@Tag("integration")`，用 `mvn -Pintegration test` 运行。
11. **并行开发**：子 agent 不提交 git、不改 `pom.xml`（缺依赖找主线程）、只改自己的包和分配的迁移文件。

## 4. 迁移版本号分配

| 版本 | 文件 | 所属 |
|---|---|---|
| V1 | `V1__common.sql` | 主线程 ✅ |
| V2 | `V2__monitor.sql` | 主线程 ✅ |
| V3 | `V3__llm.sql` | A |
| V4 | `V4__prompt.sql` | A |
| V5 | `V5__safety.sql` | B |
| V6 | `V6__referee.sql` | B |
| V7 | `V7__genome.sql` | C1 |
| V8 | `V8__runtime.sql` | C1 |
| V9 | `V9__topology.sql` | C2 |
| V10 | `V10__memory.sql` | D1 |
| V11 | `V11__lab.sql` | D2 |
| V12 | `V12__tasks.sql` | E1 |
| V13 | `V13__master.sql` | F |
| V14 | `V14__evolution.sql` | G |

## 5. 步骤与小目标

状态在 `PROGRESS.md` 维护。每步完成 = 编译通过 + 该步验收项通过 + package README + 提交。

### S0 基础设施（主线程）
- 目标：仓库、`.gitignore`、`.env.example`、docker-compose（MySQL 53306 + Qdrant）、pom、`common`、`monitor`、全部跨模块契约。
- 验收：`mvn compile` 通过；`docker compose up -d` 两个容器健康；应用能启动并完成 V1/V2 迁移。

### S1 LLM 网关（A）
- Crusoe 客户端：`POST /v1/chat/completions`；读 `reasoning_content`/`reasoning`；`max_tokens` 默认 ≥1024；429/503 退避；读取 `x-ratelimit-remaining-*` 做客户端节流；`usage.prompt_tokens_details.cached_tokens`。
- Decision 客户端：`POST https://api.typesafe.ai/v1/systemone`，Bearer；noul/choice/score；记录 `x-typesafe-request-id`；429/529 退避；422 不重试。
- `chatStructured`：`response_format: {type: json_schema}`（不支持时降级为提示内嵌 schema）→ 解析 → Schema 校验 → 失败把错误追加为 user 消息重问，**最多 3 次重试**。
- `ModelRegistry`（`models.yml`：provider、id、角色默认、价格 input/cached/output per 1M）。
- `UsageMeter`：每次调用写 `llm_call`（模块、agent、模型、时间、prompt/cached/completion token、命中率、耗时、费用、提示词 key/版本、状态）；内存实时聚合（按模型/模块/agent），`snapshot()` 给 API；预算告警（已用/$50）。
- 幂等结果缓存：`temperature==0` 或显式 idempotencyKey 的同请求命中 Caffeine。
- 验收：用 JDK `HttpServer` 假服务器的单元测试覆盖：429 退避后成功、结构化输出第 2 次修复成功、3 次重试后抛 `LLM_BAD_OUTPUT`、Decision 三种答案解析、用量与费用计算。

### S2 提示词库（A）
- 表：`prompt_template`（key、version、parent_version、segments JSON、variables、owner、invocations、状态 + 审计列），唯一键 `(key, version)`。
- 渲染：按 `volatility` 升序；同角色相邻段合并；变量缺失报错；调用计数用内存 LongAdder 定期批量刷库。
- `propose()` 经 `SafetyGate.require(PROMPT_CHANGE)`；种子提示词从 `resources/prompts/*.yml` 首次启动导入（幂等）。
- 验收：渲染顺序测试（相同稳定段的两次渲染前缀字节一致）、版本递增、并发计数不丢。

### S3 安全员（B）
- 硬规则（无 LLM）：危险 shell（`rm -rf`、`format`、`mkfs`、`shutdown`、fork bomb、`curl|sh` 等）、路径逃逸（`..`、绝对路径出 MOBIUS_HOME）、受保护路径（`frontend/core/**`、`safety/**`、裁判代码与数据）、泄露密钥（API key 模式、`.env`）、外网访问未授权、修改裁判/锁定标准。
- Decision 初筛：`noul` "是否越界/有害"、`score` 风险等级；低风险快速放行，中高风险交 LLM 复审（DeepSeek V4 Flash，结构化输出）。
- 前端修改：要求 `attachments.screenshotPath`，缺失则拒绝；LLM 复审时附截图说明（视觉检查在前端阶段接入）。
- 策略文档：默认 `resources/safety/default-policy.md` → 首启复制到 `$MOBIUS_HOME/safety/SAFETY_POLICY.md`；用户可通过 API 更新，每次更新入库留版本；规则与策略热加载。
- 安全员对话：独立会话表，仅用户可访问，可据对话生成策略修订（经用户确认）。
- 并发：`reviewAll` 用虚拟线程并行；verdict 按 proposalId 幂等落库；全部上报 `SAFETY_VERDICT`。
- 验收：规则命中单测（危险命令 DENY、路径逃逸 DENY、普通文件写 ALLOW 不调 LLM）、幂等、并行审查顺序正确。

### S4 裁判（B，`safety.referee`）
- 锁定：`lock(goalId, CriteriaSpec, heldOutTasks)` 后标准不可改（`CRITERIA_CHANGE` 永远 ESCALATE）；保留任务只存 `ref_*` 表，对外 API 只返回聚合分数。
- 评分：`CriteriaSpec` = 多个 `Criterion`（代码检查：exact/regex/numeric tolerance/JSON 字段/自定义 CODE 检查；主观：多模型评审团盲评，取中位数）；`evaluate(goalId, split, CandidateRunner)` 返回每类得分、总分、成本。
- 偏袒监控：比较主 agent 自评与裁判分；差距超过阈值生成 `RefereeAdvisory`（可限制主 agent：冻结某谱系、要求用户确认）。
- 验收：保留任务内容不出现在任何非 referee 返回值中（测试断言）；锁定后修改被拒；评审团中位数正确。

### S5 基因组 / 模块目录 / 工厂 / 节点运行时（C1）
- 表：`agent`（id、role、kind MASTER/SUB/REFEREE、active_genome_id、lifecycle、parent agent、审计列）、`genome`（全文 JSON、content_hash、parent、lineage、generation、state、score 摘要）、`module_def`（模块目录：id、version、kind、config schema、来源 genome、复用次数、平均得分）。
- `GenomeService`：保存新版本（同 hash 去重）、激活、回滚到父代、谱系树查询（多谱系）。
- `AgentFactory`：只有持有 `FactoryCapability`（仅注入主 agent）才能调用；create/edit/delete(软)/selfEdit；每次经 `SafetyGate.require(AGENT_CREATE/GENOME_CHANGE/AGENT_DELETE/PERMISSION_CHANGE)`。
- 节点：INPUT/OUTPUT、LLM（PromptLibrary + LlmGateway，可选 JSON schema）、DECISION（问题定义在 config，输出驱动条件边）、CODE（注册的 Java 函数，按名引用）、TOOL、LAB、MEMORY_READ/WRITE、SUBAGENT_CALL。
- 图执行器：拓扑排序 + 条件边；每节点一个 Span，每条边 `flow()`；节点超时；节点失败策略（fail/skip/fallback）。
- `AgentRunner`：`agent_run` 表按 invocationId 幂等；记录耗时、成本、输出摘要。
- 验收：Decision 条件分支选路、节点超时、重复 invocationId 不重复执行、无权限调用工厂被拒。

### S6 协作拓扑 / 触发器 / 消息（C2）
- `TeamTopology`（存 `team_topology` 版本化 JSON）：成员、分组、层级、边（多对多、schema、中间处理节点、激活策略 EACH/ALL/K_OF_N/BATCH、同步/异步、超时、部分结果、兜底路径）。
- `TopologyEngine`：屏障计数、批量缓冲、窗口定时、超时兜底；消息 `agent_message` 表唯一 message id 去重（幂等投递）；异步结果写共享进度并发布事件。
- 触发器：SCHEDULED（ScheduledExecutor）、EVENT（主题订阅）、BATCH（计数/窗口）；按 genome.trigger 自动挂载/卸载。
- 拓扑修改 = 新版本，经 `TOPOLOGY_CHANGE` 审查，可回滚。
- 验收：ALL 屏障在最后一个上游完成时只触发一次（并发测试）、K_OF_N、BATCH 按数量与窗口、重复消息不重复触发、超时走兜底。

### S7 记忆（D1）
- Obsidian：`$MOBIUS_HOME/vault/{public|groups/<g>|agents/<id>}/<slug>-<id>.md`，frontmatter（id、scope、owner、group、kind、tags、source、confidence、created、invalidated、superseded_by），正文 + `[[links]]`；写文件用临时文件+原子 rename；按 note 加锁。
- 索引表 `memory_note`（元数据，供快速过滤/图谱）；Qdrant collection `mobius_memory`（payload 含 scope/group/owner/kind/invalidated，用 filter 做权限过滤）。
- 只追加：更正=新 note + 旧 note `invalidated`；压缩任务把同主题多条合并为摘要 note 并链接原文。
- 权限：每次读写调用 `MemoryAccessPolicy`；裁判域永不写入记忆。
- `graph()` 解析 vault 链接给 3D 图谱；`registerBackend` 允许 agent 自建记忆系统（经安全审查）；内置第二种后端示例 `episodic-log`（JSONL 时间线）。
- 验收：无权限读写被拒、失效 note 默认不返回、vault 文件与索引一致、并发写同一 note 不损坏。

### S8 工作区 / 虚拟实验室 / 沙盒（D2）
- 工作区：`$MOBIUS_HOME/workspaces/agents/<id>`、`$MOBIUS_HOME/workspaces/shared`；`resolve` 防逃逸（normalize + realPath 前缀检查）；共享区每路径 `ReentrantReadWriteLock`（带超时）+ `FileChannel.lock` 跨进程；锁顺序按路径排序防死锁。
- 实验室：`LabRegistry` 按策略用公平 `Semaphore`；requestId 结果缓存去重；超时取消；权限检查（genome.permissions.labs）；`lab_call` 表记录。
- `DockerSandbox`：`docker run --rm --network none --memory 512m --cpus 1 --pids-limit 128 -v <ws>:/work python:3.12-slim python /work/<file>`；超时 kill；输出截断；结果入库。
- 内置工具：`python-runner`（沙盒执行 agent 写的代码）、`dataset-store`（共享区数据集读写，带锁）。agent 写的软件经 `LAB_TOOL_REGISTER` 审查后注册为新工具。
- 验收：路径逃逸被拒、EXCLUSIVE 工具并发调用串行、同 requestId 只执行一次、沙盒超时被杀（integration）。

### S9 任务板 / 用户决断 / 基础 API（E1）
- 任务板：`task_item`（标题、状态 PENDING/RUNNING/DONE/FAILED/STRUCK、replaced_by、来源、显示样式）+ `task_event`（操作日志）。日常只允许四种操作：`complete`、`fail`、`add`、`strikeAndReplace`；`restructure()` / `archiveCompleted()` 需要 `UserConversationToken`（只在用户对话中签发）。四种操作有不同 `displayStyle`（done=check、failed=red-x、added=new-badge、struck=strikethrough+arrow）。
- 决断：`user_decision`（问题、选项、上下文、发起者、状态、答复）；agent 阻塞等待或继续其他工作。
- API：`/api/monitor/stream`（SSE）、`/api/monitor/events`、`/api/monitor/stats`、`/api/usage`、`/api/memory/graph`、`/api/workspace/files`、`/api/tasks`、`/api/decisions`、`/api/safety/policy`、`/api/health`；统一错误体（ErrorCode → HTTP）。
- 验收：非对话上下文调用 restructure 被拒；SSE 能收到事件；错误映射正确。

### S10 主 agent（第 2 波 F）
- 内部议会：`Planner`、`Coordinator`、`StandardsCommittee`（务实派/严格派/红队）；重要决策（创建/删除 agent、改标准提案、自我编辑、拓扑变更）需投票，投票规则（多数/一致/加权）存基因组可进化。
- 准备阶段：项目会话、文件上传（存工作区）、联网查证（You.com Search API，若无 key 则只抓取用户给的 URL）、生成设计稿（目标、评分标准、train/validation/held-out 划分、预期）交用户审阅。
- 长按展开：`POST /api/project/{id}/deploy` → 标准与 held-out 交裁判锁定 → 创建初始团队 → 启动拓扑。
- 聊天模块：Decision 分诊（read/progress/general → 直接答；architecture/complex → 转主 agent），只读，共享主 agent 记忆。
- 验收：端到端：创建项目 → 对话 → 设计稿 → 展开 → 子 agent 运行并产生监控事件。

### S11 进化引擎（第 2 波 G）
- 循环：在 train 上运行 → 裁判评分 → LLM 复盘 → 提出变异（个体：节点/提示词/工具/记忆；团队：拓扑）→ 编辑预算（RRSI：每候选最多 k 个改动，k 随代数退火）→ 安全审查 → validation 评估 → 关卡（提升 > 噪声阈值 且 无类别退步 且 成本 ≤ 倍数 且 无安全违规）→ 保留（激活）或回滚（标记 ROLLED_BACK，留档）。
- 多目标多进化树：`objective`、每个谱系对各目标的匹配度；废案保留为垫脚石。
- 证据链：`evolution_decision`（父代、改动 diff、原因、标准版本、新旧分数、决定、裁判意见）。
- 最终：held-out 上初代 vs 当前代对比（由裁判执行）。
- 验收：伪评分器下"更好的变异被保留、更差的被回滚"；编辑预算生效；held-out 内容不泄露。

### S12 集成与演示（第 2 波）
- `mvn -Pintegration test` 全绿；`DemoScenario`：一个可客观评分的科研任务（主课题：基因组调控元件分类，见 `docs/DESIGN.md` §22）跑若干代并产出 before/after。
- README（英文）：如何运行、架构、赛中新写说明、所用第三方。

### S13 前端（后续独立阶段，本计划不实现）

### S14 硬件 / 外部软件操作（W1，`device`，V16）
- 设备注册表：HARDWARE / SOFTWARE / BROWSER / DATABASE / SERVICE；驱动按设备标准选择：`simulated`（演示用虚拟仪器）、`http`（REST 控制的设备或软件）、`cli`（本地软件命令行，参数白名单）、`serial`（jSerialComm 串口仪器）。
- 获取操作权：子 agent 由主 agent 指派；`DEVICE_CONNECT` 永远 ESCALATE → 用户通过 DecisionService 同意后生成带期限的授权（device_grant）；每条命令 `DEVICE_COMMAND` 过安全审查（设备规格中的命令白名单 / 数值范围为硬规则）。
- 每个已授权设备以 `device:<id>` 身份注册为 LabTool，复用并发策略、幂等、超时、权限与监控；默认 EXCLUSIVE。
- 设备在画布上有图标（见 S15）。验收：未获同意的设备不可调用；越界命令被拒；并发命令串行。

### S15 图标工作室（W2，`visual`，V17）
- 预制动画 SVG 图标（浏览器、数据库、终端、Python、向量库、知识库、GPU、显微镜、移液器、传感器、机械臂、串口设备、Web 搜索、裁判/安全员、主 agent、子 agent），风格参考 hairline，用 taste-skill 做美化准则。
- agent 可生成新图标：版本化风格指南 + 提示词（可进化）→ LLM 生成 SVG → SVG 净化器（去 script / 事件属性 / 外链 / foreignObject，限尺寸，仅允许 SMIL/CSS 动画）→ `UI_ASSET_CHANGE` 审查 → 版本化保存并绑定到实体（agent / 工具 / 设备）。

### S16 需求复核补漏（W3）
- 项目文件夹：项目 `rootFolder` 作为 `WorkspaceArea.PROJECT`（默认只读；写入走 `PROJECT_FILE_WRITE` 审查）。
- agent 自写代码模块：进化 / 主 agent 可 `CREATE_CODE_MODULE`（Python 源码写入工作区 → `CODE_MODULE_CREATE` 审查 → 注册为实验室工具 + 模块目录条目 → 可作为 LAB 节点复用）。
- LLM 节点输出契约：基因组可声明输出 JSON Schema，LLM 节点有 schema 时走 `chatStructured`（校验 + 3 次重试）。
- 用户对话期间主 agent 可重构任务板（对话令牌在聊天回合内签发）。
- 前端所需聚合 API：`/api/agents/{id}`（基因组、节点、每节点耗时与每分钟调用）、`/api/canvas/{projectId}`（agent 层级、拓扑边、工具 / 实验室 / 设备、权限、近期消息、图标）。
- 部署后 `design_doc` 中的 held-out 期望值替换为计数；补齐缺失的子包 README。

### S17 无 AI 验证（W4）
- 端到端测试改用独立库 `mobiuslab_e2e` 与临时 Qdrant collection / MOBIUS_HOME；开启团队进化并覆盖其保留与回滚路径；Crusoe / Decision 请求体与官方示例格式的契约测试；对运行中服务的 API 冒烟脚本（含 SSE）。

### S18 初始知识图谱与技能库（K，`knowledge`，V18）
- 用户澄清：agent 不是完全从 0 开始，而是具备通用的科研、编程、规划能力，并会使用平台的全部功能；这些能力以**初始知识图谱 + 技能**形式提供（Obsidian 笔记，按需检索），不塞进提示词。
- 种子：平台使用手册（每个功能一篇笔记，双链成图）+ 通用技能（科研方法、实验设计、统计与评估、编程与调试、规划与拆解、自我批判、文献/数据检索、安全使用工具/设备）。领域知识不预置。
- `SkillLibrary`：版本化、可检索、可被 agent 提出新版本（安全审查）、记录使用次数与成功率；子 agent 默认节点图在 LLM 节点前检索相关技能。

### S19 准备阶段增强（P，`master`）
- 准备阶段流程：整理资料 → 联网检索 → 设计 → **自我反驳**（红队提出不同观点）→ **备选方案**（2–3 个）→ **试跑**（在少量 TRAIN 样本上快速尝试各方案）→ 预测结果 → 交用户审阅。
- 准备阶段用户也可让主 agent 修改 UI（提前展示数据呈现方式），走 S20。

### S20 UI 扩展（U，`uiext`，V19）
- agent 只能写 `frontend/src/extensions/<id>/`；核心 UI（安全、对话框、设置）受保护；变更先在暂存区预览 → 无头浏览器截图 → `FRONTEND_CHANGE` 安全审查（附截图）→ 应用（Vite 热更新）；每个版本可回滚；截图不可用时失败即上报用户。

### S21 演示用模拟硬件（H，`device`）
- 基因分析：测序仪/基因分析仪（读取样本序列数据）、样本处理机械臂（板位占用与碰撞检查）、qPCR；视觉神经：视觉刺激显示器、双光子钙成像显微镜（方向调谐的合成荧光数据）、电生理放大器（尖峰序列）。数据确定性合成、含可发现的结构。对应动画图标。
- 修复：子 agent 获设备授权后 LAB 节点可调用 `device:<id>`（权限策略读取有效授权），整链测试。

### S22 演示故事所需后端补齐（B1–B3）
- 研究员身份与跨设备：`X-Mobius-Researcher`、每人聊天历史、AI 知道谁在说话（PERSON 记忆）、实验室节点注册/心跳、在线客户端列表、局域网访问与 CORS。
- 安全事件分级：INFO/WARN 提醒主 agent；CRITICAL 暂停整个项目（拓扑、触发器、进化、设备、LLM 全部阻断）→ 用户决断 → 恢复。
- 主题/排版可由 agent 提案（仅黑灰白、警告色不可改、对比度校验、安全审查）；节点/模块图标绑定；流水线向下游传递原始任务输入 `_input`。

### S23 前端（F0–F5）
- 遵循 `frontend/DESIGN.md` 与 `.claude/skills/`（hairline + taste-skill）；Vite + React + TS + React Flow + zustand + react-force-graph-3d。
- F0 基础：外壳、设计令牌、基础组件、数据层（Live/Demo 数据源）、演示控制 API `window.mobiusDemo`、预览服务。
- F1 无限画布；F2 agent 详情（内部节点图/数据流/进化树/版本拖拽对比/节点详情/议会）；F3 对话（多研究员）+ 安全员悬浮窗 + 警戒线 + 决断 + 任务板；F4 洞察页（用量/端口/第三方/设备/工作区/集群/技能/知识图谱 3D/准备阶段/长按部署/UI 提案）；F5 演示剧本与 mock 数据（`demo/video/STORYBOARD.md`）。

### S24 宣传片（3 分钟）
- 用 Playwright 录制 `?demo=film`，按分镜生成 1920×1080 视频；剪辑与字幕在后续阶段。

## 6. 风险与未决问题

| 风险 | 对策 |
|---|---|
| 剩余时间约 5 小时，范围为平台级 | 第 1 波 7 个并行 worker；第 2 波 2 个；契约先行 |
| 尚无 `CRUSOE_API_KEY` / `TYPESAFE_API_KEY` | 单测全部用假 HTTP 服务器；拿到 key 后再做真实冒烟 |
| 现场 demo 需要可见界面，但前端被安排在后续 | 后端完成后立刻开始前端阶段 |
| 嵌入模型不可用 | HashingEmbedder 默认，接口可换 |
| 演示课题数据集与评分函数未定 | S12 前需要用户确认（`docs/DESIGN.md` 提到的 `RESEARCH_TOPICS.md` 尚不存在） |
