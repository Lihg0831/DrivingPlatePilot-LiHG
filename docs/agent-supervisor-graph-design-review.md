# 设计补充清单：`docs/superpowers/specs/2026-09-16-agent-supervisor-graph-design.md`

**日期：** 2026-09-16
**评审对象：** `docs/superpowers/specs/2026-09-16-agent-supervisor-graph-design.md`（802 行）
**对照基准：** `docs/agent-supervisor-graph-prompt.md`
**本文性质：** 给实施者的**补充清单**。只改设计文档，不动任何代码。
**结论摘要：** 设计可作为进入实施计划的依据；核心契约覆盖约 85%。下面 16 条建议措辞按"可直接粘贴进设计文档"的粒度给出。

## 使用方式

1. 每条含【编号】【严重度】【插入位置】【建议措辞】【验收】。建议措辞可直接复制到对应章节，不必重写。
2. 应用顺序建议：**S1 → S2 → S3 → S5 → S6**（这五条是硬需求缺口与 I0 漏洞），再 S4、S7~S9（决策与边界澄清），最后 S10~S16（实现级陷阱与低优先补齐）。
3. 第六节的"已满足项"请**保留原样不要重写**——那份清单是为了防止实施者顺手重构已经正确的部分。

## 优先级速览

| 编号 | 严重度 | 一句话 | 目标章节 |
| --- | --- | --- | --- |
| S1 | 高 | 轨迹事件缺 5 个硬需求字段 | §11.2 |
| S2 | 高 | 轨迹的三项交付只做了 1 项（缺人可读轮次日志、批量场景导出） | §11 新增 11.3/11.4 |
| S3 | 高 | README 五项交付（含跨栈映射表）未进设计 | §16 后新增 §18 |
| S4 | 中 | 19 张卡 `system_prompt` 全文未落地，"读对话历史"那句会丢 | §5.3 末 |
| S5 | 中 | `known_outputs` 若是 List 会静默注入失败 | §6.2 |
| S6 | 高 | 旧 Planner/Executor/Replanner 的"降级用途"会绕过 I0 | §13 后 |
| S7 | 中 | 轨迹默认落库是有意偏离，需写明理由 | §11.1 |
| S8 | 中 | 异步+前端挤压了 M4 原始验收，建议拆 M5 | §16.3 |
| S9 | 低 | I2 "只改 YAML" 的边界需精确化 | §14 I2 / §5.2 |
| S10 | 中 | record 加字段会撞既有全参构造 | §8.3 / §8.4 |
| S11 | 低 | 新增依赖可离线获取，值得声明 | §7.1 |
| S12 | 中 | 同步 40s 预算未做调用次数核算 | §12.1 |
| S13 | 低 | 结构化日志与 SSE 诚实标注未规定 | §8 / §11 |
| S14 | 低 | 占位图缺 profile 隔离与提示词标注 | §16.2 |
| S15 | 低 | subagent 硬规则只被"提及" | §16 新增 16.4 |
| S16 | 低 | 未明确 `includeContents=true` 与负向断言 | §6.2 |

---

## 一、必须补（硬需求缺口与 I0 漏洞）

### S1｜轨迹事件字段补齐

**严重度：** 高　**位置：** §11.2「事件合同」（原文行 602–638，字段 JSON 之后追加）

**建议措辞：**

> **事件字段完整性要求**
>
> 每个事件必须包含：`turn`（当前 Supervisor 轮次，入图前事件为 0）、`llmCallIndex`、`model`、`systemPromptHash`、`inputHash`、`outputHash`、`usageSource`、`decision`、`outputKey`。
>
> `usageSource` 取值 `provider` 或 `estimate`：`provider` 表示 token 数取自 `ChatResponse` 的 provider usage，`estimate` 表示由框架 `TokenCounter` 估算。两者**不得混记在同一列而不加区分**，否则无法判断数据的可信度。
>
> 工具事件必须包含结构化 `toolCalls`：
>
> ```json
> "toolCalls": [{"name": "COACH_THEORY_WEAKNESS", "argsHash": "sha256:...", "ok": true, "resultChars": 412}]
> ```
>
> 工具参数只保存脱敏后的 hash 与字符数，**不保存原文**。
>
> `systemPromptHash` 用于排查路由 prompt 漂移：配置不变时应稳定，修改路由 system prompt 后必须变化。

