# Agent Supervisor Graph 运维与扩展说明

本文档是 Spring AI Alibaba Graph 编排链路（M1–M4）的运维与扩展手册，面向"要往里加一个角色/专家"、
"要打开/关闭轨迹落盘"、"要调护栏与预算"、"要换掉这套运行时"的四类读者。

图注册表是唯一的扩展点：`springboot/src/main/resources/agent-graphs.yml`（生产四张图 + 19 张角色卡）；
测试专用占位图在 `springboot/src/test/resources/agent-graphs-test.yml`，**不进入生产注册表**。

---

## 如何新增一个角色/专家

### 结论先行：加一个专家只需要改 `agent-graphs.yml`

编排层 Java 代码里**没有**任何一处列出专家名、专家顺序或 graphId。节点注册、条件边目标映射、
每个专家的工具白名单、每张图的可路由闭集，全部在启动期从 YAML 读取
（`AgentGraphConfigurationLoader` + `AgentGraphConfigurationValidator` + `AgentGraphBuilder`）。
因此"新增一张卡 + 把它的 name 加进该图 supervisor 的 `allowed_targets`"就是全部改动。

### 三步操作

1. 在目标图的 `experts:` 下新增一张卡；
2. 把这张卡的 `name` 加进**同一个图** supervisor 的 `allowed_targets`（闭集必须显式列出，否则启动期 fail-fast）；
3. 重启后端。

`tools:` 里只能写**已在服务端注册表里存在**的工具名（`DrivingAgentToolRegistry` 4 个 +
`RoleAgentToolRegistry` 14 个 = 18 个）。工具的**归属**规则是：
业务事实工具必须与图的 `agentType` 一致（学生事实工具归 `STUDENT_DRIVING`，教练/驾校/管理员事实工具
归各自角色图）；**公开题库证据 `KNOWLEDGE_SEARCH` 是唯一豁免**——
`AgentGraphConfigurationValidator.businessOwner(...)` 的 `PUBLIC_EVIDENCE_TOOLS` 把它排除在归属表之外，
四个角色图都可以声明它（设计 §4.1：它是公开知识证据，不是业务事实）。
`output_key` 在同一张图内不得重复；每张图必须**恰好一个** `is_final_author: true`。
以上任何一条不满足都会让**应用启动失败**（不是运行时跳过），错误信息带 `graphId` 与字段路径。

### 一个真实演示：复用已有只读工具的新专家

下面这次改动给 `student_driving_graph` 加了一个 `wrongbook_trend_expert`，它复用的是**已经注册**的
只读工具 `WRONG_BOOK`（没有新增任何 Java 类、没有新增任何工具）：

```powershell
git diff --stat -- springboot/src/main/resources/agent-graphs.yml
```

真实输出（在仓库根目录执行，UTF-8 终端）：

```text
 springboot/src/main/resources/agent-graphs.yml | 14 +++++++++++++-
 1 file changed, 13 insertions(+), 1 deletion(-)
```

新增的卡片（13 行插入中的 12 行）与闭集的一行改动（1 插入 / 1 删除）：

```yaml
      allowed_targets: [student_profile_expert, wrongbook_expert, exam_stats_expert, knowledge_expert, wrongbook_trend_expert, study_plan_author, FINISH]
```

```yaml
      - name: wrongbook_trend_expert
        description: 在错题本统计之外，读取错题本题型分布的时间趋势证据（复用已有只读工具）
        system_prompt: |
          你是错题趋势专家。只允许调用 WRONG_BOOK 读取当前登录学员本人的错题数据。
          输出「最近一次错误时间 / 近 30 天新增错题数 / 按题型分布 / 数据截止时间」。
          与 wrongbook_expert 的差异只是输出视角不同：同样不得改写事实、不得编造数字；
          数据为空时明确写"错题本暂无记录"。
          你可以从对话历史中读取前序专家的最近输出作为上下文。
        output_key: wrongbook_trend_digest
        tools: [WRONG_BOOK]
        is_final_author: false
```

