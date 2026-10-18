# Supervisor + N 专家图编排设计

**日期：** 2026-09-16

**状态：** 第一轮至第四轮设计补充清单已合并，完整功能快照基线已恢复，设计与实施计划同步维护中

## 1. 背景与现状

项目当前已经有学生驾考建议 Agent、教练/驾校/管理员角色 Agent、运行历史和只读业务工具，但生产编排仍主要由 Java Planner、Executor、Replanner 和确定性结果装配驱动。Spring AI Alibaba Agent Framework 与 Graph Core `1.1.0.0-RC2` 已在本地 Maven 依赖中，但当前业务代码尚未以图运行时承载四类角色链路。

本设计把提示词 `docs/agent-supervisor-graph-prompt.md` 转化为可实施的增量方案，核心约束如下：

- 正常路径每个决策都由 DashScope `qwen-plus` 产生；
- 四类角色使用同一个 Graph 运行时，图拓扑和角色卡由 YAML 注册；
- 学生旧接口继续作为主入口，内部接入学生图；
- 同步和异步共用图执行服务；
- `delivery` 是唯一权威交付物，旧结构化字段只是兼容投影；
- 数据范围、事实、来源和轨迹由服务端控制；
- 护栏、provider 故障或预算不足必须明确降级，不能静默退回规则编排；
- 默认测试离线，真实 DashScope 调用单独验收。

### 1.1 当前代码边界

后端是 Spring Boot 3.2.5、Java 17、Maven，前端是 Vue 3、Vite 5、Element Plus、Pinia。现有入口和运行历史包括：

- 学生：`DrivingAgentController`、`DrivingAdviceAgentService`、`DrivingAgentResponse`；
- 其他角色：`RoleAgentController`、`RoleAgentRuntime`、`RoleAgentAnalysisResponse`；
- 历史：`AiAgentRunService`、`BizAiAgentRun`、`AiAgentRunDetail`、`biz_ai_agent_run`；
- 事实工具、Scope 和白名单：`DrivingAgentToolRegistry`、`RoleAgentToolRegistry`、`AgentScopeResolver`、事实读取服务；
- 旧编排：`DrivingAgentPlanner|Executor|Replanner`、`RoleAgentPlanner|Executor|Replanner`；
- 普通聊天：`OpenAiChatService`，继续服务 `/api/ai/chat`。

当前运行历史保留 `tool_trace_json`，需要新增 `trajectory_json`。当前学生页由 `DrivingAgentPanel` 承载，角色页由 `RoleAgentWorkspace` 和 `RoleAgentResult` 承载，历史任务由 `AgentRunHistory` 展示。

## 2. 目标与非目标

### 2.1 目标

1. 用一个统一的 Spring AI Alibaba Graph 运行时承载学生、教练、驾校和管理员四张图。
2. 使 Supervisor 路由、专家 ReAct 动作、工具选择、是否继续工具循环、final author 交付物和兼容格式化都经过唯一的 `qwen-plus ChatModel`。
3. 保持现有同步请求格式和响应字段兼容，并增加可选的 `delivery`、`orchestration` 和运行详情轨迹。
4. 新增两个独立异步入口，使用进程内 4 工作线程 + 8 排队任务的有界执行器。
5. 在同步 40 秒、异步 120 秒预算内返回成功或明确降级结果。
6. 数据库默认保存脱敏轨迹，JSONL 导出默认关闭，前端提供可折叠时间线。
7. 页面默认同步、额外提供异步入口，同一页面只允许一个活动任务，并能在刷新后恢复最近的 `RUNNING` 任务。
8. 保留现有身份 Scope、工具白名单、安全脱敏策略、运行历史和普通聊天链路。

### 2.2 非目标

- 不重写或 fork Spring AI Alibaba 框架，不修改其版本号；
- 不为正常生产路径保留第二套图运行时或旧编排双路由；
- 不开放客户端指定 `userId`、`studentId`、`coachId`、`schoolId`、工具名或重试次数；
- 不新增审批、通知、预约、分配、发送等写操作工具；
- 不把 `STUDY_PLAN` 暴露到统一角色分析公开目录；
- 不把普通 `/api/ai/chat` 改为图编排；
- 不以队列或后端幂等合并不同提交；每次实际提交都是独立运行记录；
- 不在本设计中引入 Redis、MQ 或独立 Worker；
- 不在没有真实服务、凭据和数据合同前启用外部 MCP 数据源。

## 3. 已确认的产品与接口决策

| 主题 | 决策 |
| --- | --- |
| 同步接口 | 保留现有接口和请求/响应兼容，默认页面行为继续同步 |
| 异步接口 | 新增学生和角色两个独立异步入口 |
| 学生入口 | 只允许 `POST /api/ai/driving-agent/advice` 及其 `/async` 入口 |
| 角色入口 | 保留 `POST /api/ai/role-agent/analyses` 及其 `/async` 入口 |
| 学生图 | `student_driving_graph`，内部目标 `STUDY_PLAN` |
| 角色图 | `coach_teaching_graph`、`school_operation_graph`、`admin_governance_graph` |
| 学生窗口 | 请求 `windowDays` 映射为图 `periodDays`；缺省后端保持 90 天，前端正常默认 30 天 |
| 模型 | 图链路唯一 `qwen-plus` `ChatModel`；普通聊天继续使用 `OpenAiChatService` |
| 格式化 | final author 后增加一次兼容格式化模型调用，学生 `advice` 使用其短摘要 |
| 结果权威性 | `delivery` 唯一权威；旧字段是兼容投影；事实字段由服务端填充 |
| 同步预算 | 40 秒 |
| 异步预算 | 120 秒 |
| 护栏 | 默认 `maxRounds=16`、`maxLlmCalls=45`、`maxTotalTokens=60000`（2026-09-18 由 10/24 上调，依据见 §12.1 实测补注） |
| 异步资源 | 4 个工作线程、8 个排队任务；队列满快速拒绝 |
| 运行记录 | 每次提交创建独立记录；队列满不创建无法执行的 `RUNNING` 记录 |
| 页面活动任务 | 同一页面只允许一个活动任务；同步和异步互相占用活动状态 |
| 轮询 | 异步每 1 秒轮询，终态停止；失败不自动重复提交 |
| 轨迹 | 数据库默认开启，JSONL 默认关闭；保留 `tool_trace_json`，新增 `trajectory_json` |
| Markdown | `delivery` 只允许严格安全子集，前端清洗后渲染 |
| 配置 | `agent-graphs.yml` 只负责图拓扑和角色卡；现有 enum、目录和开关保留 |
| 开关 | 复用现有开关，开关开启后生产路径直接走图 |
| 旧代码 | 旧编排类保留为**兼容调用与历史读取组件**；**不得在护栏、provider 故障、超时、final author 失败等任何降级路径上执行**（见 §13.1），不驱动正常生产路径 |
| 测试 | 默认离线 stub；单独命令进行真实 DashScope 验收 |

## 4. 总体架构

```text
旧学生接口 / 旧角色接口
        |
        v
请求适配 + 当前身份 Scope + 请求护栏
        |
        v
AgentGraphExecutionService
  |       |        |         |
  |       |        |         +-- Result/Compatibility Assembler
  |       |        +------------ TrajectoryRecorder
  |       +--------------------- Guardrail/Deadline
  +----------------------------- AgentGraphRegistry
                |
                v
        YAML Graph Registry
                |
                v
START -> TransparentNode -> Supervisor(LLM)
                         -> Expert ReactAgent(model <-> tools)
                         -> Supervisor
                         -> Final Author(LLM)
                         -> FINISH -> finalize
                |
                v
事实字段填充 + qwen-plus 兼容格式化
                |
                v
delivery + 旧兼容字段 + orchestration + trajectory
```

### 4.1 组件职责

- `AgentGraphRegistry`：读取 `agent-graphs.yml`，校验角色卡并构建四张 `StateGraph`。
- `AgentGraphExecutionService`：统一启动同步/异步运行、准备状态、执行图、应用护栏和组装结果。
- `TracedChatModel`：图链路唯一模型入口，记录 provider usage、耗时、预算和模型事件。
- `TracedSupervisorEdgeAction`：执行独立路由调用、闭集校验、非法路由重试和路由轨迹。
- `AgentScopeResolver`/学生 Scope 解析器：从认证身份生成服务端数据范围。
- `DrivingAgentToolRegistry`/`RoleAgentToolRegistry`：服务端工具白名单和工具适配。
- 图链路工具授权：角色卡 `tools`、图归属、当前身份 Scope、输入 schema/客户端字段四道服务端校验；`analysisType` 只保留给旧编排链路和目录语义。
- `TrajectoryRecorder`：写数据库轨迹，并按开关写脱敏 JSONL。
- `AiAgentRunService`：创建、更新、查询和回收运行历史。
- `Result/Compatibility Assembler`：服务端填充事实字段，清洗 `delivery`，调用一次兼容格式化模型并生成旧字段投影。

### 4.2 生产路径

现有功能开关保持原名称和默认值：

