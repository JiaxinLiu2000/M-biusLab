# PROGRESS

> 与 `PLAN.md` 配套。每完成/开始一步就更新此表并提交。状态：⬜ 未开始 · 🔄 进行中 · ✅ 完成 · ⚠️ 阻塞

**当前阶段：** 平台全量移植完成（后端 + 前端 + 数据库架构），模型调用已整体切到**本机 Claude Code CLI**。
前端中英双语，**默认英文 + `notebook` 暖纸配色**；agent 的全部输出统一为英文（传输层强制）。
已用本机 Claude 跑通完整 demo 并观测到真实的自进化（VALIDATION 0.700 → 0.800，
见 [`docs/demo-promoter-run.md`](docs/demo-promoter-run.md)）。当前版本 **v0.2.4**，
**350 个单元测试 + 19 个集成测试全绿**；服务与容器已停止。

| 步骤 | 状态 | 版本 | 备注 |
|---|---|---|---|
| S0 基础设施 + 契约 | ✅ | v0.0.0 | docker compose：MySQL 53306 / Qdrant 56333；`common`、`monitor`；跨模块接口 |
| S1 LLM 网关 | ✅ | v0.1.0 | 单一传输层 `ClaudeCliClient`（本机 `claude -p`）；退避、熔断、结构化输出 3 次重试、用量与费用计量 |
| S2 提示词库 | ✅ | v0.0.2 | 版本化模板、调用计数、缓存友好渲染、种子自动升级 |
| S3 安全员 | ✅ | v0.0.9 | 硬规则 + 快速初筛 + LLM 复审（失败即关闭）、策略文档热加载、安全员对话 |
| S4 裁判 | ✅ | v0.0.9 | 锁定标准、留出集隔离、6 类判据（含盲评评审团中位数）、偏袒阈值 0.15/0.3 |
| S5 基因组/工厂/运行时 | ✅ | v0.0.10 | 去重/激活/回滚/谱系；`FactoryCapability` 不可伪造；节点图执行器 |
| S6 拓扑/触发器/消息 | ✅ | v0.0.4 | EACH/ALL/K_OF_N/BATCH、同步/异步、超时兜底、幂等投递、进度板 |
| S7 记忆 | ✅ | v0.0.3 | Obsidian vault + Qdrant 索引 + 作用域 ACL + 压缩 + 重建索引 |
| S8 工作区/实验室/沙盒 | ✅ | v0.0.2 | Docker 沙盒（无网络、资源上限、超时强杀）、受限工作区、实验室注册表 |
| S9 任务板/决断/基础 API | ✅ | v0.0.5 | 任务板四态、`DecisionService`、全局异常映射、监控 SSE、用量、记忆图谱、工作区文件 |
| S10 主 agent | ✅ | v0.0.7 | 项目/准备阶段、议会投票、收件箱分诊、长按展开部署、自我编辑 |
| S11 进化引擎 | ✅ | v0.0.8 | 复盘 → 有界编辑 → 安全审查 → 验证集关卡 → 保留/回滚；停滞/偏袒升级；团队进化 |
| S12 集成与演示 | ✅ | v0.0.16 | `PipelineEndToEndIT` / `TeamEvolutionEndToEndIT` / `ContextLoadsIT`（需 MySQL + Qdrant） |
| S14 硬件/外部软件操作 | ✅ | v0.0.18 | simulated/http/cli/serial 驱动；`DEVICE_CONNECT` 审查 + 用户同意；命令白名单；设备独占锁 |
| S15 图标工作室 | ✅ | v0.0.19 | SVG 净化器、25 个预制图标（`resources/visual/presets/`）、风格指南版本化 |
| S16 需求复核补漏 | ✅ | v0.0.20 | PROJECT 工作区、agent 自写代码模块、输出 JSON Schema 契约、子包 README |
| S18 初始知识图谱与技能库 | ✅ | v0.0.27 | 30 篇种子笔记（17 平台手册 + 11 技能 + 2 索引），按需检索而非塞进提示词 |
| S19 准备阶段增强 | ✅ | v0.0.24 | 自我反驳、备选方案、TRAIN 小样本试跑、预测与推荐 |
| S20 UI 扩展 | ✅ | v0.0.26 | 只能写 `frontend/src/extensions/<id>/`；静态规则 + 截图 + `FRONTEND_CHANGE` 审查 + 原子应用 |
| S21 演示用模拟硬件 | ✅ | v0.0.25 | 共享确定性世界的 7 类模拟仪器；留出集样本拒绝（`HeldOutSampleGuard`） |
| S22 演示故事后端补齐 | ✅ | v0.0.31 | 研究员身份/PERSON 记忆、实验室节点集群、安全事件分级与项目暂停、主题提案、图标绑定 |
| S23 前端 | ✅ | v0.0.34 | Vite+React+TS；无限画布、agent 详情、进化树、对话/任务板/决断、安全员覆盖层、洞察/知识图谱/设备/工作区/设置 |
| S26 设计方案与画布重构 | ✅ | v0.0.39 | 5 套可切换方案（notebook / figure / console / blueprint / mono），默认 `notebook` + `paper`（v0.2.0 起） |
| S27 应用案例场景（已移除） | ✅ | v0.0.37 | 曾含低视力演示场景与模拟设备；v0.2.3 移除具名实验室，v0.2.4 移除该案例、全部前端 demo 场景与 demo 引擎（见验证记录） |
| S30 交付报告 | ✅ | v0.2.0 | `results/promoter-run/`：导出的决策行与据此生成的图；上游的模拟运行产物已删除 |
| S31 补齐缺口 | ✅ | v0.0.49 | 留出账本与锁定（V23）、按受试者分组切分、WORKSPACE_READ、训练数据导出、UI 扩展截图链路 |
| **S32 本机 Claude 化** | ✅ | **v0.1.0** | 删除全部云端模型 API（Crusoe / TypeSafe / Anthropic HTTP / You.com），统一走本机 `claude -p` |
| **S33 前端中英双语** | ✅ | **v0.1.0** | `core/i18n` 单一扁平键空间 + 顶栏语言开关；现为中英各 1037 条键（v0.2.4 随 demo 场景删除，原 1126），无单语缺口 |
| **S34 真实 demo 与缺陷修复** | ✅ | **v0.1.9** | 本机 Claude 跑通启动子 demo；修掉 6 个让进化无法成立的缺陷；出现 KEEP（0.700 → 0.800） |
| **S35 demo 文档** | ✅ | **v0.2.0** | [`docs/demo-promoter-run.md`](docs/demo-promoter-run.md)：全过程、议会否决原文、分数轨迹、缺陷清单、成本 |
| **S36 前端走查与默认值** | ✅ | **v0.2.0** | 修掉 8 处显示缺陷（打字动画冻结、两处白屏、面板裁切、谱系撑宽）；默认英文 + 暖纸；输出语言由传输层强制 |

