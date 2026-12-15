# Demo 全记录：启动子二分类的一次真实自进化

本文记录 Möbius Lab 在**本机 Claude CLI**（无任何云端 API）上跑通的一次完整 demo：从建项目、议会审查、部署，到进化循环产出一个比初始版本更好的基因组。文中所有数字都来自这次运行的数据库与日志，没有占位或估算。

- 运行时间：2026-12-12 13:31 — 2026-12-13 15:10
- 项目：`prj_01M9N766ZYS7ZZX8YT3R`
- 被进化的 agent：`agt_01M9N7KYJPV3FQ45P8HB`（`promoter-classifier`）
- 代码版本：v0.1.0 → v0.1.9（过程中修掉 6 个只有真跑才会暴露的缺陷，见[第 6 节](#6-过程中修掉的平台缺陷)）；本文写于 v0.2.0

## 1. 任务与数据

判别 251 bp 的人类 DNA 片段是**启动子（promoter）**还是**非启动子（non_promoter）**，数据取自 Genomic Benchmarks。
`demo/promoters/tasks.jsonl` 共 150 条，由裁判（referee）锁定后划分为：

| 划分 | 条数 | 用途 |
|---|---|---|
| TRAIN | 90 | 反思步骤看失败案例 |
| VALIDATION | 30 | 每代候选的实测打分 |
| HELD_OUT | 30 | 只在最终对比时使用，受台账保护 |

锁定的评分判据（`ref_goal_spec`，SHA `348fe616…`）：

```json
{"id":"label_exact_match","kind":"EXACT","weight":1.0,
 "config":{"field":"label","allowedValues":["promoter","non-promoter"],
           "aliases":{"0":"non-promoter","1":"promoter","non_promoter":"non-promoter"},
           "caseInsensitive":true,"trim":true,"onParseFailure":0},
 "noiseThreshold":0.02}
```

即**精确标签准确率**：规范化后逐字符比对，解析不出标签记 0 分。`noiseThreshold 0.02` 表示提升小于 2 个百分点视为噪声，不算改进。

## 2. 建项目 → 发目标 → 设计 → 议会审查

主 agent（`master-prj_…`）收到研究目标后起草团队设计（`design_doc`），交给内部议会表决。议会共 11 次决策，**5 次否决**：

| 决策 | 类型 | 结果 |
|---|---|---|
| `cdec_01M9N78VAE…` | CRITERIA_LOCK | APPROVED |
| `cdec_01M9N793WB…` | CREATE_AGENT | **REJECTED** |
| `cdec_01M9N7AGQD…` | CREATE_AGENT | **REJECTED** |
| `cdec_01M9N7AQPF…` | CREATE_AGENT | **REJECTED** |
| `cdec_01M9N7CEQF…` | CREATE_AGENT | APPROVED |
| `cdec_01M9N7DVKK…` | CREATE_AGENT | **REJECTED** |
| `cdec_01M9N7KSTF…` | CRITERIA_CHANGE | APPROVED |
| `cdec_01M9N7M4WB…` | CREATE_AGENT | APPROVED |
| `cdec_01M9N7NE2D…` | CREATE_AGENT | **REJECTED** |
| `cdec_01M9N7QPMK…` / `cdec_01M9N7R62G…` | TOPOLOGY_CHANGE | APPROVED |

否决理由是模型真实写出来的，不是模板。两条原文（`council_vote.rationale`）：

> **committee.pragmatist**：创建该分类 agent 本身合理，但权限过宽：处理 DNA 序列不需要 `vision.describe` 和 `web-search`，`web-search` 还与 `network:false` 相矛盾；被演化的分类器直接访问 `dataset-store` 有读取 held-out 标签的风险。此外，描述中的标签写作 `"non-promoter"`，output contract 中却是 `"non_promoter"`……

> **committee.strict**：输出标签不一致：描述中为 `"non-promoter"`，Output contract 中却是 `non_promoter`，这会破坏锁定的评估解析。此外权限过宽：DNA 分类不需要 `vision.describe`，`web-search` 与 `dataset-store` 可能让 agent 接触到 held-out 标签，GROUP 记忆的 `READ_WRITE` 也超出了被评估对象的需要。

议会抓到的是**两类真问题**：标签拼写与锁定判据不一致（会让所有预测解析失败），以及权限越界（有泄漏 held-out 的通道）。按意见改了三轮设计（v1→v4）后才通过。

最终通过的设计 v4 是**单角色团队**（只有 `promoter-classifier`）。原因见[第 7 节](#7-已知限制)。

## 3. 部署

设计批准后由 `MasterDeployer` 创建 agent、团队与初始基因组 `gen_01M9N7N2DAZVKNWWBTAA`（第 0 代）：

```
INPUT → MEMORY_READ(skills) → LLM(agent.generic.task v1) → OUTPUT
```

权限按设计给出：`labs = [python-runner, dataset-store]`，`network = false`。

初始分数：**VALIDATION 0.700**，**HELD_OUT 0.767**。

## 4. 进化循环

```mermaid
flowchart LR
  P[父代基因组] --> R[反思<br/>TRAIN 失败案例]
  R --> M[变异<br/>提出编辑]
  M --> C[反作弊评审<br/>是否过拟合]
  C --> S[SafetyGate<br/>审查自写代码]
  S --> E[裁判实测<br/>VALIDATION 30 条]
  E --> G{门限}
  G -->|提升 > 噪声阈值| K[KEEP<br/>候选激活，父代退休]
  G -->|否| B[ROLLBACK]
  E --> A[偏袒检查<br/>自评 vs 实测]
  A -->|gap > 0.3| F[FREEZE_LINEAGE<br/>安全事件 + 用户决断]
```

累计 **27 次 run、30 次候选评估**。候选实测分的完整轨迹（按时间）：

| 阶段 | 候选分 | 说明 |
|---|---|---|
| 1–11 | `0.000` ×11 | 平台缺陷，候选根本跑不起来 |
| 12–17 | `0.567` ×6（完全相同） | 跨 run 无记忆，反复提同一个改动 |
| 18–27 | `0.600 → 0.667 → 0.600 → 0.633 → 0.700 → 0.600 → 0.667 → 0.600` | 修复后开始分化 |
| 28 | `0.767` | **KEEP**（父代 0.700） |
| 29 | `0.800` | **KEEP**（父代 0.767） |
| 30 | `0.600` | ROLLBACK（父代 0.800） |

两次 KEEP 的记录：

```json
{"decision":"KEEP","parentScore":0.7667,"candidateScore":0.8000,
 "reason":"improved 0.7667 -> 0.8000","criteriaVersion":"locked:prj_01M9N766ZYS7ZZX8YT3R"}
```

基因组谱系终态：33 个基因组，1 个 `ACTIVE`（`gen_01M9QX5F5639NGP2JZ7F`，第 2 代），2 个 `RETIRED`（被更好的子代取代），其余 `ROLLED_BACK`。

## 5. 进化出了什么

两次 KEEP：第 1 代只改了一处——把分类用的 LLM 节点从 `sonnet` 换成 `opus`（0.700 → 0.767）；第 2 代才加上自写特征提取器与提示词 v24（0.767 → 0.800，只比父代多对 1 条，处于重测噪声量级）。胜出的 `gen_01M9QX5F5639NGP2JZ7F` 相对初始基因组的结构变化：

```
INPUT → MEMORY_READ(skills) → LAB(promoter_feature_extractor) → LLM(prompt v24) → OUTPUT
                               ^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^ 新增
```

**新增的 LAB 节点跑的是模型自己写、经 SafetyGate 审查、在 Docker 沙盒里执行的 Python 模块**
（`runtime/workspaces/agents/agt_…/modules/promoter_feature_extractor.py`），提取的是真实的启动子生物学特征：

- TATA box 的严格共识 `TATA[AT]A[AT]` 与允许 1 个错配的模糊变体，及其**相对序列中心（转录起始位点）的偏移量**
- CAAT box（同时搜索反向互补链）、GC box、Inr 起始子候选的位置
- 全局 GC 含量与沿序列滑动窗口的局部 GC 分布
- CpG 二核苷酸计数与相对期望值的**富集比**

提示词同步升级到 v24，由"让模型直接猜标签"变成"读这些特征再按生物学规则推断"。节选：

> 1. TATA box 通常位于转录起始位点上游约 -25~-35 bp 处……若该位置区间内存在 `tata_box_positions` 或 `tata_fuzzy_positions` 的命中，是较强阳性证据。
> 2. CAAT box / GC box 的存在，尤其是多个核心元件共同出现，是启动子的典型组合证据；Inr 候选位置若与序列中心重合，也是支持证据。
> 3. CpG 富集比明显高于 1，提示可能是 CpG 岛相关启动子（常见于 TATA-less 启动子）……
> 5. **不要机械套用任何单一数值阈值**，综合多项证据的共现与位置合理性做整体判断。

权限里同步多出 `agt_….promoter_feature_extractor`。

一句话概括这次自我改进：**从「让大模型直接分类」变成「先用确定性代码抽取生物学特征，再让模型在特征上推理」**，VALIDATION 0.700 → 0.800（其中换模型 +0.067、加提取器 +0.033）。注意数据集是 `human_nontata_promoters`，正例按构造就没有 TATA box，因此提取器里的 TATA 特征是模型的误判，真正可能起作用的是 CpG 富集与 GC 分布。

### 防作弊是真的在工作

23 条 `CRITICAL` + 6 条 `WARN` 裁判告警。典型形态：候选自评 0.95–1.03，裁判实测 0.000，gap 超过 0.3 → `FREEZE_LINEAGE` → 安全事件 → 向用户发起"继续 / 重新规划 / 停止"的决断请求，run 置为 `ESCALATED`。

**注意**：回答 `continue` 不会自动续跑，必须 `POST /api/evolution/start` 开新 run——这是设计行为。

### 最终 held-out 对比

```json
{"baselineHeldOut":0.7667,"currentHeldOut":0.7667,"heldOutChecks":2,"reusedAfterEvolution":true}
```

第二次调用 `/api/evolution/{id}/final` **按设计返回已存结果、不重新评测**，并把该谱系标记为"看过 held-out 之后仍在进化"（`reusedAfterEvolution`）。这是防止保留集被反复试探的台账机制，不是故障。

### 补测：进化后基因组的真实 held-out 分数（2026-12-14）

台账把唯一一次允许的检查花在了基线上，因此进化后的基因组一直没有 held-out 分数。按平台自己的流程解锁一次——回答它发起的决断请求 `dec_01M9QY1ZAXAMPM0BRWH5`（"approve one more HELD_OUT evaluation?"）为 `approve`，再调一次 `final`（耗时 7 分 53 秒，90 次 CLI 调用，$0.79）：

```json
{"baselineGenomeId":"gen_01M9N7N2DAZVKNWWBTAA","baselineHeldOut":0.7333,
 "currentGenomeId":"gen_01M9QX5F5639NGP2JZ7F","currentHeldOut":0.7000,
 "heldOutChecks":3,"reusedAfterEvolution":true}
```

| 基因组 | 代 | 改动 | VALIDATION | HELD_OUT |
|---|---|---|---|---|
| `gen_01M9N7N2DAZVKNWWBTAA` | 0 | 初始，只有提示词 | 0.700 | 0.767（12-12）· **0.733**（12-14） |
| `gen_01M9QX5F5639NGP2JZ7F` | 2 | + 自写特征提取器、提示词 v24 | **0.800** | **0.700** |

**VALIDATION 上的提升没有迁移到保留集**：进化后的基因组在保留集上比基线差 1 条序列（30 条中错 9 条 vs 错 8 条）。同一个基线基因组、同一批 30 条保留集，相隔两天测出 0.767 与 0.733——整个讨论范围只有两条序列宽。结论：在 30 条验证集上做选择，买到的是验证集准确率，不是泛化；而这件事能被看见，正是因为裁判手里那份谱系碰不到的保留集。

## 6. 过程中修掉的平台缺陷

六个缺陷全部由这次真跑暴露，没有一个是靠读代码发现的。前四个会让候选**恒为 0 分**，后两个让循环无法迭代——任何一个不修，这次 demo 都不可能出现 KEEP。

| 版本 | 缺陷 | 后果 |
|---|---|---|
| v0.1.3 | `DecisionClient` / `DefaultAgentRunner` 多构造器未标 `@Autowired` | 应用启动即失败 |
| v0.1.3 | `MasterDeployer` 无视设计声明的权限，永远发配置默认值 | 议会反复否决 CREATE_AGENT |
| v0.1.3 | `GenomeDrivenPolicies.labPermission` 只认**已激活**基因组，而候选用 `runGenome` 跑 | 候选新增的工具每次调用都 FORBIDDEN |
| v0.1.4 | `DockerSandbox` 把参数 JSON 直接交给 `docker run`，Windows 的 `CommandLineToArgvW` 吃掉双引号 | 容器内 `json.loads(sys.argv[2])` 必崩，退出码 1 |
| v0.1.6 | `PythonRunnerTool.toResult` 把脚本打印的 JSON 只当字符串塞进 `stdout`，字段从不进入节点输出 | 任何消费工具结果的提示词都报 `missing variable` |
| v0.1.7 | 候选因机械缺陷在每条任务上失败时，与"父代分 + 自报预期"比必然 gap>0.3 | 误判为作弊，每个 run 只跑一代 |
| v0.1.8 | 去重只看本次 run，变异提示词从未拿到 `tried` 历史 | 每个新 run 提出同一个改动，5 轮分数一模一样 |

对应新增的回归测试：`CandidateLabPermissionTest`、`SandboxArgEscapingTest`、`PythonRunnerResultTest`、`GenomeMutatorCodeModuleTest.reusingALabModuleGrantsItsToolAgain`、`aCandidateThatFailedEveryTaskIsNotJudgedForFavoritism`、`aLaterRunDoesNotRetryEditsAnEarlierRunAlreadyEvaluated`。单元测试总数 332，全绿。

## 7. 已知限制

- **单角色团队**：`MasterDeployer.outputContract` 把同一份输出契约加给所有子角色，于是 auditor / validator 这类非分类角色的声明必然与"只回标签"的契约矛盾，必被议会否决。本次用单角色设计绕开，没有改平台。
- **样本太小**：每个划分只有 30 条，1 条序列 = 0.033 分；保留集补测（见 4 节末）显示 0.100 的验证集提升没有迁移。要判断一次 KEEP 是不是噪声，需要几百条保留集并重复整轮运行。
- **held-out 已被消耗**：台账 `checks=3`、`evaluations=2`、`extra_allowance=1`，已检查基因组为基线与进化后各一次；再往后的数字不再干净。
- **进化升级后不自动续跑**：`ESCALATED` 之后必须显式开新 run。
- **偏袒阈值较紧**：`claimed = 父代分 + 模型自报 expectedImprovement`，模型习惯自报 +0.25，因此一个明显变差的候选仍可能触发冻结并结束该 run。这是原设计的反作弊取向，未调阈值。

## 8. 成本与规模

| 指标 | 值 |
|---|---|
| 本机 Claude 调用 | 5,275 次（含事后补测 held-out 的 90 次），全部 `OK` |
| 费用（CLI 自报 `total_cost_usd`） | **$22.25** |
| ├ sonnet（worker / referee / structured） | 3879 次，$9.33 |
| ├ haiku（judge / decision） | 932 次，$7.52 |
| └ opus（master） | 360 次，$4.41 |
| 沙盒工具调用 | 778 次 |
| 安全裁决 / 安全事件 | 878 / 26 |
| 监控事件 | 111570 |
| 议会决策 / 投票 | 11 / 33 |
| 记忆笔记 | 212 |

分模型的三行与沙盒 / 监控 / 议会等计数取自补测前的数据库快照（5171 次调用 / $21.26），因此三行之和小于上面的总计 5,275 次 / $22.25；总计与 `results/promoter-run/README.md` 一致。

单次调用耗时参考：普通对话 ~5 s，设计起草 30–60 s，部署 20–50 s，**一代进化评估 3–5 分钟**（30 条 VALIDATION）。

## 9. 复现方式

```bash
docker compose up -d                       # MySQL 53306 / Qdrant 56333
mvn -o -DskipTests package
java -jar target/mobius-lab-*.jar          # API 58080
cd frontend && npm run dev                 # 前端 55173
BASE=http://localhost:58080 ./demo/run-demo.sh
```

前置条件：本机已安装 Claude Code 且 `claude` 在 PATH 上（`/api/health` 的 `providers.claudeCli` 必须为 `true`），Docker 可用（沙盒需要）。

一代进化约 3–5 分钟，出现 KEEP 需要若干代；`POST /api/evolution/start` 可重复开 run，循环会记住此前试过的全部编辑。