- 学生图：`ai.agent.enabled`；
- 角色总开关：`ai.agent.role-agents.enabled`；
- 教练、驾校、管理员：现有 `coach-enabled`、`school-enabled`、`admin-enabled`。

开关开启后直接走图。旧类只保留**兼容结构处理与历史数据读取**用途，**不得在护栏、provider 故障、超时、final author 失败或兼容格式化失败等任何降级路径上执行**（见 §13.1），不形成第二条正常生产编排链路。旧接口的请求/响应兼容由新图入口适配，不重新调用旧编排类。

## 5. YAML 图注册表

文件：

```text
springboot/src/main/resources/agent-graphs.yml
```

YAML 只负责拓扑和角色卡；分析类型 enum/catalog、权限开关、Scope、工具实现和事实字段定义仍由 Java 服务端拥有。

YAML 使用提示词合同中的 `snake_case` 键名（`system_prompt`、`output_key`、`is_final_author`）；Java record 使用 camelCase 时，加载层必须显式启用 `SNAKE_CASE` 或逐字段 `@JsonProperty` 映射。

### 5.1 配置结构

```yaml
graphs:
  - graphId: student_driving_graph
    roleCode: STUDENT
    agentType: STUDENT_DRIVING
    supervisor:
      name: student_supervisor
      system_prompt: |
        你是学员理论学习 Agent 的调度者，只做路由决策。
      instruction: |
        基于当前输入、最近消息和已知专家输出，选择下一个专家或 FINISH。
      allowed_targets:
        - student_profile_expert
        - wrongbook_expert
        - exam_stats_expert
        - knowledge_expert
        - study_plan_author
        - FINISH
    experts:
      - name: student_profile_expert
        description: 读取当前登录学员本人的学习档案
        system_prompt: |
          只允许调用 STUDENT_PROFILE，输出事实和缺失项。
        output_key: student_profile_digest
        tools: [STUDENT_PROFILE]
        is_final_author: false
      - name: study_plan_author
        description: 汇总前序证据，产出学员理论练习建议
        system_prompt: |
          只能使用已确认事实，直接输出安全 Markdown。
        output_key: student_study_plan
        tools: []
        is_final_author: true
    guardrails:
      maxRounds: 10
      maxLlmCalls: 24
      maxTotalTokens: 60000
```

四张生产图与 final output key 固定如下：

| `graphId` | `roleCode` | `agentType` | final output key |
| --- | --- | --- | --- |
| `student_driving_graph` | `STUDENT` | `STUDENT_DRIVING` | `student_study_plan` |
| `coach_teaching_graph` | `COACH` | `COACH_TEACHING` | `coach_teaching_report` |
| `school_operation_graph` | `SCHOOL` | `SCHOOL_OPERATION` | `school_operation_report` |
| `admin_governance_graph` | `ADMIN` | `ADMIN_GOVERNANCE` | `admin_governance_report` |

### 5.2 启动期校验

应用启动阶段必须拒绝以下配置：

- `graphId`、`roleCode`、`agentType` 互相不匹配；
- Supervisor 合法目标不是闭集，或没有 `FINISH`；
- 合法目标引用不存在的专家；
- 工具名不在服务端工具注册表；
- 一张图没有或有多个 `is_final_author=true`；
- `output_key` 重复；
- YAML 使用错误的 camelCase 键（例如 `isFinalAuthor`、`outputKey`）导致字段静默丢失；
- Supervisor 或专家 system prompt 含 `{placeholder}`；
- Supervisor 声明工具或 output key；
- 角色卡工具归属与现有白名单冲突；
- 图与现有功能开关映射缺失。

错误必须 fail-fast，使应用启动失败，不在运行时静默跳过节点或回退固定顺序。

I2 的配置边界是：新增或删除一个**专家**（其工具已经存在于服务端注册表）只需要修改 `agent-graphs.yml`，编排层 Java 零改动。新增工具或新增角色类型时，除 YAML 外还必须登记服务端工具白名单、Scope 和功能开关；这类改动不属于“只改配置”的范围。

### 5.3 生产角色卡逐项映射

以下表格是提示词第 0.5.1 节的完整卡片合同。`tools` 是服务端注册名，不是客户端可传参数；`is_final_author=true` 的卡片是该图唯一交付物作者。

#### 学员图：`student_driving_graph`

| name | output_key | tools | is_final_author |
| --- | --- | --- | --- |
| `student_profile_expert` | `student_profile_digest` | `STUDENT_PROFILE` | false |
| `wrongbook_expert` | `wrongbook_digest` | `WRONG_BOOK` | false |
| `exam_stats_expert` | `exam_stats_digest` | `MOCK_EXAM_STATS` | false |
| `knowledge_expert` | `knowledge_evidence` | `KNOWLEDGE_SEARCH` | false |
| `study_plan_author` | `student_study_plan` | 空 | true |

Supervisor 合法目标为上述五张卡加 `FINISH`。`student_profile_expert`、`wrongbook_expert` 和 `exam_stats_expert` 只读取当前登录学生；`knowledge_expert` 只检索已经由事实或用户目标确认的章节；`study_plan_author` 只输出 Markdown 练习计划。

#### 教练图：`coach_teaching_graph`

| name | output_key | tools | is_final_author |
| --- | --- | --- | --- |
| `coach_roster_expert` | `coach_roster_digest` | `COACH_FACTS` | false |
| `theory_weakness_expert` | `coach_theory_digest` | `COACH_THEORY_STATS`, `COACH_THEORY_WEAKNESS` | false |
| `readiness_expert` | `coach_readiness_digest` | `COACH_READINESS` | false |
| `coach_knowledge_expert` | `coach_knowledge_evidence` | `KNOWLEDGE_SEARCH` | false |
| `teaching_plan_author` | `coach_teaching_report` | 空 | true |

Supervisor 合法目标为上述五张卡加 `FINISH`。所有教练事实工具只允许读取当前教练本人名下且同校的学员，专家输出必须包含覆盖范围和缺失项。

#### 驾校图：`school_operation_graph`

| name | output_key | tools | is_final_author |
| --- | --- | --- | --- |
| `school_load_expert` | `school_load_digest` | `SCHOOL_COACH_LOAD`, `SCHOOL_FACTS` | false |
| `school_review_expert` | `school_review_digest` | `SCHOOL_COACH_REVIEWS` | false |
| `school_progress_expert` | `school_progress_digest` | `SCHOOL_STUDENT_THEORY` | false |
| `school_funnel_expert` | `school_funnel_digest` | `SCHOOL_ENROLLMENT_FUNNEL` | false |
| `operations_author` | `school_operation_report` | 空 | true |

Supervisor 合法目标为上述五张卡加 `FINISH`。所有事实只限当前驾校；`operations_author` 不得提出通知、分配教练、审批报名等写操作。

#### 管理员图：`admin_governance_graph`

| name | output_key | tools | is_final_author |
| --- | --- | --- | --- |
| `platform_pulse_expert` | `admin_pulse_digest` | `ADMIN_FACTS`, `ADMIN_ONBOARDING`, `ADMIN_ENROLLMENT` | false |
| `data_quality_expert` | `admin_data_quality_digest` | `ADMIN_DATA_QUALITY` | false |
| `ai_governance_expert` | `admin_governance_digest` | `ADMIN_AI_GOVERNANCE` | false |
| `governance_author` | `admin_governance_report` | 空 | true |

Supervisor 合法目标为上述四张卡加 `FINISH`。管理员专家只返回平台聚合事实，不能返回个人明细、联系方式、财务凭据或治理写操作。

`agent-graphs.yml` 必须逐字承载提示词第 0.5.1 节给出的 19 张卡 `system_prompt` 全文，不得为了缩短配置而压缩或改写。原文已经包含共享历史语义的卡片必须原样保留；原文缺少该语义的非 final author 卡片只能在原文末尾追加“可以从对话历史中读取前序专家最近输出/反馈，但不得改写其事实”的约束句，不得改写原句。每个 final author prompt 必须保留数据覆盖范围、缺失项以及“因缺少 X 无法给出 Y”的要求。所有 prompt 仍不得包含 `{placeholder}`。

`RoleCardConfigTest` 必须用配置断言而不是依赖启动时自然语言错误来覆盖两类语义：每张非 final author 卡包含对话历史读取提示；每张 final author 卡包含覆盖/缺失要求。

## 6. 图拓扑与状态契约

### 6.1 拓扑

每张图都使用相同结构，节点和合法目标由 YAML 生成：

```text
START
  -> TransparentNode
  -> supervisor
       -> 条件边 expert_1
       -> 条件边 expert_2
       -> ...
       -> 条件边 final_author
       -> 条件边 FINISH
expert
  -> ReactAgent: AgentLlmNode <-> AgentToolNode
  -> 强制回边 supervisor
FINISH
  -> finalize
```

TransparentNode 不调用模型；框架中的 `TransparentNode` 实现 `NodeAction`，注册到异步 `StateGraph` 前必须使用 `AsyncNodeAction.node_async(new TransparentNode())` 包装。Supervisor 的条件边由 `TracedSupervisorEdgeAction` 执行；专家回 Supervisor 的循环来自图边，不由业务代码中的 `for`、`while` 或固定步骤表驱动。