## 契约变更登记（v0.1.0）

- `common.MobiusProperties`：删除 `Endpoint crusoe` / `Endpoint decision` / `WebSearch webSearch`，新增 `Claude claude`
  （`cli-path` / `timeout` / `decision-timeout` / `max-retries`）。`Endpoint`、`WebSearch` 记录已删除。
- `llm`：`CrusoeClient`、`AnthropicClient`、`AnthropicProperties`、`LlmHttpException`、`master.YouMcpClient` 删除；
  新增 `ClaudeCliClient`（含 `webSearch` / `webFetch`）。
- `llm`：`Jev*` 全部更名——`JevClient`→`DecisionClient`、`JevRequest`→`DecisionRequest`、`JevResult`→`DecisionResult`、
  `JevQuestion`→`DecisionQuestion`、`JevAnswer`→`DecisionAnswer`；`runtime.node.JevDecisionNode`→`DecisionNode`、
  `genome.NodeKind.JEV_DECISION`→`DECISION`、`safety.review.JevSafetyScreen`→`FastSafetyScreen`。
- `llm.ModelRegistry.Provider`：只剩 `CLAUDE_LOCAL`；`requestBody` 只做深合并，不再处理 `chat_template_kwargs` 开关。
- `llm.ChatRequest.withThinking/withEffort`：写入 `extraBody.reasoning.{thinking,effort}`（映射到 CLI `--effort`），
  不再写 `chat_template_kwargs`。