**`git diff --stat` 里只有这一行 YAML**：没有任何 `springboot/src/main/java/**` 文件出现在 diff 中，
这就是"只改配置不改编排代码"的证据。重启后 `AgentGraphBuilder` 会自动多注册一个专家节点、
自动补一条"专家 -> supervisor"的回边，`TracedSupervisorEdgeAction` 的合法闭集也会自动多出这个目标
（闭集取自 `definition.supervisor().allowedTargets()`，不接受任何 Java 侧常量）。

> 说明：上面这次演示改动**没有提交**——本节要证明的是"改动形态"，而不是在受测基线里多留一张卡
> （`RoleCardConfigTest` 逐字锁定生产注册表为 4 图 / 19 卡）。演示结束后该文件已 `git checkout` 还原。

### 不要做的事

- 不要在 `agent-graphs.yml` 的 supervisor 块里写 `tools:` 或 `output_key:`（supervisor 只做路由，
  写了会被加载层的严格绑定拒绝）；
- 不要把角色卡键写成 camelCase（`isFinalAuthor` / `outputKey`）；角色卡与 supervisor 用 snake_case，
  图级键与 `guardrails` 用 camelCase，混用会让启动失败；
- 不要在 `system_prompt` 里写 `{...}` 形式的占位符（validator 判为非法），专家模板占位符只有
  `{input}` / `{turn}` / `{known_outputs}` / `{previous_feedback}` 四个，由代码渲染；
- 不要新增会写库的工具：图链路只暴露只读事实工具，写操作没有入口。

---

## 如何开关轨迹落盘

### 配置键

全部在 `springboot/src/main/resources/application.yml` 的 `ai.agent.graph.trajectory.*` 下：

| 键 | 默认值 | 含义 |
| --- | --- | --- |
| `database-enabled` | `true` | 终态轨迹以裸脱敏数组写进 `biz_ai_agent_run.trajectory_json` |
| `jsonl-enabled` | `false` | 文件 sink 的**唯一开关**：轨迹 JSONL 镜像 + 人读轮次日志 |
| `jsonl-path` | `logs/agent-trajectory.jsonl` | 轨迹 JSONL 路径（一行一个运行） |
| `batch-input-path` | `logs/trajectory-batch-input.jsonl` | 独立批量模式的输入 |
| `batch-output-path` | `logs/trajectory-batch-output.jsonl` | 独立批量模式的输出 |
| `batch-confirm-persist` | `false` | 批量模式确认开关：显式改成 `true` 才允许批量运行写入真实运行记录 |

### 数据库默认开、JSONL 默认关

- **数据库默认开**：`TrajectoryRecorder#encode` 产出的裸数组由调用方在**同一条**终态 `UPDATE` 里
  写进 `trajectory_json`（单写入者、单次写入），所以默认就有关键字段可查，不需要额外开关。
- **JSONL 默认关是结构性的**：`TrajectoryPersistenceConfiguration` 用
  `@ConditionalOnProperty(prefix = "ai.agent.graph.trajectory", name = "jsonl-enabled", havingValue = "true")`
  同时生产 `JsonlTrajectoryWriter` 与人读轮次日志 `TrajectoryTurnLogWriter`。默认 profile 下这两个 Bean
  **根本不存在**，因此既没有写入者，也不存在"先建文件再决定不写"的窗口。
- 打开方式：`ai.agent.graph.trajectory.jsonl-enabled: true`（或用环境变量覆盖），重启即可。
  打开之后会在 `jsonl-path` 写轨迹 JSONL，并在**同目录、同主文件名、扩展名换成 `.log`**
  的路径写人读轮次日志（`logs/agent-trajectory.jsonl` → `logs/agent-trajectory.log`）。
- **两个文件 sink 的时机不同**：轨迹 JSONL 是**一行一个运行**；人读轮次日志虽然也写在同一个
  `jsonl-path` 派生路径上，但它是**整条运行渲染一次、在终态事件之后追加**的
  （`TrajectoryTurnLogWriter#appendRun` 拿到的是本次运行的**全部**事件，因此
  `finalize`/`guardrail` 也在里面）。**它不是逐事件实时追加的日志**——想要实时看每一次模型/工具调用，
  看的是产生点发射的结构化行 `ai_agent_llm`/`ai_agent_tool`（见下方脱敏策略最后一条）。