### 6.2 状态键

| 状态键 | 合并策略 | 说明 |
| --- | --- | --- |
| `messages` | Append | 全图共享消息总线，永不覆盖 |
| `input` | Replace | 原始任务文本 |
| 每个专家的 `outputKey` | Replace | 专家最新完整输出 |
| `turn` | Replace | 当前 Supervisor 轮次 |
| `known_outputs` | Replace | 预拼好的 String；每行包含专家 output key、字符数和脱敏摘要 |
| `decisions` | Append | 历史路由决策数组 |
| `guardrail_tripped` | Replace | 已触发的护栏名称 |
| `final_author_locked` | Replace | final author 锁 |
| `final_author_key` | Replace | 当前图唯一 final output key |
| `llm_call_count` | Replace | 运行模型调用计数 |
| `total_tokens` | Replace | 运行总 token 计数 |
| `guardrail_state` | Replace | 剩余预算与触发原因 |
| `trajectory_events` | Append | 运行内轨迹事件 |

每次专家模型输出同时追加到 `messages` 并更新对应 `outputKey`。上下文采用最近 8 条 messages 加全部 output key 的摘要常驻注入；超出 prompt 预算时丢弃更旧 messages，不删除专家输出键。可选使用 `SummarizationHook` 压缩上下文，但不能替代事实输出键。

**上下文预算的实现落点（不得只声明配置）**：窗口裁剪与 `known_outputs` 拼接统一由编排层完成——专家节点构造用户消息前，按 `ai.agent.graph.message-window`（默认 8）截取最近消息，并把全部专家 output key 的 `key | chars=NNN | 首 200 字脱敏摘要` 拼成一个 String 注入；当拼接结果按 `ai.agent.graph.max-prompt-tokens`（默认 8000）估算超预算时，从最旧的 `messages` 开始丢弃，**任何情况下都不丢弃专家 output key**。`max-prompt-tokens` 与 `message-window` 必须有读取点，禁止出现"配置存在但无人读"。`ContextWindowBudgetTest` 必须断言：窗口保留最近 N 条、超预算时丢弃的是最旧 messages、全部专家 output key 在所有情况下都保留。

`known_outputs` 必须是预拼好的 **String**，例如每行 `key | chars=NNN | 首 200 字脱敏摘要`，不得使用 `List`、`Set` 或含有 List 字段的对象。框架 `AgentLlmNode.renderTemplatedUserMessage()` 会跳过 `messages` 键和所有 `List` 类型值；若 `known_outputs` 使用 List，占位符会静默渲染为空。instruction 不得引用 `{messages}`，需要消息内容时由编排层拼接为 String 键。`SupervisorRoutingContractTest` 或独立的 `ExpertInstructionInjectionTest` 必须断言渲染后的用户消息实际包含每个专家 output key 名称。

专家节点必须显式设置 `includeContents=true`，把父级 `messages` 整份透传到子图；子图结束时只把最后一条必要消息回灌父级，中间推理消息不回灌。`StateMergeContractTest` 必须包含负向断言：父级 `messages` 中不含子图内部中间推理消息。

注入方式固定为“共享 messages 自读为主 + instruction 显式注入为辅”：instruction 注入 `input`、`turn`、`known_outputs` 和上一轮路由反馈，不渲染 system prompt 中的占位符。

### 6.3 Supervisor 路由

每次 Supervisor 路由：

1. 使用唯一 `ChatModel` 调用一次 qwen-plus；
2. 最终 system message 同时包含 YAML 的 Supervisor prompt 和全部合法目标；
3. 要求模型返回结构化 `{"agent":"<target>"}`；
4. 非法值反馈上一次非法值并最多重试两次；
5. 三次仍非法则抛出编排错误，不使用固定专家顺序；
6. 写入 `route` 轨迹，包含决策、模型和调用序号。

`analysisType` 只描述用户目标和上下文，不限制 Supervisor 在该图的合法专家集合。合法集合由当前图 YAML 闭集决定。

### 6.4 专家 ReAct 与 final author 锁

普通专家使用 `ReactAgent` 的模型节点和工具节点循环。专家的“现在做什么”“是否继续工具”“工具名和参数”都由模型产生，工具执行由白名单和当前 Scope 校验。

**工具授权的唯一判定链（图链路）：** 每一次工具调用依次通过角色卡 `tools` 白名单、工具归属当前图、当前身份 Scope、输入 schema 与客户端可控字段拒绝。`analysisType` 不参与图链路工具授权；它只描述用户目标和上下文。旧 `RoleAgentExecutor` 链路继续沿用既有 `analysisType -> fixedToolNames` 门控，两套入口不得互相放宽。`KNOWLEDGE_SEARCH` 属于公开题库知识证据，不参与业务事实工具归属表，但同样经过上述四道校验。

`is_final_author=true` 的专家无工具，生成唯一 `delivery` 原文并写入自己的 output key。生成后设置 `final_author_locked=true`，并把该键写入 `final_author_key`；后续合法路由集合移除该 final author。如果模型再次请求该节点，路由动作拒绝执行并保持原 output key，不允许覆盖交付物。最终结果只能从 `final_author_key` 指向的 output key 读取，不能从 `messages` 猜最后一条。

### 6.5 逐轮调用序列

```text
TransparentNode                 无模型调用
Supervisor                      1 次路由模型调用
Expert AgentLlmNode             决定工具/继续/结束
Expert AgentToolNode            执行白名单工具
Expert AgentLlmNode             工具后再次由模型决定
专家完成                        强制回 Supervisor
Supervisor                      再次路由模型调用
Final Author                    1 次交付物模型调用
FINISH -> finalize              读取 final output key
Compatibility Formatter         1 次叙事兼容格式化调用
```

正常路径不固定专家顺序。模型调用计数包括 Supervisor、专家 ReAct、final author、兼容格式化和非法路由重试；`maxLlmCalls=45` 必须大于正常路径最低需求并作为异常护栏（原为 24，按"每次派发=1 次调用"估算，未计入专家 ReAct 多轮；实测修正见 §12.1）。

## 7. 模型与配置

### 7.1 ChatModel

新增 `com.alibaba.cloud.ai:spring-ai-alibaba-starter-dashscope`，版本由现有 Spring AI Alibaba BOM 管理。DashScope 配置使用现有 API key 配置，模型固定为 `qwen-plus`。

该 starter 的 `1.1.0.0-RC2` 构件已存在于本机 Maven 本地仓库，新增依赖应支持离线构建，不应把网络不可用误判为设计或 API 问题。实施阶段必须用 `mvn -o -q ...` 验证依赖可离线解析。

图链路只注入一个经过记账包装的 `ChatModel`：

```text
DashScope qwen-plus
       -> TracedChatModel
          -> usage/token/deadline/trajectory
```

原始 DashScope 模型不能作为第二个可被图链路自动选择的 `ChatModel` 候选暴露。启动测试必须断言图链路候选唯一。Supervisor、专家、final author 和兼容格式化全部经过该入口。普通 `/api/ai/chat` 继续由 `OpenAiChatService` 服务；其 usage 可以写入同一 recorder，但不进入图编排。

**收敛口径：** 新增 starter 后自动配置仍会注册原生 `DashScopeChatModel`，本设计不要求通过关闭自动配置消灭它。要求是 `AgentGraphModelConfiguration -> TracedChatModel` 的图链路解析结果唯一，并通过 `@Primary` 或 `@ConditionalOnMissingBean` 收敛；`ChatModelAvailabilityTest` 断言图链路解析唯一，而不是容器内 `ChatModel` bean 总数唯一。

每次模型调用从当前运行剩余 deadline 扣除 timeout，禁止单个专家耗尽整个请求预算。模型输入先经过 `RoleAgentSensitiveDataPolicy`，模型输出进入结果或轨迹前也要经过同一策略。

### 7.2 新增图配置

```yaml
ai:
  agent:
    graph:
      sync-max-execution-millis: 40000
      async-max-execution-millis: 120000
      max-rounds: 10
      max-llm-calls: 24
      max-total-tokens: 60000
      max-prompt-tokens: 8000
      message-window: 8
      trajectory:
        database-enabled: true
        jsonl-enabled: false
        jsonl-path: logs/agent-trajectory.jsonl
      executor:
        workers: 4
        queue-capacity: 8
```

现有开关默认值不改。后端分析窗口默认仍为 90 天；前端正常提交默认仍为 30 天。

## 8. API 与结果合同

### 8.1 学生接口

公开学生请求格式保持：

```json
{
  "subject": 1,
  "windowDays": 30,
  "goal": "提升理论考试通过率",
  "topK": 3
}
```

学生旧入口：

```text
POST /api/ai/driving-agent/advice
```

学生异步入口：

```text
POST /api/ai/driving-agent/advice/async
```

服务端只从当前登录身份解析学生 Scope，不接受客户端 `studentId`。请求固定映射到 `student_driving_graph` 和内部 `STUDY_PLAN`；`STUDY_PLAN` 不出现在统一角色分析公开目录。