**验收：** `TrajectoryRecorderTest` 断言上述字段在每个事件中存在、类型正确、`usageSource` 与实际来源一致；追加一条断言"相同配置两次运行的 `systemPromptHash` 相同"。

---

### S2｜补两项轨迹交付：人可读轮次日志 + 批量场景导出

**严重度：** 高　**位置：** §11 新增 §11.3、§11.4；并在 §16.2 加入对应验收

> 这两项是"用这套流程生成数据"这一原始需求的载体，当前设计只覆盖了 JSONL 事件流。

**建议措辞：**

> ### 11.3 人可读轮次日志
>
> 除结构化事件外，按轮次输出人类可读日志（与 JSONL 共用同一开关）：
>
> ```text
> [Turn N] node=<node> llm=<model>#<idx> tool=<name> decision=<...> output_key=<...>
> ```
>
> 要求：仅凭该日志即可完整重放 `supervisor → 专家A → 专家B → supervisor → … → FINISH` 的轮次序列，包含每次 LLM 调用的输入消息摘要与输出摘要。
>
> ### 11.4 批量场景导出
>
> 提供批量模式：输入一组场景（JSONL，每行一个 scenario 及其请求参数），跑完整流程后按
>
> ```json
> {"scenario": "...", "messages": [...], "outputs": {"<outputKey>": "..."}, "decisions": ["...", "FINISH"], "final_output": "...", "orchestration": {...}}
> ```
>
> 导出为 JSONL。入口为独立的 `@Profile("trajectory-batch")` runner 或独立 `main`，**不进入生产启动路径**；默认关闭，输出路径可配。

**验收：** `TrajectoryReplayTest`（人可读日志能还原轮次序列）、`TrajectoryBatchExportTest`（≥3 个场景导出，字段齐全，`decisions` 以 `FINISH` 结尾）。

---

### S3｜补 README 交付

**严重度：** 高　**位置：** §16 之后新增「§18 文档交付」（或并入 §17）

> 提示词 §10.3 明确要求 README，设计里搜不到这个交付物。尤其是**跨栈映射表**——没有它就无法证明这套编排不是绑死在当前框架上。

**建议措辞：**

> ## 18 文档交付
>
> 实施完成后必须在 `docs/` 提供 README，包含以下五节：
>
> 1. **如何新增一个角色/专家**：演示"只改 `agent-graphs.yml` 不改编排层 Java"，并给出 `git diff --stat` 证据（只出现 YAML 变更）。
> 2. **如何开关轨迹落盘**：`ai.agent.graph.trajectory.*` 各键含义与默认值、JSONL 路径、脱敏策略。
> 3. **三条护栏在哪配**：`maxRounds` / `maxLlmCalls` / `maxTotalTokens`（含按图覆盖）与同步/异步 deadline；触发后的降级行为。
> 4. **placeholder ↔ 其他栈实现对应关系表**：逐行映射在「本框架 / 自研最小运行时 / LangGraph」三种实现下的对应物，至少覆盖：
>    State 容器、键合并策略（Append/Replace）、节点注册表、条件路由、透明入口、专家 ReAct、路由 LLM 调用、交付物读取。
> 5. **上下文策略说明**：第 9 节滑动窗口 + output_key 常驻注入下，**专家还能看到哪些前序证据、看不到哪些、为什么这是有意的**。

**验收：** README 五节齐全；第 1 节的演示附真实命令与输出。

---

### S4｜19 张卡 `system_prompt` 全文必须落地

**严重度：** 中　**位置：** §5.3 末尾追加；并在 §16.1 的 `RoleCardConfigTest` 里加断言

> §5.3 现在只有四列（name/outputKey/tools/isFinalAuthor），全文只在 YAML 样例里给了 2 张缩写卡。提示词卡片里那句"你可以从对话历史中读取 `<前序角色>` 的最近反馈"是 §6.2 注入方案生效的前提，**丢了不会报错，只会静默退化**（专家各写各的，看不到前序输出）。