- 两个 sink 互相隔离失败：JSONL 写不进去不会阻止人读日志，反之亦然；失败只记一条结构化告警
  （`ai_agent_trajectory_jsonl outcome=failed errorType=…`），**绝不改变已经提交的业务结果**。

### 脱敏策略

落盘的每一处文本都先脱敏、后计算 hash 与字符数，顺序不可颠倒：

- `AgentTrajectoryEvent` 的 `inputHash`/`outputHash`/`systemPromptHash` 一律基于
  `RoleAgentSensitiveDataPolicy.redactModelText(...)` **之后**的文本计算，`summary` 是脱敏后最多 200 字的截断片段；
- 事件里没有完整 prompt、完整模型输出、JWT、SQL、密码或完整手机号；
- 工具事件只记工具名、脱敏参数的 SHA-256、是否成功与结果字符数，**参数与结果原文都不落盘**；
- 工具结果在进入轨迹之前先经 `GraphToolCallbackFactory` 的脱敏门；降级出口的 `degradedReason`
  也不回显异常原文（只保留异常类名 + 固定文案），因为 provider/框架异常可能把 prompt、SQL 或凭据嵌进 message；
- 结构化日志 `ai_agent_llm` / `ai_agent_tool` 在**产生点**发射（不等运行结束），字段同样只来自脱敏事件。

---

## 三条护栏在哪配

### 默认值与按图覆盖

`guardrails` 在 `agent-graphs.yml` 的**每张图**下配置，**该处就是唯一权威**：

| 键 | 生产默认值 | 语义 |
| --- | --- | --- |
| `maxRounds` | `16`（admin 图 `24`） | Supervisor 轮次上限（每轮固定一次路由调用） |
| `maxLlmCalls` | `45` | 一次运行内的真实模型调用上限（含每次路由、ReAct 工具轮、final author 与 formatter） |
| `maxTotalTokens` | `60000` | 一次运行的 token 上限（provider 合计 + 框架估算，同一口径） |
| `finalAuthorReserveMillis` | `15000` | **final author 专属预留**：从整份预算预扣，专家算不出它，只有作者的调用能把它并回可用额度 |

> **`ai.agent.graph.max-rounds` / `max-llm-calls` / `max-total-tokens` 不是这些数字的来源。**
> 它们绑定到 `AiAgentProperties.Graph` 之后没有任何运行时代码读取（`AiAgentPropertiesTest`
> 只断言过默认值），改那三行不会有任何效果。运行时读 `ai.agent.graph` 的只有
> `message-window`、`max-prompt-tokens`、`sync-/async-max-execution-millis` 和 `trajectory.*`。
> 2026-09-18 曾有人把 `max-rounds` 从 `10` 改成 `24` 期望提高预算，实际毫无作用。
> 另注：`AiAgentProperties.Graph` 的字段默认值仍是 `10 / 24 / 60000`，那只是未生效的绑定缺省。
> `finalAuthorReserveMillis` **同样没有** `application.yml` 对应项，这是有意的：不再新增第二个
> "配了不生效"的地方。

**预算取值依据（2026-09-18 实测）**：设计 §12.1 原按"每次派发 = 1 次调用"算出 5 卡图全量扇出
11 次，故取 24 并称"约 2 倍余量"。真实轨迹（`biz_ai_agent_run.trajectory_json`）显示 4 个专家
共 15 次（`school_review_expert` 一个占 6 次）、Supervisor 9 次，24 次在 D≈10 就被吃光，
**final author 一次都没跑**，交付物只剩降级兜底文案。现取 45 以覆盖"4 专家全部派发 + 复核余量"
（约 34 次）。

**为什么还要 `finalAuthorReserveMillis`**：放宽到 45 之后，作者确实能被派发到，但它到手时只剩
8~14 秒——而作者的调用天然是本图最重的一次（要把各专家摘要写成整份报告，prompt 最大、生成最长）。
连续两次运行（school 图 run 89/90）作者都没产出交付物：一次 8 秒额度不够，一次给到 14.2 秒时
provider 卡住被吃光。`min(25s, 剩余 × 0.6)` 只保证"不发生额度耗尽"，不保证"最后一位作者拿得到
一次完整生成"，预留补的就是后者。