### 8.2 角色接口

请求格式和现有分析目录保持：

```json
{
  "analysisType": "TEACHING_PLAN",
  "periodDays": 30,
  "focus": "近期理论教学风险"
}
```

同步入口：

```text
POST /api/ai/role-agent/analyses
```

异步入口：

```text
POST /api/ai/role-agent/analyses/async
```

教练、驾校和管理员沿用现有固定 enum/catalog、Scope 和功能开关。`analysisType` 是用户目标和上下文，不是 Supervisor 专家白名单。

图链路不会把 `analysisType` 绑定到专家工具集合；角色卡声明的工具由图注册表和服务端授权入口决定。`analysisType` 仍写入运行请求上下文，供提示词和兼容字段使用。

### 8.3 同步响应

同步响应保持现有 `RoleAgentAnalysisResponse` 和 `DrivingAgentResponse` 的字段及构造兼容，并增加可选字段：

```json
{
  "runId": 123,
  "degraded": false,
  "delivery": "# 教学计划\n\n...",
  "orchestration": {
    "graphId": "coach_teaching_graph",
    "turns": 4,
    "llmCallCount": 11,
    "inputTokens": 2380,
    "outputTokens": 1640,
    "totalTokens": 4020,
    "finalAuthor": "teaching_plan_author",
    "guardrailTripped": null,
    "degraded": false
  }
}
```

`delivery` 是 final author 生成并清洗后的完整 Markdown。旧角色字段 `summary`、`priorities`、`recommendations`、`actions`、`situation`、`warnings` 和学生 `advice` 都是兼容投影。

兼容格式化模型只生成叙事字段：

```text
summary
priorities
recommendations
actions
situation
warnings
```

服务端填充以下事实字段，不接受模型覆盖：

```text
facts
coverage
sources
steps
学生统计字段
```

学生 `advice` 使用格式化模型产生的短摘要。格式化调用失败时保留完整 `delivery` 和服务端事实，并标记 `DEGRADED`；不得把格式化失败静默伪装成成功。

#### 合同兼容机制

`RoleAgentAnalysisResponse` 是 record，现有代码包含多个旧构造器，且运行时和测试存在全参构造调用。新增 `delivery` / `orchestration` 时必须沿用项目既有的“新增字段 + 旧签名委托构造器”模式，保证现有构造点不被破坏。`AiAgentRunDetail` 同样是 record，新增 `graphId`、`delivery`、`orchestration`、`trajectory` 时必须保留旧签名委托构造器，并同步更新 `AiAgentRunService.detail()` 和 controller 测试。`DrivingAgentResponse` 是 class，现有三个构造器也必须保留，通过委托构造器补齐新字段。

验收要求：`git diff` 不应把既有构造点整体改写为不兼容签名；`RoleAgentContractTest`、`AiAgentRunControllerTest` 和 `AiAgentRunServiceTest` 必须原地通过。

### 8.4 异步提交与运行详情

异步提交立即返回：

```json
{
  "runId": 123,
  "status": "RUNNING",
  "graphId": "student_driving_graph"
}
```

结果统一从以下接口查询：

```text
GET /api/ai/agent-runs/{runId}
```

详情在现有 `AiAgentRunDetail` 基础上增加 `graphId`、`delivery`、`orchestration` 和可选 `trajectory`。详情按当前用户和角色过滤，过期或不属于当前用户的记录不能读取。

运行记录继续以 `agentType` 标识入口；本次设计不新增 `analysis_type` 数据库列。学生内部目标 `STUDY_PLAN` 写入运行请求 JSON/图执行上下文，运行详情通过 `agentType=STUDENT_DRIVING`、`graphId=student_driving_graph` 和脱敏 request 展示，不加入公开角色目录。

### 8.5 运行状态

```text
RUNNING -> SUCCEEDED
RUNNING -> DEGRADED
RUNNING -> FAILED
```

同步接口对于成功和降级都返回 HTTP 200 + `R.ok(result)`。参数校验、权限、限流和异步队列满等边界错误继续使用现有错误响应，不伪装成降级。

## 9. 同步、异步与页面活动任务

### 9.1 同一个执行服务

同步和异步都调用 `AgentGraphExecutionService`：

- 同步在当前请求线程执行，40 秒总预算；
- 异步提交到有界进程内执行器，120 秒总预算；
- 图、状态、模型、工具、护栏、结果组装和历史更新逻辑只有一份。

### 9.2 有界执行器

```text
ThreadPoolExecutor
  corePoolSize = 4
  maxPoolSize  = 4
  queue        = ArrayBlockingQueue(8)
  rejection    = AbortPolicy
```

提交顺序：先通过 4 + 8 的容量准入，再创建 `RUNNING` 记录，最后提交任务。容量不足立即拒绝且不创建孤儿 `RUNNING` 记录。应用关闭或意外提交失败时，不能留下无法执行的 `RUNNING`；已有记录由 `expiresAt` 和现有 stale recovery 逻辑回收为 `FAILED`。

每次提交都是独立运行记录，不做请求内容幂等合并。异步失败不自动重复提交，历史页面的手动重试才会创建新的独立运行记录。

### 9.3 页面单活动任务

学生页和角色 Agent 页各自以 `pageKey + agentType` 维护运行会话：

```text
activeRunId
mode: SYNC | ASYNC
status
pollingTimer
result
```

以下状态均属于活动任务：已入队、`RUNNING`、正在轮询。活动任务存在时，页面的同步和异步入口都禁用；同步请求也占用相同的活动状态。任务进入 `SUCCEEDED`、`DEGRADED` 或 `FAILED` 后才解锁。

异步提交后每 1 秒查询运行详情；终态停止轮询并展示 `delivery`、旧字段、事实和轨迹。瞬时网络错误只保留活动状态并继续轮询，不自动再次提交。

页面卸载只清理前端定时器，不取消后端任务。重新进入页面时查询当前用户、角色和 `agentType` 的最近运行记录，自动恢复最近的 `RUNNING` 任务。后端 `recoverStale` 将超过 `expiresAt` 的任务标记为 `FAILED`，避免永远轮询。

不同页面互不锁定；页面约束不改变后端每次提交创建独立运行记录的规则。

## 10. 兼容格式化与安全 Markdown

### 10.1 格式化输入边界

兼容格式化调用只接收已清洗的 `delivery`、服务端事实、服务端轨迹摘要、角色和分析类型。它不能执行工具、查询数据库或改变事实数字。格式化结果需要经过 JSON 结构校验、敏感数据策略、长度限制和旧 DTO 组装校验。final author 的 Markdown 也必须经过 `RoleAgentNarrativeVerifier`：其允许引用的事实 token 集来自服务端构造的 `trusted_role_data`，不得因为 prompt 中出现了数字或对象名称就把未被事实支持的内容写入交付物。该事实词约束同时适用于四张图和兼容格式化调用。

#### 10.1.1 事实约束的适用方法与调用约束

事实约束对 `delivery` 只使用**布尔门禁**语义，调用约束如下：

1. 只使用 `isSafe(...)` 的布尔返回，禁止对 `delivery` 调用 `verifiedOrFallback(...)`。后者会经过 `bound(...)`，把结果压平并截断到 180 个码点，不能用于完整 Markdown 交付物；
2. 校验时不得传入 `deterministicSummary`。该参数要求候选文本的数字集合与摘要数字集合完全相等，不适用于完整报告；数字约束按 10.1.2 的抽取式断言执行；
3. 校验前必须完成脱敏：`delivery` 先经 `RoleAgentSensitiveDataPolicy.redactModelText(...)`，再对脱敏后的文本校验。不得先对原始敏感文本校验或计算 hash；
4. 校验失败必须按 10.1.6 处理，不能静默替换成未标注的模板结果。

现有 `verifiedOrFallback(...)` 仅保留给不超过 180 字的叙事摘要与兼容格式化字段，不得用于 `delivery`。验收时，超过 180 字且包含换行的合法 `delivery` 必须保持长度和换行结构不变。

#### 10.1.2 校验对象分层

`delivery` 的事实约束不是把整篇文本喂进词表消费，而是分层抽取式断言：

| 类别 | 抽取方式 | 通过条件 |
| --- | --- | --- |
| 数字（含量、分、率、次数、天数） | 抽取全部数字 token | 每个数字都能在 `trusted_role_data` 对应的服务端事实中找到同值项 |
| 专有名词（学员/教练/驾校显示名） | 与事实行的 `displayName` 匹配 | 只能命中已存在的事实行；同名多行且无法区分时拒绝 |
| 状态词 | 匹配既有 `STATUS_WORDS` | 该状态由对应事实行支持 |
| 动作词 | 匹配写操作动词表 | 命中写操作语义即拒绝 |

除上述四类外，其余自然语言文本不做事实词表约束，标题、连接词、建议用语和解释性说明均可放行。以下旧规则不适用于 `delivery`，实现必须显式关闭或调整：