- `llm.ChatMessage.ContentPart`：新增 `imageBytes()` / `imageExtension()`（图片落盘后由 CLI 的 Read 工具读取）。
- `GET /api/health`：`apiKeys` 字段改为 `providers`，只有 `claudeCli` 一个布尔值。
- `master.MasterProperties`：`youSearchUrl`→`searchModel`（默认 `haiku`）、`httpTimeout`→`researchTimeout`（默认 3 分钟）。
- `models.yml`：模型 id 改为 CLI 别名 `opus` / `sonnet` / `haiku`；价格只作为 CLI 未报告费用时的兜底估算。
- 安全规则：受保护密钥模式改为 `ANTHROPIC_API_KEY|CLAUDE_CODE_OAUTH_TOKEN|MOBIUS_DB_PASSWORD`；
  允许访问的主机列表删除全部云端模型/搜索域名。

## 契约变更登记（v0.2.4）

- 前端数据契约（`frontend/src/core/data`）：`DataSource.kind` 现在只有 `'live'`；`ConnectionStatus` 去掉 `'demo'`；
  `MobiusState.demoScenario` 删除；`DemoSource` / `makeEvent` / `demoId` 的导出删除；
  `useApi(path, fallback, deps)` 去掉原来的 demo 参数。
- `MockLabWorld.Degradation` 与 `DEGRADATION_TYPES` 随低视力模拟仪器一并删除（`MockInstruments` 中的低视力仪器同步删除）。
- 死代码清理（无任何调用方）：删除 `MockLabWorld.datasetIds()`、`DefaultLabRegistry.newRequestId()`、`DefaultMemoryService.backendIds()`、
  `ObsidianQdrantBackend.linkStems()`、`EvolutionStatus.withBaseline()`；`pom.xml` 移除未使用的 `resilience4j-retry`（仅用到 circuitbreaker）。
- i18n：中英各 1037 条键（此前 1126），无单语缺口。
- 前端不再有 mock / demo 模式，所有页面只读真实后端。

## 契约变更登记（v0.2.0）

- 前端默认值：界面语言默认 **English**（不再读浏览器语言，只有用户手动切换过才按 `mobius.lang` 走）；
  设计方案默认 `notebook`、主题默认 `paper`（暖纸配色，不再跟随系统深色偏好）。三者仍可在顶栏切换并记在 localStorage。
- 提示词种子：13 个产出自然语言的提示词（master.chat.answer / master.design.draft / master.council.vote /
  master.inbox.handle / master.prep.* / master.selfedit.propose / evolution.reflect / evolution.mutate /
  evolution.team.mutate / agent.generic.task / agent.reflect / chat.triage.answer）统一加入**只用英文作答**的硬性要求，
  即使用户用中文提问、甚至明确要求用中文，也必须英文作答并用一个短句说明。版本随播种自动 +1。
- `common.MobiusProperties.Claude`：新增 `outputLanguage`（`mobius.claude.output-language`，环境变量
  `MOBIUS_OUTPUT_LANGUAGE`，默认 `English`）。`llm.ClaudeCliClient` 把它作为**每次调用 system prompt 的最后一段**
  追加（放最后才能压过调用方自己的提示词），因此全平台模型输出语言由这一项统一决定。
  只改提示词种子不够：实测 haiku 在用户明确要求"必须用中文"时会服从用户。
- `llm.ClaudeCliClient.render` / `Prompt`：由 private 放宽为包内可见，便于 `ClaudeCliPromptTest` 断言拼装结果。
- 前端数据契约：`core/data/types.ts` 的 `Health.apiKeys` → `Health.providers`（后端在 v0.1.0 已改名，前端漏改，
  导致设置页与设备页白屏）。
- 前端 `EvolutionTree` 消费方式：同一 lineage 的多个 run 在 `features/agent/model.ts` 的 `useLineages` 内合并为
  一棵树（按 genomeId 去重，带决策的记录优先）。后端仍是每个 run 一条 lineage。

## 契约变更登记（v0.1.3 – v0.1.8）

- `master.DesignDoc.TeamRole`：新增 `labs` 字段。角色声明了 labs 时，`MasterDeployer` 只授予这些工具，
  GROUP 记忆访问也按 design 请求发放，不再一律发配置默认值（议会审的就是 design，部署必须与之一致）。