> **已知残留风险**：45 次调用 × 实测约 1 秒/次 ≈ 45 秒，超过同步道 `40000 ms` 预算，
> 长跑可能改撞 `maxDeadline` 降级。正确处理是把角色页长任务走
> `/ai/role-agent/analyses/async`（`120000 ms`），而不是继续加大这里的预算。

**按图覆盖**就是在该图的 `guardrails:` 块里写不同数字，例如测试占位图把三者收紧到 `3 / 8 / 8000`：

```yaml
    guardrails:
      maxRounds: 3
      maxLlmCalls: 8
      maxTotalTokens: 8000
```

### 两档 deadline

| 键 | 默认值 | 用途 |
| --- | --- | --- |
| `ai.agent.graph.sync-max-execution-millis` | `40000` | 同步入口的整条运行预算（浏览器安全上限 `44000` 也会封顶它） |
| `ai.agent.graph.async-max-execution-millis` | `120000` | 异步入口的整条运行预算 |

每次模型调用的 timeout 由剩余预算算出：`min(25s, 剩余预算 × 0.6)`；算出的额度低于最小可用额度
（1 秒）时**直接拒绝并且不联系 provider**，因此没有任何一个专家能把整份预算吃光。

### 触发之后发生什么

**三条护栏有三个强制点，但只有一份护栏状态。** 排障时必须先分清是哪一条触发的，因为它们不在同一处检查：

| 护栏 | 在哪检查 | 触发时当次动作 | 触发的那次动作是否发生 |
| --- | --- | --- | --- |
| `maxRounds` | Supervisor 节点入口（`AgentGraphBuilder.supervisorNode` -> `AgentGraphGuardrail.checkBeforeRouteStep`） | 第 `maxRounds + 1` 轮根本不开始，也不产生路由调用 | **不发生** |
| `maxLlmCalls` | 每次真实模型调用**之前**（`TracedChatModel.call` -> `checkBeforeModelStep`） | 这次调用被拒绝，护栏在此记账 | **不发生**（不 reserve、不联系 provider） |
| `maxTotalTokens` | 每次真实模型调用**返回之后**（`TracedChatModel.call` -> `checkAfterModelStep`） | 回复已拿到并已记账，图随后停住 | **已经发生**（token 只能在这时读到） |
| 工具步骤 | 每个工具回调**之前**（`GraphExpertFactory` 用 `guardrail.guardedTools(...)` 包装，`GuardedToolCallback.call` -> `checkBeforeToolStep`） | 工具被拒绝，`GuardedToolCallback` 抛 `GuardrailTripException` | **不发生**（越界运行不再读业务数据） |
| `maxDeadline` | `TracedChatModel` 算不出最小可用调用额度时 | 抛 `DeadlineExceededException`，由 `AgentGraphRegistry` 归成同一形状的降级 | **不发生** |

**唯一的是记账点，不是检查点**：一次运行只有**一个** `AgentGraphGuardrail` 实例
（`AgentGraphBuilder.build()` 创建，被 Supervisor 节点、条件边、全部专家节点与工具回调共享），
所以"检查 + 触发 + 计数"在同一个监视器里、写在同一个 `AgentTrajectoryRecorder` 上，
每次触发只留下**一条** `guardrail` 轨迹事件。因此无论上面哪一行触发，收尾路径都是同一条：

1. 写一条 `guardrail` 轨迹事件（同一个 recorder，序号连续）；
2. 图停住并走 `finalize`；
3. `AgentGraphRegistry.assemble` 把结果标成 `DEGRADED`，`guardrailTripped` 是**护栏名**
   （`maxRounds` / `maxLlmCalls` / `maxTotalTokens` / `maxDeadline`），`degradedReason` 写明原因；
4. 交付物 = 降级标注 + （作者已经产出时）作者原文，**绝不替换、绝不截断**已经写出的文本；
5. 已经降级的运行**不再调用**兼容格式化：出口标签与降级文本是权威的，不会把剩余预算花在一次叙事格式化上。