- 单个句子内数字超过 1 个即拒绝；Markdown 表格单元格可以包含多个事实数字；
- 同一个人名全篇只能出现一次；长报告允许跨章节重复提及同一事实主体；
- 旧 `ACTION_WORDS` 中与只读业务事实冲突的“安排”“预约”规则，按 10.1.3 收窄。

#### 10.1.3 词表边界

1. `delivery` 只拦截真正的写操作语义：`提交`、`审批`、`批准`、`分配`、`通知`、`发送`、`删除`、`创建`、`修改状态`、`变更状态`及对应英文词。“安排”“预约”是只读业务词（例如待办预约数、预约记录），不得单独触发拒绝；只有与写操作宾语组成写入语义时才拒绝；
2. 每张图的 `allowedTokens` 必须由该图事实集预置状态词，状态词从事实行状态字段派生，不依赖对服务端文本 tokenize 的偶然命中；
3. `knowledge_expert` 的题库证据属于公开知识，不是业务事实。引用题库知识只做 Markdown 安全子集和敏感数据约束，不做事实 token 约束。

#### 10.1.4 分句与结构约束

`delivery` 允许 Markdown 表格，因此分句规则必须把 `|` 和行边界都作为分隔符，保证表格单元格分别校验。取消“同一人名全篇仅一次”，改为“同一句内同一人名只能绑定一组事实”。这些调整只作用于 `delivery` 路径；不超过 180 字的叙事摘要与兼容格式化字段继续沿用既有 `isSafe` 规则。

#### 10.1.5 兼容格式化的校验方式

兼容格式化返回结构化 JSON。事实约束必须逐字段作用于叙事字段值：`summary`、`priorities[]`、`recommendations[]`、`actions[]`、`situation`、`warnings[]`。不得把序列化后的 JSON 信封整体送入事实校验，否则字段名会被错误判为不安全。`facts`、`coverage`、`sources`、`steps` 及学生统计字段由服务端直接填充，不参与模型输出校验。任一叙事字段失败时，该字段整体降级，不能影响已通过的 `delivery` 或其他字段。

#### 10.1.6 事实约束失败后的行为

`delivery` 未通过事实约束时必须按以下顺序处理：

1. 重试一次 final author 生成，把失败原因作为反馈注入本轮用户消息；该调用计入 `maxLlmCalls` 和 `maxTotalTokens`；
2. 重试仍失败时进入 §12.2 的明确降级出口：`degraded=true`、`status=DEGRADED`、`delivery` 非空，并写明“交付物未通过事实约束，以下为降级输出”。正文由已生成的部分内容和 `RoleAgentNarrativeTemplates` 的最小兜底文本构成；
3. 轨迹写入 `finalize` 事件，设置 `degraded=true` 和 `guardrailTripped=DELIVERY_FACT_CONSTRAINT`；
4. 禁止用未标注的确定性模板伪装成功。事实校验重试是服务端反馈，不改变正常路径交付物必须由模型产出的 I0 约束。

### 10.2 Markdown 子集

允许：标题、段落、粗体、列表、引用、表格和代码文本。

禁止：原始 HTML、脚本、事件属性、iframe、图片、外部嵌入资源和非 HTTPS 链接。前端必须使用安全 Markdown parser/render pipeline 清洗后展示，不得把模型输出直接交给未经清洗的 `v-html`。

## 11. 轨迹、历史与脱敏

### 11.1 存储

`biz_ai_agent_run` 新增：

```text
trajectory_json
```

保留旧字段：

```text
tool_trace_json
```

本设计有意偏离提示词第 7 节“recorder 默认关闭”的约定：数据库轨迹默认开启，理由是运行详情必须可解释、页面时间线必须可恢复；JSONL 文件导出保持默认关闭。补偿措施是轨迹只保存脱敏后的 hash、字符数、token、耗时和最多 200 字摘要，并随运行记录按现有保留策略清理。JSONL 仍支持独立路径和开关配置。`tool_trace_json` 继续为旧历史/兼容调用提供工具摘要，`trajectory_json` 保存完整但脱敏的图事件。

### 11.2 事件合同

事件类型：

```text
route | model | tool | guardrail | finalize
```

事件至少包含：

```json
{
  "seq": 7,
  "event": "model",
  "runId": 123,
  "graphId": "coach_teaching_graph",
  "role": "COACH",
  "agent": "theory_weakness_expert",
  "model": "qwen-plus",
  "turn": 2,
  "llmCallIndex": 6,
  "systemPromptHash": "sha256:...",
  "decision": "调用 COACH_THEORY_WEAKNESS",
  "inputChars": 1840,
  "inputHash": "sha256:...",
  "outputChars": 420,
  "outputHash": "sha256:...",
  "promptTokens": 910,
  "completionTokens": 188,
  "totalTokens": 1098,
  "usageSource": "provider",
  "outputKey": "coach_theory_digest",
  "durationMs": 870,
  "summary": "已读取理论薄弱章节统计，返回 3 个重点章节",
  "toolCalls": [
    {"name": "COACH_THEORY_WEAKNESS", "argsHash": "sha256:...", "ok": true, "resultChars": 412}
  ],
  "degraded": false
}
```

每个事件必须包含 `turn`（当前 Supervisor 轮次，入图前事件为 0）、`llmCallIndex`、`model`、`systemPromptHash`、`inputHash`、`outputHash`、`usageSource`、`decision` 和 `outputKey`。`usageSource` 只能是 `provider` 或 `estimate`：前者表示 token 来自 `ChatResponse` provider usage，后者表示由框架 `TokenCounter` 估算；两者不得混在同一字段而不标记来源。配置不变时 `systemPromptHash` 必须稳定，路由 prompt 修改后必须变化。

每个工具事件必须包含结构化 `toolCalls` 数组；工具参数只保存脱敏后的 hash 与字符数，不保存原文。工具事件记录工具名和状态；路由事件记录合法目标和最终决策；guardrail 事件记录触发项、调用序号和已消耗 token；finalize 记录 final author、delivery 长度和结果状态。

所有模型输入、工具参数、输出和摘要先经过 `RoleAgentSensitiveDataPolicy`。hash 必须基于脱敏后的文本计算，不得对原始敏感文本先 hash 后落盘。只保留角色、agent、模型、hash、字符数、token、耗时、决策、工具状态和最多 200 字符脱敏截断摘要；不得保存完整 prompt、完整工具参数、完整模型输出、密钥、JWT、SQL、密码或完整手机号。

### 11.3 人可读轮次日志

除结构化事件外，轨迹 recorder 按轮次输出人类可读日志，并与轨迹 JSONL 共用同一启用开关：

```text
[Turn N] node=<node> llm=<model>#<idx> tool=<name> decision=<...> output_key=<...>
```

日志不能包含 prompt、工具参数或模型输出原文，但必须包含每次 LLM 调用的输入与输出摘要。摘要是经 `RoleAgentSensitiveDataPolicy` 脱敏后截断至最多 200 字符的片段，与 §11.2 事件合同的 `summary` 字段口径一致。只凭该日志即可重放 `supervisor -> 专家A -> 专家B -> supervisor -> ... -> FINISH` 的轮次序列。新增 `TrajectoryReplayTest` 验证日志顺序、调用序号连续和 `FINISH` 终止。

### 11.4 批量场景导出

提供独立批量模式：输入 JSONL，每行一个场景及请求参数；流程结束后按下列结构输出 JSONL：

```json
{
  "scenario": "student-no-exam-history",
  "messages": ["脱敏后的消息摘要"],
  "outputs": {"student_study_plan": "..."},
  "decisions": ["exam_stats_expert", "study_plan_author", "FINISH"],
  "final_output": "...",
  "orchestration": {}
}
```

批量入口使用独立的 `@Profile("trajectory-batch")` runner 或等价独立 `main`，不进入生产启动路径，默认关闭且输出路径可配。`TrajectoryBatchExportTest` 至少导出 3 个场景，断言字段完整并且每条 `decisions` 以 `FINISH` 结尾。

### 11.5 结构化日志与流式边界

每轮模型调用输出结构化日志：

```text
ai_agent_llm requestId=... runId=... graphId=... agent=... model=... llmCallIndex=... inTokens=... outTokens=... durationMs=...
```

工具调用沿用现有 `ai_agent_tool` 日志风格。日志不得包含 prompt 原文、工具参数原文或敏感字段。图编排接口不提供 SSE；如果未来引入，必须在响应中明确标注 `streaming_mode=post_hoc_chunked`，只能在流程结束后分块推送，禁止发送假 token 流或假进度文案。

## 12. 降级和护栏

### 12.1 护栏默认值

```text
maxRounds      = 16
maxLlmCalls    = 45
maxTotalTokens = 60000
sync deadline  = 40000 ms
async deadline = 120000 ms
```