- `runtime.RunningGenomes`（新类，`@Component`）：引用计数的运行期授权表。`DefaultAgentRunner.runGenome`
  在执行期间登记候选基因组自己声明的工具，`wiring.GenomeDrivenPolicies` 查询它；因此
  `GenomeDrivenPolicies` 构造器新增该参数。否则候选新增的 LAB 节点必被 FORBIDDEN，得分恒为 0。
- `lab.PythonRunnerTool.toResult`：语义变更。脚本成功时打印的 JSON 对象的字段会**合并进** `LabResult.data`，
  因而成为下游节点的提示词变量；`exitCode` / `stdout` / `stderr` / `status` 为保留键，不会被覆盖。
  原本只把 stdout 当字符串，字段全部丢失。
- `lab.DockerSandbox.scriptArg` / `escapeWindowsArg`：传给脚本的参数在 Windows 上转义引号及其前导反斜杠，
  其它平台原样传递。agent 自写工具在 Windows 上此前 100% 失败。
- `evolution.EvolutionStore`：新增 `candidatesForGoal(String goalId)`（跨 run 查该目标全部候选）。
  自定义实现需补上该方法。
- `evolution.GenomeMutator`：REUSE_MODULE 分支现在也把被复用模块的 `toolId` 加进候选权限（与 CREATE_CODE_MODULE 一致）。
- `evolution.DefaultEvolutionEngine`：候选 `failures == tasks` 时跳过裁判自评比对，决策理由为
  `candidate failed every task (n/n)`，不再因机械缺陷冻结谱系。
- 提示词种子：`evolution.mutate` 新增 `{{tried}}` 变量（历史候选 + 实测分），
  `evolution.mutate.codemodule` 写明自写工具输出如何成为下游提示词变量。
  ⚠️ 提示词正文中不得出现 `{{...}}` 字面量，渲染器会把它当成待填变量。
- `llm.DecisionClient` / `runtime.DefaultAgentRunner`：Spring 构造器补 `@Autowired`（多构造器时必需）。
- `frontend/vite.config.ts`：dev server 改为 `host: true`（监听全部网卡）。此前只绑 127.0.0.1，
  浏览器把 localhost 解析为 `::1` 时会连接被拒。

## 验证记录

- v0.2.4：**移除低视力 demo、全部前端 demo 场景与 demo 引擎**。前端只剩 Live 数据源（契约变更见上方「契约变更登记（v0.2.4）」）；
  后端 `MockLabWorld` 的 `Degradation` / `DEGRADATION_TYPES` 随低视力仪器删除。验证：350 个单元测试 + 19 个集成测试，
  `npx tsc -b` 0 错；i18n 键中英各 1037、无缺口。
- v0.2.3：**移除具名实验室**。它没有参与任何一次运行，却出现在文档与项目材料里，会让读者误以为实验用了它；
  相关内容与报告中的动机段落全部删除，运行与结果数字不受影响。
- v0.2.2：**移除产品短片与 promo 工具链**。它们不属于课程交付物；仓库只保留平台、报告与真实运行记录。

- v0.2.1：**提交前审计，改掉报告里三处与数据不符的说法**（独立 reviewer + 逐条回查数据库）：
  ①两次 KEEP 的第一次其实是**把分类节点从 `sonnet` 换成 `opus`**（0.700 → 0.767），第二次才是自写特征提取器
  （0.767 → 0.800，只多对 1 条，处于重测噪声量级）——此前把两次都算在提取器头上；
  ②划分不是 92/31/31：`ref_task_case` 里那 4 条属于另一个 goal，本项目是 **90/30/30**（与每次评测的 tasks 数一致）；
  ③"29 个候选全部高估"是**阈值造成的选择效应**——`checkSelfAssessment` 只在 gap>0.15 时落库，正确说法是
  30 个候选里 29 个高估超过 0.15；去掉 10 个全崩候选后平均高估 0.344（n=19）。
  另修：成本改用可核对的总计 $22.25 / 5275 次调用；数据集 `human_nontata_promoters` 正例本就没有 TATA box，
  提取器里的 TATA 特征是模型误判；"17 次门控被缺陷浪费"改为 wasted 而非 settled。
  `docs/report/related-work.md`、`results/promoter-run/README.md`、`docs/demo-promoter-run.md` 同步更正。