一次护栏触发永远是 `DEGRADED`，即使交付物看起来完整——保守状态是安全错。三条护栏与预算出口的
任一组合都不会回退到旧 `Planner`/`Executor`/`Replanner` 链路（那三个类已在 M4 退役且不可达）。

`llmCallCount` 的口径要说准（它**不是**轨迹里 `route`/`model` 事件的条数）：计数在
`checkBeforeModelStep` 里、联系 provider **之前**推进，所以**已经达到 `maxLlmCalls` 被该检查点
拒绝**的那一次不计数，而在此之后失败的调用仍然计数——被预算预留
（`AgentGraphRunContext.reserve` 的 1 秒最小可用额度）拒绝的那一次、以及 provider 抛错的那一次，
都进了 `llmCallCount` 却没有对应轨迹事件。排障时把它读作"尝试过几次模型调用"，
而不是"provider 真的被联系了几次"。

### 请求窗口缺省（`periodDays` / `windowDays`）

角色入口的 `periodDays` 有**两套**口径，不要混淆：

| 层 | 口径 |
| --- | --- |
| HTTP 边界（`RoleAgentRequestParser` / `AiRequestGuard`） | **必填**：客户端必须给出 1..365 的整数；缺失、非整数或越界都是 400（既有公开合同，本分支有意不放松） |
| 服务层（`AgentGraphExecutionService.resolvePeriodDays`） | `null` → 后端缺省 `90` 天 |

服务层的 90 天缺省**只能由服务端直接调用触达**（测试、或将来由服务端自己构造
`AgentGraphRequest` 的内部入口），通过 HTTP **不可达**。因此"客户端不传 `periodDays` 就用 90 天"
不是本系统的行为；前端表单始终显式提交 `periodDays`（正常默认 30 天）。

---

## placeholder 与其他栈实现对应关系表

下表逐行给出同一份编排契约在本框架（Spring AI Alibaba Graph `1.1.0.0-RC2`）、自研最小运行时与
LangGraph 三种实现下的对应物。左列的名字都是**本仓库里真实存在的类/方法**，不是示意名。

| 契约要素 | 本项目（Spring AI Alibaba Graph 1.1.0.0-RC2） | 若换成自研最小运行时 | 若换成 LangGraph |
| --- | --- | --- | --- |
| State 容器 | `OverAllState` + `KeyStrategyFactory`（由 `AgentGraphStateFactory.keyStrategies(...)` 构造） | `Map<String,Object>` + 一张键策略表 | `StateGraph` 的 state schema（TypedDict / Pydantic） |
| Append / Replace 键合并 | `KeyStrategy.APPEND`（`messages`/`decisions`/`trajectory_events`）与 `KeyStrategy.REPLACE`（默认，含每个专家 output key） | 同名策略枚举，在 `update` 时按表分派 | `Annotated[list, add_messages]` reducer / 直接覆盖 |
| 节点注册表 | `StateGraph.addNode` + `AgentGraphRegistry`（启动期从 YAML 建注册表） | `NodeRegistry`（name -> action） | `StateGraph.add_node` |
| 条件路由 | `StateGraph.addConditionalEdges` + `TracedSupervisorEdgeAction`（实现 `AsyncCommandAction`） | `ConditionalRouter` 接口 + 目标映射表 | `add_conditional_edges` |
| 透明入口 | `TransparentNode`（节点名 `transparent`，`AgentGraphBuilder.TRANSPARENT_NODE`） | 一个直接透传状态的空节点 | 直接 `START -> router` |
| 专家 ReAct | `ReactAgent`（内部 `AgentLlmNode` ⇄ `AgentToolNode` 循环，由 `GraphExpertFactory` 构建） | 自写 model⇄tool 循环 | `create_react_agent` |
| 路由 LLM 调用 | 自写 `TracedSupervisorEdgeAction`（语义照抄 `SupervisorEdgeAction`），经唯一入口 `TracedChatModel` 记 `route` 事件 | 同左，但记账层自建 | 自定义 router 函数 |
| 交付物读取 | `state.value("final_author_key")`（`AgentGraphBuilder.finalizeNode` 固化，`AgentGraphRegistry.deliveryFrom` 读取） | `state.get(finalOutputKey)` | `state["final_output_key"]` |

补充两条**和表一起读**的实现事实：