**建议措辞：**

> `agent-graphs.yml` 必须逐字承载提示词第 0.5.1 节的 19 张卡 `systemPrompt` 全文，不得压缩改写。
>
> 硬性要求：
> - 每个**非** final author 专家的 `systemPrompt` 必须包含"可以从对话历史中读取 `<前序专家>` 的最近输出/反馈"这一语义句——这是"共享 messages 自读"方案生效的前提；
> - final author 的 `systemPrompt` 必须包含"数据覆盖范围与缺失项"以及"证据不足时必须写明因缺少 X 无法给出 Y"的要求；
> - 任何 `systemPrompt` 不得包含 `{placeholder}` 形式（已在 §5.2 的 fail-fast 校验中覆盖）。

**验收：** 在 `RoleCardConfigTest` 中加两条断言（**用测试断言而非启动期自然语言校验**，避免脆弱的字符串匹配影响启动）：① 每张非 final author 卡的 `systemPrompt` 含"对话历史"提示语义；② final author 卡含"缺失/覆盖"要求。

---

### S5｜钉死 `known_outputs` 的类型（否则注入静默失效）

**严重度：** 中　**位置：** §6.2 状态键表之后

> 这是我在框架源码里核实过的真实陷阱：`AgentLlmNode.renderTemplatedUserMessage()` 在渲染 instruction 时**跳过 `messages` 键，并跳过所有 `List` 类型的值**。设计把 `known_outputs` 描述为"所有专家输出键、长度和脱敏摘要"，实现上很容易做成 List —— 那样 `{known_outputs}` 会渲染成空字符串且**不抛异常**。

**建议措辞：**

> **`known_outputs` 的类型约束**
>
> `known_outputs` 必须是**预拼好的 `String`**（例如每行 `key | chars=NNN | 首 200 字脱敏摘要`），**不得**是 `List`、`Set` 或包含 List 字段的结构。
>
> 原因：框架 `AgentLlmNode.renderTemplatedUserMessage()` 渲染 instruction 时会跳过 `messages` 键与所有 `List` 类型的值；若该键为 List，占位符会渲染为空且不报错，注入静默失效。
>
> 同理，instruction 中**不得**引用 `{messages}`（该键被显式排除）；需要消息内容时由编排层自行拼接为 String 键。

**验收：** `SupervisorRoutingContractTest` 或新增 `ExpertInstructionInjectionTest`：构造 state 后断言渲染出的用户消息**实际包含**各专家 outputKey 名称（非空断言，而非仅断言模板存在）。

---

### S6｜旧编排类的"降级用途"必须钉死（否则 I0 会被绕过）

**严重度：** 高　**位置：** §13 处置表之后追加

> §13 把六个旧类处置为"保留兼容/降级用途"，但**没有定义降级出口到底能不能再跑一次旧的 `plan → execute → replan`**。如果允许，就等于保留了一条完整的规则编排路径——即使它标记了 `DEGRADED`、即使不是"正常路径"，也仍然违反"不许用规则替代决策"。这是本次评审里我认为最需要你拍死的一条。

**建议措辞：**

> **降级权限约束（关键）**
>
> 1. `RoleAgentPlanner|Executor|Replanner`、`DrivingAgentPlanner|Executor|Replanner` **不得在护栏触发、provider 故障、超时、final author 失败等任何降级路径上被执行**；
> 2. 它们只保留三类用途：历史数据读取兼容、带 `degraded` 标记的显式兼容调用、测试夹具；
> 3. 降级出口只能由「已生成的 `delivery` + `RoleAgentNarrativeTemplates` 的最小兜底文本」构成，并必须写明降级原因；
> 4. 任何代码路径不得出现"图执行失败后调用旧 Planner 重新编排"的逻辑。

**验收：** 新增 `NoLegacyOrchestrationOnDegradeTest`：用抛异常的 stub `ChatModel` 触发全部降级出口，断言旧 Planner/Executor/Replanner 的调用次数为 **0**。

---

## 二、需要确认的偏离与边界

### S7｜轨迹默认落库的偏离说明

**严重度：** 中　**位置：** §11.1