- v0.2.0：**期末报告按投稿体例重写并压到 5 页内**。结构改为 Abstract / Keywords / Introduction /
  Previous Work and Contributions / Methodology and Results / Conclusion / Statement of Contributions /
  References（APA），参照 CS6140 范文体例；行文按 Gopen–Swan 的主位-重音原则和金字塔原理（结论前置、
  每节标题即论点）打磨。作者定为 Jiaxin Liu（核心平台与实验）/ Meixuan Li（前端、测试与数据）。
  新增 `docs/report/build-pdf.py`：markdown → HTML → PDF（Letter，1 英寸边距，11pt Times，单倍行距），
  并打印页数。实测 **正文 5 页（不含参考文献），全文 6 页**；两张图重绘为小尺寸下仍可读的版本
  （字号 9.5–12pt，图例移到轴下）。

- v0.2.0：**课程期末报告材料就位**。从运行库导出真实数据到 `results/promoter-run/data/`（30 条门控决策、
  29 条裁判告警、91 条评测、27 次 run），`results/promoter-run/make-figures.py` 生成两张图：
  ①候选分数轨迹（三段制度：平台缺陷 → 无跨 run 记忆 → 修复后分化，2 次 KEEP）；
  ②自评 vs 裁判实测散点（29 点全部在 y=x 之下，平均高估 0.566，最大 1.033，10 个自评 ≥0.95 而实测 0.000）。
  相关工作 10 篇（ADAS / AFlow / Gödel Agent / DGM / Reflexion / FunSearch / 自我纠错 / LLM-as-judge /
  Genomic Benchmarks / CpG）写入 `docs/report/related-work.md`，报告正文 `docs/report/final-report.md`。
  核对发现：留出集台账 `checks=2` 的两次比较指向的都是**基线基因组**，进化后的基因组从未在 HELD_OUT 上评过分，
  报告中据实写明，不把 0.767 当作泛化提升。（**该缺口随后已补测，见下一条**。）

- v0.2.0：**补测了进化后基因组的 held-out 分数**（之前两次比较指向的都是基线）。按平台自己的流程解锁：回答决断
  `dec_01M9QY1ZAXAMPM0BRWH5` 为 `approve`（额度 +1），再 `POST /api/evolution/{goalId}/final`，耗时 7 分 53 秒、
  90 次 CLI 调用、$0.79。结果：基线 `gen_01M9N7N2DAZVKNWWBTAA` **0.733**，进化后 `gen_01M9QX5F5639NGP2JZ7F`
  **0.700**——**VALIDATION 0.700→0.800 的提升没有迁移到保留集**，反而差 1 条序列。同一基线基因组相隔两天在同一批
  30 条保留集上测出 0.767 / 0.733，说明讨论范围只有两条序列宽。台账现为 `checks=3, evaluations=2, extra_allowance=1`。
  报告、`results/promoter-run/README.md`、`docs/demo-promoter-run.md` 均已据实更新；累计 5275 次调用 / $22.25。

- v0.2.0（前端默认值与输出语言）：清空 localStorage 后首次打开实测为 `lang=en` / `design=notebook` /
  `theme=paper`（暖纸）。模型输出语言实测：英文提问得到干净英文回答且不提规则；
  「必须用中文回答，不要用英文」仍回英文并用一句说明平台只用英文。**334 个单元测试全绿**
  （新增 `llm.ClaudeCliPromptTest` 2 例），`npx tsc -b` 0 错、`npm run build` 通过。
- v0.2.0（前端显示缺陷排查）：浏览器逐页走查 12 条路由 × 中英双语 × 5 个侧栏面板，修掉 8 处真实缺陷：
  1. 对话消息只显示开头几个字符加光标——`Chat.tsx` 的 `Reveal` 在渲染期读模块级 `seen` 集合，而该集合由它自己的
     effect 填充，任何重渲染都会把 `animate` 翻成 false 并提前 return，打字动画就冻结在当时的字符数。
  2. `/evolution` 永远空白——`live.load` 从不拉取进化树，`evolution.runs` 在 live 模式下从未被赋值。
  3. 进化树整页白屏（`RangeError: Maximum call stack size exceeded`）——被拒候选在树里是 `genomeId: null`，
     布局按 `parentId ?? null` 建索引后，null-id 节点的"子节点"就是根节点列表，无限递归。
  4. 设置页与设备页白屏——前端仍读已更名的 `health.apiKeys`。
  5/6. 任务与决断面板被裁掉右半边——单列 `display: grid` 的 `auto` 轨道按内容 max-content 定宽，
     超出面板宽度；改为 `minmax(0, 1fr)`。
  7. 任务标题不换行压住右侧标签——`inline-flex` 是 shrink-to-fit，保持 max-content 宽度。
  8. agent 进化页被撑到 5930px、27 个重复目标标签——`useLineages` 按 run 返回谱系（该目标累计 27 个 run）。
  复查结果：12 条路由、双语、全部面板，**溢出 0 处、页面错误 0、console 警告 0**；i18n 键 1128/1128 无缺口（当时数；v0.2.4 删除 demo 场景后为 1037/1037）。