- **入口拓扑**是固定的：`START -> transparent -> supervisor -> (条件边) {专家…, FINISH -> finalize}`，
  每个专家都有一条强制回边 `专家 -> supervisor`；`finalize -> END`。占位图与四张生产图共用同一条拓扑，
  差异只在 YAML。
- **子图回灌只保留最后必要消息**：`GraphExpertFactory` 显式调用 `ReactAgent.call(messages)` 而不是把
  `ReactAgent` 注册成子图节点——框架的 `AgentToSubCompiledGraphNodeAdapter` 会合并子图的**整份**最终状态，
  而父图按 APPEND 合并 `decisions`/`trajectory_events`，那份副本会被再追加一次、内容成倍重复。
  显式调用只把专家的 output key 与最后一条 assistant 消息写回父图。

---

## 上下文策略说明

本框架的上下文策略是设计第 9 节的 **(a) 滑动窗口 + (c) output key 常驻注入**。两个参数在
`application.yml` 的 `ai.agent.graph.*` 下，读取点唯一（`AgentGraphBuilder.withContextBudget` ->
`GraphExpertFactory.expertConversation`）：

| 键 | 默认值 | 语义 |
| --- | --- | --- |
| `message-window` | `8` | 最近 **8 条**父图 `messages` 进入本次专家调用 |
| `max-prompt-tokens` | `8000` | 注入内容的估算预算；超预算时**从最旧的 messages 开始丢弃** |

### 专家能看到什么

- **近 8 条原始对话**（`messages` 通道的滑动窗口）。窗口按 `history.size() - messageWindow` 截取，
  只保留真正的 `Message` 类型；
- **全部专家 output key 的最新值**，通过注入的 `known_outputs` 摘要。`GraphExpertFactory.knownOutputs(...)`
  枚举**该图所有**专家（不只已跑过的）的 output key，每行形如
  `output_key | chars=NNN | 前 200 字脱敏摘要`。它是**一个 String**，不是 List——框架的
  `AgentLlmNode.renderTemplatedUserMessage()` 会跳过所有 `List` 值，用 List 会让占位符静默渲染为空；
- **上一轮反馈**（`guardrail_state`，含剩余预算与触发原因）通过 `{previous_feedback}` 注入。
  护栏触发时图就停住，因此这条目前只在将来有重入路径时才会真正渲染出内容；
- **自己的工具结果**：ReAct 循环内部由 `AgentLlmNode` ⇄ `AgentToolNode` 传递，那是子图内部消息，
  不回灌父图。

### 专家看不到什么

- **早于窗口的原始 messages**：超过 8 条的更早对话被丢掉，窗口内的消息如果撑爆
  `max-prompt-tokens`，也会从**最旧**的开始继续丢；
- **子图内部的中间推理与工具报文**：`ReactAgent` 用 `returnReasoningContents=false` 构建，
  父图只回灌最后一条必要消息；
- **被丢弃内容的原文不会以任何形式补回来**——`known_outputs` 里每个 output key 只有
  200 字脱敏摘要与原始字符数，模型据此知道"某个专家写了多长的东西"，但读不到全文。

### 为什么这是有意设计

1. **控 token**：每轮多一次路由调用，6~12 次调用的链路上，上下文膨胀会直接顶掉
   `maxTotalTokens` 并把一次正常运行打成降级；
2. **避免上下文污染**：把子图内部推理与工具报文全部回灌父图，会让后续专家把"别人的思考过程"
   当成事实证据，而事实门禁只校验最终交付物——污染发生在门禁之前就来不及了；
3. **与既有预算策略一致**：`OpenAiChatService.appendBoundedHistory` 用的就是同一条滑动窗口思路，
   图链路不引入第二套口径；
4. **诚实性由节点兜底**：每个 final author 的 `system_prompt` 都被要求写明
   "数据覆盖范围与缺失项"以及"因缺少 X 无法给出 Y"，因此窗口丢掉的证据不会变成
   "看起来完整但其实是猜的"结论。

> 在裁剪点旁的代码注释里同步标注了这条策略：
> `// 上下文策略：第 9 节方案 (a)+(c)（滑动窗口 + output_key 常驻注入）；理由：与 OpenAiChatService.appendBoundedHistory 的既有预算策略一致，且每轮多一次路由调用必须控 token`