> **2026-09-18 实测修正（原值 10 / 24）**：本节的预算表按"每次派发 = 1 次模型调用"核算，
> 把专家 ReAct 多轮寄托在 24 的"约 2 倍余量"里。真实运行轨迹
> （`biz_ai_agent_run.trajectory_json`，school 图 9 轮 24 次调用）显示：4 个专家共 15 次
> （`school_review_expert` 一个占 6 次），Supervisor 9 次；24 次在 D≈10 处被吃光，图在最后
> 一个专家停住、**final author 一次都没跑**，交付物只剩降级兜底文案。即"余量"被它本该吸收的
> ReAct 多轮本身吃掉了。现取值 45 覆盖"4 专家全部派发 + 复核余量"（约 34 次）并留失控检测余量。
> 配套把 `maxRounds` 提到 16（原 10 在 D=9~10 就会先触发）。
> **仍未解决**：45 次调用 × 实测约 1 秒/次 ≈ 45 秒 > 同步 40 秒预算，长跑会改撞 `maxDeadline`；
> 正确出路是角色页长任务走 `/ai/role-agent/analyses/async`（120 秒预算），而不是继续加大预算。

正常路径模型调用数按“每次派发都需要一次路由调用”核算，路由次数等于被派发节点数。以 5 张卡的学生/教练/驾校图（4 名专家 + 1 名 final author）为例：

| 口径 | 计算 | 合计 |
| --- | --- | ---: |
| 退化下限（只派发 1 名专家后直接交付） | 1 专家 + 2 路由 + 1 交付物 + 1 格式化 | **5 次** |
| 全量扇出（4 名专家各派发一次） | 4 专家 + 5 路由 + 1 交付物 + 1 格式化 | **11 次** |

管理员图为 4 张卡（3 名专家 + 1 名 final author）：

| 口径 | 计算 | 合计 |
| --- | --- | ---: |
| 退化下限 | 1 + 2 + 1 + 1 | **5 次** |
| 全量扇出 | 3 专家 + 4 路由 + 1 交付物 + 1 格式化 | **9 次** |

上述均未计入专家 ReAct 多轮、非法路由重试与 §10.1.6 的交付物重试。同步 40 秒预算应按全量扇出核算：5 卡图 11 次调用时单次平均可用时间约 **3.6 秒**，管理员图 9 次调用时约 **4.4 秒**。同步入口定位为短路径且允许降级，异步入口是长链路的主要推荐路径；`maxLlmCalls=24` 对 5 卡图全量扇出保留约 2 倍余量，可用于 ReAct 多轮与重试。

每个模型调用 timeout 固定为 `min(25s, 剩余预算 × 0.6)`，并从当前运行剩余 deadline 扣除，禁止单个专家耗尽整个请求预算。真实验收必须记录同步路径的实际调用次数和耗时分布。`SyncLatencyBudgetTest` 断言 timeout 会随剩余预算收缩。

预算不足时优先保证 final author 的一次完整模型生成；连 final author 都无法调用时，才进入明确标注的降级出口。

### 12.2 降级合同

护栏触发、provider 故障、final author 失败或兼容格式化失败时：

- 运行正常结束而不是抛 500；
- `degraded=true`；
- 历史状态为 `DEGRADED`；
- `delivery` 非空并明确写出“因达到哪个上限或哪类故障提前终止，以下为降级输出”；
- 轨迹写 `guardrail` 或带 `degraded=true` 的 `finalize`；
- `orchestration.guardrailTripped` 非空；
- 同步接口返回 HTTP 200 + `R.ok(degradedResult)`。

请求校验、权限、限流、队列满和运行详情越权属于边界错误，不转化为 `DEGRADED`。

## 13. 现有代码处置

| 现有组件 | 处置 |
| --- | --- |
| `RoleAgentRuntime` | 改造成统一图运行入口和结果协调器 |
| `DrivingAdviceAgentService` | 保留学生旧接口适配职责，内部改接学生图 |
| `RoleAgentPlanner` | 不再驱动正常路径；仅保留兼容结构处理、历史读取和测试夹具并标记退役（不得在降级路径执行，见 §13.1） |
| `RoleAgentExecutor` | 不再驱动正常路径；仅保留兼容结构处理、历史读取和测试夹具并标记退役（不得在降级路径执行，见 §13.1） |
| `RoleAgentReplanner` | 不再根据 Java 状态决定正常重试；仅保留兼容结构处理、历史读取和测试夹具并标记退役（不得在降级路径执行，见 §13.1） |
| `DrivingAgentPlanner` | 学生正常路径不再使用；仅保留兼容结构处理、历史读取和测试夹具并标记退役（不得在降级路径执行，见 §13.1） |
| `DrivingAgentExecutor` | 学生正常路径不再使用；仅保留兼容结构处理、历史读取和测试夹具并标记退役（不得在降级路径执行，见 §13.1） |
| `DrivingAgentReplanner` | 学生正常路径不再使用；仅保留兼容结构处理、历史读取和测试夹具并标记退役（不得在降级路径执行，见 §13.1） |
| `RoleAgentNarrativeService` | 改造成兼容格式化、provider/护栏降级出口，不生成正常路径模板结论 |
| `RoleAgentNarrativeTemplates` | 正常路径不使用；仅允许在明确 `DEGRADED` 出口生成带标记的最小兜底文本 |
| 事实工具、Scope、白名单、历史、脱敏策略 | 继续复用，并接入 Graph 节点和统一轨迹 |
| `OpenAiChatService` | 普通聊天继续使用，不承担图编排 |

生产路径不保留“图失败后静默调用旧 Planner”的隐式 fallback。旧组件只能用于**兼容结构处理或历史数据读取**；旧接口的显式兼容调用仍由图入口处理，并写入运行状态和轨迹；**不得出现在任何降级路径上**（见 §13.1）。

### 13.1 降级权限约束

`RoleAgentPlanner|Executor|Replanner` 和 `DrivingAgentPlanner|Executor|Replanner` 在护栏触发、provider 故障、超时、final author 失败或兼容格式化失败等任何降级路径上都不得执行。它们只保留三类非编排用途：历史数据读取兼容、既有 plan/step 结构的反序列化或展示兼容、测试夹具。旧接口的显式兼容调用必须进入新图入口，不能调用这些旧类。

降级出口只能由“已经生成的 `delivery` + `RoleAgentNarrativeTemplates` 的最小兜底文本”构成，并必须写明降级原因；不得通过旧的 `plan -> execute -> replan` 重新编排来填充正常或降级结果。任何代码路径都不得出现“图执行失败后调用旧 Planner 重新编排”。`NoLegacyOrchestrationOnDegradeTest` 使用抛异常的 stub `ChatModel` 触发全部降级出口，断言旧 Planner、Executor、Replanner 的调用次数均为 0。

## 14. 安全不变量 I0-I5

### I0：全链路 LLM 参与

正常路径中的 Supervisor 路由、专家每次动作、工具选择、是否继续、final author 和兼容格式化都必须有真实 `qwen-plus` 调用。Java 只做结构校验、Scope、工具执行、状态合并和护栏。Provider 故障不能静默切换到规则编排。

### I1：Supervisor 只路由

Supervisor 不持有工具、不写专家 output key、不生成交付物，只产生闭集 `{专家名} ∪ {FINISH}` 的路由值。

### I2：循环由图边产生

拓扑固定为 `START -> supervisor -> 专家 -> supervisor`。新增或删除一个工具已经存在于服务端注册表中的专家，只改 `agent-graphs.yml`，编排层 Java 零改动；不使用固定专家顺序或以 `while(round < ...)` 驱动生产循环。新增工具或新增角色类型还必须登记服务端工具白名单、Scope 和功能开关，不属于“只改 YAML”的范围。

### I3：状态合并

`messages` 只 Append；每个专家 output key 只 Replace；模型输出同时进入两者；子图内部中间推理不回灌父级消息，只回灌最后一条必要消息。

### I4：交付物唯一来源与降级

交付物只从 final author output key 读取。final author 写入后锁定，不能再次派发覆盖。三条护栏任一触发都要正常结束、返回非空 `DEGRADED` 结果并说明原因。

### I5：安全与可观测

所有工具经过服务端 Scope 和白名单双校验；客户端不能控制身份、工具和重试；每次路由和模型调用都写可开关的脱敏轨迹；密钥、JWT、SQL、手机号、密码等不能进入模型输入或轨迹。

## 15. 前端设计

### 15.1 学生页

修改 `DrivingAgentPanel`：

- 保留当前科目、窗口和目标表单；
- 保留默认“生成建议”同步按钮；
- 增加独立异步入口；
- 同步/异步共享 loading 和 active run 状态；
- 结果同时展示服务端事实统计、`advice`、`delivery` 和 `orchestration`；
- 增加默认折叠的轨迹时间线；
- 页面进入时恢复最近学生 `RUNNING` 任务；
- 终态后刷新历史列表；
- 手动重试创建新运行记录，不自动重复提交。

### 15.2 角色 Agent 页

修改 `RoleAgentWorkspace`、`RoleAgentResult` 和运行历史组件：

- 保留现有分析目录和 periodDays/focus 表单；
- 增加异步入口，默认仍同步；
- 结果先展示安全 Markdown `delivery`，再展示旧结构化字段；
- 展示 `facts`、`coverage`、`sources`、`orchestration`；
- 增加 route/model/tool/guardrail/finalize 折叠时间线；
- 自动恢复当前角色和 `agentType` 最近的 `RUNNING` 任务；
- 旧历史缺失新增字段时显示兼容空态。