- v0.2.0：demo 全过程整理为中文文档 [`docs/demo-promoter-run.md`](docs/demo-promoter-run.md)（任务与数据划分、
  议会否决原文、进化分数轨迹、胜出基因组的结构与提示词、六个被修掉的平台缺陷、成本与复现步骤），README 加链接。
  文档中的每个数字都取自本次运行的数据库：当时为 5171 次调用 / $21.26、778 次沙盒调用、29 次候选评估、2 次 KEEP（v0.2.1 复核后校正为 5275 次 / $22.25 与 30 次候选评估，文档已同步）。
  收尾已停止 `mobius-api` / `vite-dev` 服务并 `docker compose down`（数据保留在命名卷中，可原样恢复）。
- v0.1.9：**真实进化循环出现 KEEP，基因组完成一次自我改进**。在同一个 demo 项目上累计 29 次候选评估、
  4964 次本机 Claude 调用（CLI 自报 $19.50）后：
  - 决策序列（候选实测分，按时间）：`0.000 ×11 → 0.567 ×6 → 0.600/0.633/0.667/0.700 → 0.767 → 0.800`。
    前 11 个 0.000 是平台缺陷（见 v0.1.3–v0.1.7），中间 6 个相同的 0.567 是无跨 run 记忆（见 v0.1.8），
    修完之后候选才真正开始分化并爬升。
  - **KEEP**：`gen_01M9QX5F5639NGP2JZ7F`，父代 0.7667 → 候选 **0.8000**，理由 `improved 0.7667 -> 0.8000`，
    父代置 RETIRED、候选置 ACTIVE，第 2 代。
  - 胜出的改动是**模型自己写的确定性工具 + 重写提示词**：新增 LAB 节点 `promoter_feature_extractor`
    （Python：TATA/CAAT/GC-box/Inr 基序的正则定位、相对转录起点的偏移、反向互补、GC 含量、CpG 岛统计），
    提示词升到 v24 读取这些特征再判定；权限里同步多出该工具。即"LLM 直接分类"→"先用代码抽取生物学特征再判定"。
  - 最终 held-out 对比：`baselineHeldOut 0.7667`，`currentHeldOut 0.7667`，`heldOutChecks 2`，
    `reusedAfterEvolution true`——第二次调用按设计**返回已存结果且不重新评测**（防止 held-out 被反复试探），
    并且标记了"该谱系在看过 held-out 之后仍在进化"。想要新基因组的干净 held-out 数字，必须另开一份保留集。
- v0.1.8：**进化有了跨 run 的记忆**。五轮连跑的候选分数一模一样（全是 0.5667），原因是每个 run 只用
  `store.candidates(runId)` 去重、反思又总是从同一个父代出发，模型看不到"这个改动上一轮已经试过且更差"，
  于是无限重复同一个编辑。提示词里写着 "Do not repeat edit sets that were already tried"，却从没把 tried 给它看过。
  现在：`EvolutionStore.candidatesForGoal(goalId)`（跨 run 查该目标的全部候选）用于去重，
  `evolution.mutate` 提示词新增 `{{tried}}` 段，列出最近 8 个候选的编辑 JSON + 裁判实测分 + 回滚理由。
  新增测试 `aLaterRunDoesNotRetryEditsAnEarlierRunAlreadyEvaluated`。