---

### 验收命令

```powershell
cd springboot
# 占位图完整轨迹 + 五节 README + 轨迹重放/批量导出 + 降级后旧编排不可达
mvn -q "-Dtest=PlaceholderGraphAcceptanceTest,AgentGraphTopologyTest,TrajectoryReplayTest,TrajectoryBatchExportTest,NoLegacyOrchestrationOnDegradeTest" test
# 离线依赖树：不得出现被排除的 MCP artifact
mvn -o dependency:tree "-Dincludes=io.modelcontextprotocol.sdk:*"
# 全量后端（真实 DashScope 验收在这个命令里恒为 SKIPPED，见下一节）
mvn test
```

### 真实 DashScope 验收（凭据受限，单独运行）

默认全量测试**完全离线**：`RealDashScopeGraphAcceptanceTest` 带两个 JUnit 5 环境变量门
（`RUN_REAL_DASHSCOPE_TESTS=true` **且** `DASHSCOPE_API_KEY` 非空）。任一不满足时，整个类在 JUnit
的条件求值阶段就被跳过——Spring 上下文根本不会建立，因此默认构建既不起这个上下文，也不可能产生
任何 DashScope 流量。跳过的原因会写进 surefire 报告：

```text
<skipped message="Environment variable [RUN_REAL_DASHSCOPE_TESTS] does not exist ==&gt; 真实 DashScope 验收默认离线；需要 RUN_REAL_DASHSCOPE_TESTS=true"/>
```

只有显式提供**临时**凭据时才运行这一次真实的端到端验收：

```powershell
cd springboot
$env:RUN_REAL_DASHSCOPE_TESTS='true'
$env:DASHSCOPE_API_KEY='<temporary-key>'
mvn -Dtest=RealDashScopeGraphAcceptanceTest test
Remove-Item Env:RUN_REAL_DASHSCOPE_TESTS
Remove-Item Env:DASHSCOPE_API_KEY
```

- 凭据**只**从环境变量读取，绝不写入任何文件、轨迹或提交；跑完立刻用 `Remove-Item` 清掉两个变量。
- `.env.example` 里只有占位值（`DASHSCOPE_API_KEY=your_dashscope_api_key`），不是可用凭据。
  `RUN_REAL_DASHSCOPE_TESTS` 属于一次性 shell 环境，有意不出现在模板里。
- 验收自证的六条断言（设计 §16.2）：① 图链路注入点唯一解析到 `TracedChatModel`，且容器保留自动配置
  的原生 `DashScopeChatModel`（口径是"唯一入口 + 原生仍在"，不是 bean 总数）；② 真实模型是
  `qwen-plus`；③ provider usage 能取到 prompt/completion/total 三类 token；④ `placeholder_graph`
  的轨迹覆盖 `route -> model -> tool -> model -> ... -> FINISH -> finalize`；⑤ 学生、教练、驾校、
  管理员各有一次真实 Scope 冒烟（跑各自的生产图，断言闭集路由、真实 provider usage 与工具身份范围）；
  ⑥ `delivery` 安全（服务端脱敏、原样、不拼 HTML、不回显凭据）且事实字段由服务端提供。
- **替身边界（诚实声明）**：只有 MySQL/RAG 的数据层（mapper 与两个既有服务）在该测试里以 `@MockBean`
  的"空记录"读法注入，因此验收不依赖数据库、也不写任何运行记录行（直接走 `AgentGraphRegistry.runTraced`）。
  模型、图 YAML 与角色卡、四道工具门、身份 Scope 解析与轨迹记录全部是生产实现。
- **④ 的模型不确定性**：`tool` 步要求真实模型自己发起 `MOCK_EXAM_STATS` 调用。测试把"先调用该工具"
  写成明确指令，并在模型拒绝时最多重跑一次；若两次都没出现 `tool` 事件，测试会带着观测到的
  事件序列失败（不伪报通过）。
- 没有凭据时**不要**伪造结果：保持 SKIPPED，并把"真实 DashScope 验收"明确列为**人工验收项**。