> 提示词第 7 节写的是"默认关闭"，设计改成"数据库默认开启、JSONL 默认关闭"。JSONL 保持关闭没问题，但默认落库是**有意偏离**，需要在文档里写明理由。

**建议措辞（二选一，取决于你的决定）：**

> **（A）确认默认落库：** 本设计有意偏离提示词第 7 节"recorder 默认关闭"的约定——数据库轨迹默认开启，理由是可观测性与运行详情可用性；JSONL 导出保持默认关闭。补偿措施：轨迹只保存脱敏后的 hash、字符数、token、耗时与 ≤200 字摘要；`trajectory_json` 随运行记录按现有保留策略清理。
>
> **（B）改为默认关闭：** 数据库轨迹与 JSONL 导出默认均关闭；仅在 `ai.agent.graph.trajectory.database-enabled=true` 时写入 `trajectory_json`。

**验收：** 选定后，`TrajectoryRecorderTest` 按该默认值断言开关行为。

---

### S8｜拆分 M5，归还 M4 的原始验收

**严重度：** 中　**位置：** §16.3 阶段门槛表

> §16.3 的 M4 变成了"异步、数据库轨迹、前端轮询/恢复/时间线、旧类退役标记"。异步 + 前端是**提示词之外新增的范围**，它把 M4 撑得很肥，正好把 S2/S3 的两个原始验收项挤掉了。

**建议措辞：**

> **M4 收口**（提示词原始验收）：轨迹批量模式、人可读轮次日志、占位角色完整轨迹、README 五节、旧类退役标记、全量离线测试与现有测试回归。
>
> **M5 增强**（本设计新增范围）：异步接口、有界执行器与队列准入、数据库轨迹落库、前端异步入口/轮询/恢复/折叠时间线、安全 Markdown 渲染。
>
> 依赖关系：**M5 不得阻塞 M4 的验收；M4 未通过前不进入 M5。**

---

### S9｜I2 措辞精确化

**严重度：** 低　**位置：** §14 I2；§5.2 校验说明

> §5.2 要求"工具名必须在服务端注册表"，意味着新增工具仍要改 Java；而 I2 说"新增或删除专家只改 YAML"。两者并不矛盾，但需要在文档里划清边界。

**建议措辞：**

> **I2（精确版）**：新增或删除一个**专家**（其工具已存在于服务端注册表）只需修改 `agent-graphs.yml`，编排层 Java 零改动。
> 新增**工具**或新增**角色类型**时，除 YAML 外还必须登记服务端工具白名单、Scope 与功能开关；此类改动**不属于** I2 的"只改配置"范围。

---

## 三、实现级陷阱（设计未写，写代码必撞）

### S10｜record 加字段会撞既有全参构造

**严重度：** 中　**位置：** §8.3、§8.4

> 我核对了代码：`RoleAgentAnalysisResponse` 是 record 且已有 **4 个构造器**（含全参构造器），`RoleAgentRuntime` 就是按 18 参数全参构造它的；`AiAgentRunDetail` 也是 record；`DrivingAgentResponse` 是 class 但有 3 个构造器。§8.3/§8.4 说的是"保持构造兼容"，但没给机制——这条不写清，实施时会当场撞编译错误。

**建议措辞：**

> **合同兼容机制**
>
> `RoleAgentAnalysisResponse` 是 record，现有 4 个构造器（含全参构造器），`RoleAgentRuntime` 使用全参构造。新增 `delivery` / `orchestration` 时，必须沿用该项目既有的"新增字段 + 补一个旧签名委托构造器"模式，保证既有全参构造点（`RoleAgentRuntime`、`AiAgentRunService`、相关测试）编译不被破坏。
>
> `AiAgentRunDetail` 同样为 record，新增 `graphId` / `delivery` / `orchestration` / `trajectory` 时同理，并同步更新 `AiAgentRunService.detail()` 与 `AiAgentRunControllerTest`。
>
> `DrivingAgentResponse` 为 class（3 个构造器），同样补委托构造器。

**验收：** `git diff` 中不出现既有构造点被改写；`RoleAgentContractTest`、`AiAgentRunControllerTest`、`AiAgentRunServiceTest` 原地通过。

---

### S11｜声明新增依赖可离线获取