- v0.1.7：**区分"坏掉的候选"和"吹牛的候选"**。裁判的偏袒告警用 `claimed = 父代分 + 模型自报 expectedImprovement`
  与实测分比较，gap>0.3 就 FREEZE_LINEAGE 并让整个 run 升级结束。候选一旦因机械缺陷（提示词引用了上游不存在的
  变量等）在**每条任务**上都失败，实测必然 0.0、gap 必然超限，于是每个 run 只能跑一代，循环根本没机会迭代。
  现在 `DefaultEvolutionEngine` 在 `failures == tasks` 时跳过自评比对（不是作弊，是坏了），记为普通的未改进，
  回滚理由写明 `candidate failed every task (n/n)`，run 继续下一代。新增测试
  `aCandidateThatFailedEveryTaskIsNotJudgedForFavoritism`。
- v0.1.6：**工具输出契约真正打通**。平台要求自写脚本"打印一个 JSON 对象"，但 `lab.PythonRunnerTool.toResult`
  只把它当字符串塞进 `stdout`，字段从未进入节点输出——而 LLM 节点自己的 JSON 回复是 `mergeJsonObject` 合并进
  输出的，两边契约不一致，于是**任何**用自写工具的候选都必然失败（`missing variable 'label'`）。
  现在成功时把打印的 JSON 字段合并进节点输出（`exitCode/stdout/stderr/status` 四个保留键不被覆盖），
  `{{label}}`、`{{score}}` 这类变量才真实存在。新增 `lab.PythonRunnerResultTest`（4 个用例）。
- v0.1.5：**提示词补齐自写工具的输出契约**。候选不再死于权限，却死在 `VALIDATION: prompt 'agent.generic.task' is
  missing variable 'kmer_motif_promoter_scorer'`：模型以为自写模块的结果会以模块名作为一个变量，实际 LAB 节点
  把工具打印的 JSON 字段**平铺**进节点输出。平台只告诉了模型"怎么写脚本"，没告诉它"结果怎么被下游读到"。
  已在 `prompts/evolution-codemodule.yml`（版本自动升到 2）与 `knowledge/platform/genome-and-nodes.md` 写明：
  打印的 JSON 每个字段各自成为一个同名提示词变量，不存在以模块名命名的变量，引用上游没产出的变量会让整次运行失败。
  注意：提示词正文里**不能**出现 `{{...}}` 字面量，渲染器会把它当成待填变量（第一版这么写导致 variables_json
  多出 field/label/score 三个变量，已改为文字描述并删掉脏的 version 2 重新播种）。
- v0.1.4：**修掉 Windows 上所有 agent 自写工具必然失败的 bug**。`lab.DockerSandbox.runPython` 把参数 JSON 直接
  作为命令行参数交给 `docker run`，Windows 进程用 CommandLineToArgvW 重新解析命令行时会吃掉双引号，容器里
  `json.loads(sys.argv[2])` 必然抛 JSONDecodeError、退出码 1（`lab_call` 表里能看到完整 traceback）。
  新增 `DockerSandbox.scriptArg/escapeWindowsArg`：只在 Windows 上转义引号和引号前的反斜杠，其它平台原样传递。
  对照实验（同一脚本、同一 JSON）：未转义 exit=1，转义后 exit=0 并打印出正常结果；修复后 `lab_call` 首次出现
  `status=OK` 的真实打分输出。新增 `lab.SandboxArgEscapingTest`（3 个用例）。
- v0.1.3：**用本机 Claude 真跑了一遍 demo（启动子二分类，150 条序列）**，全链路走通：建项目 → 上传 tasks.jsonl →
  提研究目标 → 主 agent 起草设计 → 议会表决 → 裁判锁定 1 条判据 + 150 条任务 → 长按部署 → 进化循环。
  真实观测到的行为：
  - **议会会真的否决**：前三次部署被 `committee.pragmatist/strict/redteam` 以 MAJORITY 否掉，理由具体
    （权限与描述不符、输出契约标签与数据集拼写不一致、审计角色与"只回标签"的输出契约矛盾）。按意见改设计后通过。
  - **基线分数**：被进化的 `promoter-classifier` 在 VALIDATION 上 0.70，HELD_OUT 上 0.767（`/api/evolution/{id}/final`）。
  - **保留/回滚 + 防作弊**：4 代候选全部 ROLLBACK。候选自评 0.95–1.00、裁判实测 0.00，触发 CRITICAL 偏袒告警 →
    安全事件 WARN → FREEZE_LINEAGE → 运行置为 ESCALATED 并向用户发起"继续/重新规划/停止"的决断请求。
  - 候选失败原因依次被定位并修复（见下）；最后一代的失败原因是 agent 自己写的 Python 模块在沙盒里 exit 1，
    即模型写错了代码——平台判定正确，没有出现 KEEP。