### 15.3 安全渲染

前端引入或复用严格 Markdown parser，明确禁止原始 HTML、脚本、事件属性、iframe、图片、外部资源和非 HTTPS 链接。模型原文不直接进入未经清洗的 `v-html`。

## 16. 测试与验收

### 16.1 默认离线测试

本节的“启动测试”统一指图链路最小上下文测试：使用 `ApplicationContextRunner`（或带显式 `@Import` 的 `@SpringJUnitConfig`）装配 `AgentGraphModelConfiguration`、图注册表和离线 stub `ChatModel`，不启动完整 Spring Boot 应用。现有测试基座没有 `@SpringBootTest`，并且完整启动会引入 MySQL、Redis、Milvus 等外部配置；任何图链路解析唯一、非法配置 fail-fast 和生产/测试 registry 隔离断言都必须在该基座中真实执行。测试类必须记录至少一次启动成功日志。

**该切片有意排除 starter 自动配置，因此它证明不了“容器内不存在 bean 歧义”。** 自动配置冲突（chat/embedding/tool）必须由 §16.3 M1 的**一次性全上下文核验**单独覆盖，不能以最小切片的绿色冒充。

默认 Maven 测试使用 stub `ChatModel`，不访问 DashScope：

- `GraphTestContext`：用 `ApplicationContextRunner` 或显式 `@SpringJUnitConfig` + `@Import` 装配图链路最小上下文和离线 stub，不启动完整应用；
- `ChatModelAvailabilityTest`：断言图链路注入结果唯一解析到 `TracedChatModel`，不要求容器内 `ChatModel` bean 总数为 1；
- `AgentGraphTopologyTest`：透明入口、闭集路由、专家回边和 final author；
- `RoleCardConfigTest`：加/删 YAML 卡片能改变图节点，编排 Java 不变；
- `RoleCardConfigTest`：在最小上下文中断言 19 张卡绑定后的 `outputKey` 全非空、`finalAuthor` 恰为 4 个，并拒绝 camelCase YAML 反例；
- `SupervisorRoutingContractTest`：合法目标注入、非法值重试两次后失败；
- `ExpertInstructionInjectionTest`：`known_outputs` 以 String 注入，渲染后的 instruction 实际包含所有专家 output key；
- `ContextWindowBudgetTest`：`message-window` 与 `max-prompt-tokens` 真实生效——保留最近 N 条 messages、超预算时丢最旧的 messages、任何情况下都保留全部专家 output key；
- `StateMergeContractTest`：Append/Replace 和子图消息边界；
- `LlmParticipationTest`：模型调用次数覆盖每个决策节点，stub 故障不回退规则编排；
- `FinalAuthorLockoutTest`：交付物写入后不能覆盖；
- `FinalAuthorTrustedDataVerifierTest`：`delivery` 使用不截断文本的布尔门禁与抽取式事实断言。断言：① 超过 180 字且含换行的合法 `delivery` 保持长度与换行结构不变；② 事实外数字被拒；③ 事实外人名被拒；④ 同一事实主体跨章节重复出现可通过；⑤ Markdown 表格含多个事实数字可通过；⑥ 表格数字跨行错配被拒；⑦ 只读业务词“待办预约数”可通过；⑧ 写操作动词被拒；⑨ 题库知识引用可通过；⑩ 事实约束失败后 final author 恰重试一次，随后返回 `DEGRADED` 且 `guardrailTripped=DELIVERY_FACT_CONSTRAINT`。
- `NarrativeFormatterFieldVerificationTest`：兼容格式化按叙事字段（`summary`、`priorities[]`、`recommendations[]`、`actions[]`、`situation`、`warnings[]`）逐字段校验，不校验 JSON 信封；合法 JSON 可整体通过，单个字段事实失败只使该字段降级，不影响已通过的 `delivery` 与其他字段；
- `GuardrailTest`：轮次、调用、token 三护栏各自返回非空 `DEGRADED`；
- `TrajectoryRecorderTest`：数据库开关、JSONL 开关、字段完整和脱敏；断言 `turn`、`llmCallIndex`、`model`、`systemPromptHash`、`inputHash`、`outputHash`、`usageSource`、`decision`、`outputKey` 和 `toolCalls` 齐全，且相同配置的 prompt hash 稳定；
- `TrajectoryReplayTest`：人可读轮次日志可以还原专家/路由顺序、调用序号和 `FINISH`；
- `TrajectoryBatchExportTest`：至少 3 个场景导出 JSONL，字段齐全且 decisions 以 `FINISH` 结尾；
- `NoLegacyOrchestrationOnDegradeTest`：模型故障或护栏降级路径不调用旧 Planner、Executor、Replanner；
- `StudentScopeTest`：学生只能使用本人 Scope；
- `GraphToolAuthorizationTest`：管理员跨 `analysisType` 调用本角色工具、教练调用 `KNOWLEDGE_SEARCH` 成功；跨图工具拒绝且原工具调用次数为 0；替换同角色 `analysisType` 结果不变；
- `AsyncExecutorCapacityTest`：4 工作线程 + 8 排队、快速拒绝、无孤儿 `RUNNING`；
- `AsyncRunRecoveryTest`：详情/列表恢复最近运行、过期任务回收；
- `PageActiveRunStateTest`：同一页面同步/异步互斥和终态解锁；
- `MarkdownSanitizationTest`：严格 Markdown 子集；
- `SyncLatencyBudgetTest`：单次模型 timeout 按剩余预算收缩；
- `RoleAgentContractTest`、`AiAgentRunControllerTest`、`AiAgentRunServiceTest`：旧构造器和历史详情合同继续通过；
- 现有安全、历史、角色和普通聊天测试全部保留并通过。

### 16.2 真实 DashScope 验收

真实验收命令单独运行，并通过环境变量保护。验收必须证明：

1. 图链路注入点解析到唯一的 `TracedChatModel`；容器保留自动配置的原生 `DashScopeChatModel`，不以 bean 总数为验收口径；
2. 真实模型是 `qwen-plus`；
3. provider usage 能取得 prompt/completion/total tokens；
4. `placeholder_graph` 轨迹完整覆盖 `route -> model -> tool -> model -> ... -> FINISH -> finalize`；
5. 学生、教练、驾校、管理员各有一次真实 Scope 冒烟；
6. `delivery` 安全渲染，旧字段和事实字段职责不混淆。

`placeholder_graph` 只注册于测试 profile（例如 `@Profile("test")` 或等价测试配置），不得进入生产图注册表；其角色卡 system prompt 必须显式写明“这是占位角色，仅用于验证编排，不产出业务结论”。`AgentGraphTopologyTest` 必须断言生产注册表不含该图。

### 16.3 M1-M5 阶段门槛

| 阶段 | 目标 | 必须通过 |
| --- | --- | --- |
| M1 地基 | starter、唯一模型入口、学生 Scope、`placeholder_graph` 两专家最小图、轨迹骨架 | 模型可构建、`placeholder_graph` 可跑、route/model/finalize 轨迹可读、`GraphTestContext` 至少一次启动成功并记录 `graph-test-context started`、`ChatModelAvailabilityTest` 绿色；保留自动配置原生模型且图链路注入点唯一解析到 `TracedChatModel`；全量离线测试通过；按计划 Task 1 Step 6 执行**一次性全上下文核验**（`@SpringBootTest(classes = YdtApplication.class)`，配合 `@MockBean` 与显式自动配置排除）并保留真实输出，这是"新增 DashScope starter 不产生 chat/embedding/tool bean 歧义"的**唯一证据**（最小切片与既有测试都无法覆盖，见 §16.1）；现有 `RagFeatureConfigurationTest`、`OpenAiChatServiceSpringConstructionTest`、`RagExternalClientLazyTest` 的通过只证明**既有链路未被破坏**（三者均为纯单元测试或手工注册 bean，不加载自动配置），不得作为 bean 歧义的证据；`mvn -o dependency:tree "-Dincludes=io.modelcontextprotocol.sdk:*"` 不出现被排除的 `io.modelcontextprotocol.sdk:mcp`、`mcp-json`、`mcp-json-jackson2` |
| M2 配置化 | 四张 YAML 图、角色卡、工具适配、自定义路由动作 | 增删卡片不改编排 Java，非法路由重试后失败，拓扑闭集正确 |
| M3 治理 | 三护栏、final author 锁、上下文预算、LLM 参与度 | 三护栏分别降级，交付物不可覆盖，stub 模型不触发规则 fallback |
| M4 收口（提示词原始验收） | 轨迹批量模式、人可读轮次日志、占位角色完整轨迹、README 五节、旧类退役标记、全量离线测试和现有测试回归 | `TrajectoryReplayTest`、`TrajectoryBatchExportTest`、README 五节、占位图完整轨迹、全量测试通过 |
| M5 增强（本设计新增范围） | 异步接口、有界执行器与队列准入、数据库轨迹落库、前端异步入口/轮询/恢复/折叠时间线、安全 Markdown 渲染 | 同步/异步端到端、4+8 容量和快速拒绝、页面单活动任务、数据库详情与轨迹、安全渲染回归；完整功能快照中的前端现有 49 个 Vitest 测试文件全部通过，保留 `npm run test` 的真实输出作为回归证据 |