**严重度：** 低　**位置：** §7.1

**建议措辞：**

> 依赖可离线获取：`com.alibaba.cloud.ai:spring-ai-alibaba-starter-dashscope:1.1.0.0-RC2` 已存在于本机 Maven 本地仓库，新增该依赖**无需联网**即可构建。

> 作用：避免实施阶段把"依赖拉不下来"误判为设计问题而绕路。

---

### S12｜同步预算必须做调用次数核算

**严重度：** 中　**位置：** §12.1

> §6.5 只说"`maxLlmCalls=24` 必须大于正常路径最低需求"，但没给核算数字，也没给单次调用的时延假设。按最低需求算，一张 5 专家图正常路径至少 **9 次**模型调用；40s 同步预算下平均每次只能用约 4.4s。若 provider p95 超过该值，**护栏会常态化触发**——这恰好是最不想要的结果。

**建议措辞：**

> **正常路径最低模型调用数核算**
>
> 一图 = 专家数（5）+ 路由次数（≥2）+ final author（1）+ 兼容格式化（1）= **至少 9 次**。
> 以 5 专家图为例，同步 40s 预算意味着单次调用平均可用时间 ≤ 约 4.4s（尚未计入路由重试与专家 ReAct 多轮）。
> 结论与约定：
> - 同步接口定位为"短路径 + 降级可接受"的入口，**异步接口为主要推荐路径**；
> - 单次调用 timeout = `min(25s, 剩余预算 × 0.6)`，禁止单个专家耗尽整个请求预算；
> - 真实验收中必须记录同步路径的实际调用次数与耗时分布，用于校验上述核算。

**验收：** 新增 `SyncLatencyBudgetTest`：断言单次调用 timeout 随剩余预算收缩；真实 DashScope 验收报告里给出同步路径的实际调用次数。

---

## 四、低优先补齐

### S13｜结构化日志与 SSE 诚实标注

**位置：** §8 或 §11

**建议措辞：**

> **结构化日志**：每轮模型调用输出
> `ai_agent_llm requestId=… runId=… graphId=… agent=… model=… llmCallIndex=… inTokens=… outTokens=… durationMs=…`；
> 工具调用沿用现有 `ai_agent_tool` 风格。日志不得包含 prompt 原文、工具参数原文或敏感字段。
>
> **流式**：图编排接口**不提供 SSE**。若未来引入，必须等流程结束后分块推送，并在响应中标注 `streaming_mode=post_hoc_chunked`；禁止发送假 token 流或假进度文案。

---

### S14｜占位图约束

**位置：** §16.2

**建议措辞：**

> `placeholder_graph` 仅注册于测试 profile（`@Profile("test")` 或等价测试配置），**不得进入生产图注册表**；
> 其角色卡的 `systemPrompt` 必须显式写明"这是占位角色，仅用于验证编排，不产出业务结论"。

---

### S15｜subagent 执行规则

**位置：** §16 新增 §16.4

**建议措辞：**

> ### 16.4 subagent 执行规则（实施阶段强制）
>
> - 每个里程碑的 API 核签、独立验证、契约审计必须由**隔离上下文的子任务**执行；
> - **实现者与验证者必须是不同上下文**：验证子任务不得是写过该段代码的那一个；
> - 验证子任务的任务是**找反例**：I0 是否被规则兜底绕过、护栏是否只记日志不终止、final author 是否真锁、轨迹字段是否缺项、状态合并是否退化成覆盖；
> - 子任务的报告是**声明**，不是证据：采纳前必须由主上下文复跑对应命令；
> - 并行子任务必须按文件分区，**禁止**多个子任务修改同一批文件。

---

### S16｜明确 `includeContents` 与负向断言

**位置：** §6.2 或 §6.4

**建议措辞：**

> 专家节点必须显式设置 `includeContents=true`，把父级 `messages` **整份透传**入子图；子图结束时只把最后一条必要消息回灌父级，中间推理消息不回灌。
> 该行为必须在 `StateMergeContractTest` 中断言，包含负向断言："父级 `messages` 中不含子图内部中间推理消息"。

---

## 五、补充项 → 验收映射速查