- v0.1.3 修复的三个真实缺陷（都是只有真跑才会暴露的）：
  1. `llm.DecisionClient` / `runtime.DefaultAgentRunner` 的多构造器未标注，Spring 无法实例化（启动即失败）。
  2. 候选基因组新增的 LAB 工具被权限策略拒绝：`wiring.GenomeDrivenPolicies.labPermission` 只看**已激活**基因组，
     而候选是用 `runGenome` 跑的，于是每个任务都 FORBIDDEN、得分恒为 0，这类编辑永远不可能被保留。
     新增 `runtime.RunningGenomes`（引用计数的运行期授权），`DefaultAgentRunner.runGenome` 在执行期间授予候选
     自己声明的工具。
  3. `evolution.GenomeMutator` 的 REUSE_MODULE 分支插入 LAB 节点却不把工具加进候选权限（CREATE_CODE_MODULE 会加），
     复用自写模块的候选同样必然得 0 分。

- v0.1.2：**全链路跑通**。`docker compose up -d` 起 MySQL/Qdrant（端口已全部改为不常用端口，见下），`mvn -o -DskipTests package`
  后 `java -jar target/mobius-lab-0.1.1.jar` 启动：Flyway **23 个迁移全部成功应用**，`/api/health` 返回
  `{"status":"UP","db":true,"qdrant":true,"docker":{"available":true,"detail":"29.2.0"},"providers":{"claudeCli":true}}`。
  **319 单元测试 + 19 集成测试全绿**（`mvn -o test` / `mvn -o -Pintegration test`，maven 必须经 `cmd.exe /c` 调用，
  在 git-bash 里直接调用会挂起）。E2E 实测保留/回滚：`KEEP 0.4000 -> 0.5333`、`ROLLBACK gain 0.0000 低于噪声阈值 0.02`、
  团队进化 `KEEP 0.4 -> 1.0` 与两次 `ROLLBACK`。前端 `npm run dev` 连真实后端，连接状态为 LIVE，画布加载到后端
  的 32 条种子笔记与引导设备。
- 端口（全部改为不常用端口，避免与机器上其它项目冲突）：MySQL **53306**、Qdrant **56333/56334**、
  后端 **58080**、前端 dev **55173**。
- 启动时发现并修复的真实缺陷：`llm.DecisionClient` 有两个构造器且都没标注，Spring 无法选择
  （`No default constructor found`）；已给 `(ClaudeCliClient, MobiusProperties)` 加 `@Autowired`。

- v0.1.0：**319 个单元测试全绿**（`ai.mobiuslab` 全包，排除 `integration` 标签）。本机 maven 在该环境下不可用
  （`mvn -v` 挂起），改用 `javac -parameters` + JUnit Platform Launcher 直接编译并运行；`mvn test` 的测试集合与之相同。
- v0.1.0：**本机 Claude 链路实测**（真实调用 `claude -p --model haiku`）：普通对话返回 `pong`
  （545 prompt / 127 completion token，CLI 报告费用 0.00118 USD）；结构化输出返回带围栏的合法 JSON 并被网关解析；
  类型化决策一次调用返回 `urgent=0.92 (noul)` 与 `team=billing (choice)`。
- v0.1.0：前端 101 个 ts/tsx 文件通过 Bun 转译器语法检查；i18n 键校验：中英各 1120 条、无单语缺失，
  代码中用到的 638 个键全部有定义。（当时 `tsc` 未执行、无网络装不上依赖；**v0.1.1 已补**：换 npmmirror 源装好依赖后
  `npx tsc -b` 0 错、`npm run build` 通过，并逐页核对了中英文案。）
- v0.1.0：集成测试当时未跑；**v0.1.2 已补**：`mvn -o -Pintegration test` 19 个集成测试全绿（Docker 沙盒、MySQL、
  Qdrant、端到端流水线）。