每个阶段开始前必须确认 File Map 和测试清单，结束后必须提供真实命令输出、轨迹片段和 `git diff --stat`。所有可获得 sources 的 `com.alibaba.cloud.ai.*` 调用在实施前必须从本地 sources jar 核对类、方法、参数和返回值。`spring-ai-alibaba-starter-dashscope:1.1.0.0-RC2` 本地没有 sources jar，仅有 jar、pom 和 `-sources.jar.lastUpdated` 标记；该模块改用 `javap -p -classpath <jar>`、最小 compilation test，及 `spring-ai-alibaba-autoconfigure-dashscope` sources 的装配条件核验，并在实施记录保留真实输出，禁止猜测签名。核签输出统一落在 `docs/superpowers/evidence/`（该目录需先创建，`Tee-Object` 不会自动建父目录）。

M5 不得阻塞 M4 的原始验收；M4 未通过前不进入 M5。异步和前端属于本设计新增范围，不能替代 M4 的批量导出、人可读日志、占位图和 README 验收。

### 16.4 subagent 执行规则

实施阶段的 API 核签、独立验证和契约审计必须由隔离上下文的子任务执行。实现者和验证者必须是不同上下文；验证子任务专门寻找 I0 是否被规则兜底绕过、护栏是否只记日志不终止、final author 是否真锁、轨迹字段是否缺项、状态合并是否退化为覆盖等反例。子任务报告只是声明，主上下文必须复跑命令后才能采纳。并行子任务必须按文件分区，禁止多个子任务修改同一批文件。

## 17. 实施边界与回滚

实施采用增量修改，不重置工作区已有改动，不修改只读参考项目。每个里程碑只修改其 File Map 中的文件；跨阶段扩大范围必须重新确认。

### 17.1 工作树基线与构建前置条件

本设计的实施工作树必须基于“原工作区实际文件构成的完整功能快照”，不能只从一个不包含未提交功能的 Git HEAD 创建。同步范围必须按下表执行：

| 功能范围 | 必须同步的实际文件 | 基线规则 |
| --- | --- | --- |
| 后端 | `springboot/src/**`、`springboot/pom.xml` | 包含源码、资源和测试；以原工作区当前文件为准，不以旧 commit 推断 |
| 前端 | `vue/src/**`、`vue/e2e/**`、`vue/package.json`、`vue/package-lock.json`、`vue/vite.config.js`、`vue/playwright.config.js`、前端环境配置 | 页面、测试和构建配置必须完整；不得只同步 AI 页面而遗漏既有业务页面 |
| 数据与部署 | `database/migrations/**`、`database/*.sql`、根目录 `*.sql`、`deploy/**` | 迁移、初始化数据和部署文件按实际工作区同步 |
| 项目配置与文档 | `.env.example`、`.gitignore`、`README.md`、`docs/**` 中已有设计/计划/验收资料 | 保留既有功能说明和验收证据；Supervisor 设计文档在独立工作树继续增量修改 |

同步前后必须对上述范围执行文件清单和内容校验，至少记录每个范围的文件数、缺失数、差异数和 `git diff --stat`。原工作区的改动不得通过 `reset`、`checkout` 或 `clean` 清除；所有同步操作只写入独立工作树。

示例配置是接口合同，不是凭据快照：同步 `.env.example`、`deploy/.env.deploy.example` 和前端环境配置时保留键名、说明与非敏感默认值，但必须将真实数据库密码、模型 API key、JWT secret、私有地图 secret 和私钥替换为占位符。提交前对暂存内容执行密钥扫描；命中真实凭据时停止提交、仅在独立工作树脱敏后重新审计，原工作区不被修改。

构建产物和历史测试输出不属于功能快照：不得复制或提交 `springboot/target`、`vue/dist`、`.playwright-cli`、前端/后端日志、`surefire-reports`、临时目录或 IDE 元数据。已有 `vue/node_modules` 可以复用以避免重复安装，但它不构成源代码基线，不能作为测试证据，也不得加入提交。进入 M1 前必须删除独立工作树内既有的 `springboot/target`（包括 `classes`、`test-classes`、`surefire-reports` 和旧 jar），并记录 `Test-Path springboot/target` 为 `False`；基线构建必须从 `mvn clean` 开始。

进入 M1 前必须在独立工作树执行并记录以下 PowerShell 命令：

```powershell
# 工作树根目录或 springboot 目录
Test-Path springboot/target
cd springboot
mvn clean
mvn -DskipTests compile
mvn -DskipTests package
mvn -o dependency:tree "-Dincludes=io.modelcontextprotocol.sdk:*"
mvn test

# 前端目录
cd ..\vue
npm run test
```

若 `vue/node_modules` 不存在，先在 `vue` 目录执行 `npm ci`；`npm run test` 是 `vitest run`，当前完整功能快照基线包含 49 个测试文件。若受执行环境策略限制导致 `npm ci` 无法下载锁文件中的远程包，可复用原工作区经校验的 `vue/node_modules`，但该目录不得作为源代码提交或测试证据。端到端 `npm run test:e2e` 不属于默认基线，但必须在 M5 记录是否执行及其结果。compile/package 必须成功；离线依赖树不得出现被排除的 MCP artifact；默认后端和前端测试必须通过，只有明确依赖外部 MySQL/Redis/Milvus 的集成测试可以按现有测试规则跳过。若出现“找不到符号”或第三方包不存在，先补齐完整快照中的源码和 Maven 依赖闭包，再进入图运行时实现，不得用空类、测试专用 stub 或关闭自动配置掩盖基线缺失。

如果图配置、模型装配或生产路径出现问题：

- 应用启动期配置错误直接 fail-fast；
- provider/护栏故障返回带标识的 `DEGRADED`，不能静默调用旧链路；
- 历史详情仍能读取 `tool_trace_json`；
- 前端旧结果缺失新字段时使用空态；
- 普通聊天和现有安全边界不回滚到更宽松行为；
- 不执行破坏性数据库回滚。

### 17.2 快照恢复验证记录（2026-09-16）

本设计进入实施计划前已按 §17.1 完成一次恢复审计。原工作区与独立工作树的源码内容校验结果如下：

| 范围 | 原工作区 / 独立工作树文件数 | 缺失 | 非预期内容差异 |
| --- | ---: | ---: | ---: |
| `springboot/src` | 327 / 327 | 0 | 0 |
| `vue/src` | 119 / 119 | 0 | 0 |
| `vue/e2e` | 2 / 2 | 0 | 0 |
| `database/migrations` | 15 / 15 | 0 | 0 |
| `deploy` | 4 / 4 | 0 | 0 |
| `docs` | 40 / 40 | 0 | 仅本设计文档的本轮增量修改 |

根配置、SQL、Maven 与前端构建配置也已逐文件校验。构建前 `mvn clean` 删除陈旧产物且 `Test-Path springboot/target` 输出 `False`；随后 `mvn -DskipTests compile`、`mvn -DskipTests package`、带 PowerShell 引号的离线依赖树命令均成功，`mvn test` 结果为 631 通过、0 失败、2 个既有外部集成测试跳过。`npm run test` 结果为 49 个 Vitest 文件、500 个测试通过。执行环境阻止 `npm ci` 下载锁文件中被限制的远程包时，只复用了原工作区已校验的依赖目录完成该次测试；该目录没有纳入 Git 索引或提交。

本设计的下一步是将它转换为包含精确 File Map、TDD 步骤、命令和预期输出、框架源码证据、subagent 实现/验证上下文和 I0-I5 映射的实施计划。

## 18. 文档交付

实施完成后必须在 `docs/` 提供 README，包含以下五节：

1. **如何新增一个角色/专家**：演示只改 `agent-graphs.yml` 不改编排层 Java，并附 `git diff --stat` 证据，证明只出现 YAML 变更。
2. **如何开关轨迹落盘**：解释 `ai.agent.graph.trajectory.*` 键、数据库默认开启、JSONL 默认关闭、JSONL 路径和脱敏策略。
3. **三条护栏在哪配**：解释 `maxRounds`、`maxLlmCalls`、`maxTotalTokens`、按图覆盖、同步/异步 deadline 以及触发后的降级行为。
4. **placeholder 与其他栈实现对应关系表**：逐行映射本框架、自研最小运行时和 LangGraph 的 State 容器、Append/Replace 键合并、节点注册表、条件路由、透明入口、专家 ReAct、路由 LLM 调用和交付物读取。
5. **上下文策略说明**：说明滑动窗口 + output key 常驻注入下专家能看到哪些前序证据、看不到哪些原始 messages，以及为什么这是有意设计。

README 第一节的“只改配置新增专家”演示必须附真实命令和输出；README 的跨栈映射表必须与占位图实现的实际组件名称一致。