| 编号 | 证明它被落实的测试 |
| --- | --- |
| S1 | `TrajectoryRecorderTest`（字段完整性 + hash 稳定性） |
| S2 | `TrajectoryReplayTest`、`TrajectoryBatchExportTest` |
| S3 | README 五节 + 第 1 节的 `git diff --stat` 证据 |
| S4 | `RoleCardConfigTest`（prompt 语义断言） |
| S5 | `ExpertInstructionInjectionTest`（非空断言） |
| S6 | `NoLegacyOrchestrationOnDegradeTest`（旧编排调用次数 = 0） |
| S7 | `TrajectoryRecorderTest`（按选定默认值断言开关） |
| S8 | M4/M5 阶段验收记录 |
| S9 | `RoleCardConfigTest`（只改 YAML 的 diff 证据） |
| S10 | `RoleAgentContractTest`、`AiAgentRunControllerTest`、`AiAgentRunServiceTest` 原地通过 |
| S11 | 离线 `mvn -o -q test` 可构建 |
| S12 | `SyncLatencyBudgetTest` + 真实验收耗时记录 |
| S13 | 日志样例；接口文档声明不做 SSE |
| S14 | `AgentGraphTopologyTest`（生产注册表不含 placeholder） |
| S15 | 实施记录中的核签/验证子任务清单 |
| S16 | `StateMergeContractTest`（含负向断言） |

---

## 六、已满足项（**保留原样，不要重写**）

以下部分已与提示词对齐，实施时请勿顺手重构：

- §5.2 的启动期 fail-fast 校验 11 条（尤其"Supervisor 声明工具或 output key 就拒绝""system prompt 含 `{placeholder}` 就拒绝"）；
- §6.3 路由语义（1 次调用 + 闭集校验 + 反馈上次非法值重试 2 次 + 第三次抛出，不使用固定顺序）；
- §6.4 final author 锁（从合法集合移除 + 拒绝覆盖 + 只读 `final_author_key`）；
- §6.5 逐轮调用序列与"循环来自图边，不由 for/while 驱动"的表述；
- §7.1 模型候选唯一性（原始 DashScope 模型不得成为第二个可被图链路选中的候选）；
- §12.2 降级合同 7 条（正常结束 + `degraded=true` + `DEGRADED` + delivery 非空并写明原因 + 轨迹 + `guardrailTripped` 非空 + HTTP 200）；
- §13 禁止"图失败后静默调用旧 Planner"的隐式 fallback；
- §14 I0~I5 的逐条定义，I0 置于首位；
- §16.3 末尾"所有 `com.alibaba.cloud.ai.*` 调用实施前从本地 sources jar 核对，并为每个签名记录 sources 文件与行号"；
- 学员角色走"学生图独立、不改动 `RoleAgentType` 三个穷尽 switch"的路线。

---

## 七、落地顺序与提交

**建议顺序**

1. 先改硬需求与 I0 漏洞：**S1、S2、S3、S5、S6**；
2. 再澄清决策与边界：**S4、S7、S8、S9**；
3. 最后补实现级陷阱与低优先项：**S10 ~ S16**；
4. 全部应用后，在设计文档"状态"行把"待文件审阅后进入实施计划"更新为审阅通过。

**建议提交信息**

```
docs(design): 补充 supervisor graph 设计的轨迹合同、交付物与降级边界

- 轨迹事件补齐 turn/systemPromptHash/outputKey/toolCalls/usageSource
- 新增人可读轮次日志与批量场景导出两节
- 新增文档交付章节（README 五节 + placeholder 跨栈映射表）
- 钉死 known_outputs 为 String，避免框架跳过 List 导致注入静默失效
- 明确旧 Planner/Executor/Replanner 不得在降级路径执行
- 拆分 M5（异步/前端），归还 M4 原始验收项
- 补充 record 兼容构造器、同步预算核算与 subagent 执行规则
```

**说明**：本文只提出对设计文档的补充，未修改 `2026-09-16-agent-supervisor-graph-design.md`，也未改动任何代码。若你希望把它并入 superpowers 工作流，可移动到 `docs/superpowers/reports/2026-09-16-agent-supervisor-graph-design-review.md`。
