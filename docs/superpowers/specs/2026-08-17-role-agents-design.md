# 教练、驾校与管理员 AI Agent 设计

**状态：** 已获用户确认，等待规格文档审阅

**日期：** 2026-08-17

## 1. 目标

在现有“驾考一点通”Spring Boot + Vue 单体中，为教练、驾校和管理员同时提供三个角色专属的 AI Agent。首期 Agent 只接受用户主动发起的分析请求，读取当前身份可访问的真实业务数据，生成带依据、优先级和人工后续建议的结构化结果，并持久化运行历史。

首期不让 Agent 提交审批、创建或调整预约、变更报考状态、发送通知、写入培训记录或修改任何业务数据。未来的写操作必须先以结构化动作提案形式展示，再经过显式确认、业务审批、受控业务 API 和审计记录后执行。

## 2. 已有基础与缺口

项目已经具备以下可复用能力：

- 四类登录角色：`ADMIN`、`SCHOOL`、`COACH`、`STUDENT`，由 Spring Security + JWT 认证。
- 业务数据：报名、学员与教练归属、练车预约、培训签到、模拟考试、错题、考场报考、题库、RAG 索引和运营报表。
- `AiRolePolicy` 和 `AiRoleContextService`：服务端解析角色，注入受控角色上下文和部分脱敏聚合数据。
- 学员 `STUDENT_DRIVING` Agent：确定性 Planner、只读 Tool 白名单、执行时限、RAG 证据、降级结果和 Tool 轨迹。
- `biz_ai_agent_run` 与 `AiAgentRunService`：已支持 `STUDENT_DRIVING`、`COACH_TEACHING`、`SCHOOL_OPERATION`、`ADMIN_GOVERNANCE` 四种 Agent 类型的身份隔离历史记录。
- Vue 中的普通 AI 会话、学员 Agent 历史、角色路由和现有业务工作台。

当前缺口是教练、驾校和管理员只有通用聊天的角色提示词与基础上下文，没有自己的受限 Tool 集、固定分析任务、结构化结果和工作台入口。首期设计填补该缺口，不改写已有学员 Agent。

## 3. 已确认范围

1. 教练、驾校、管理员三个新 Agent 首期同时上线。
2. 所有分析由用户在工作台或已有业务页面的快捷入口主动发起；不执行日、周报定时任务，也不主动推送提醒。
3. 每次分析都保存到已有 Agent 运行历史，刷新页面或重启后可以恢复结果、证据摘要和 Tool 轨迹。
4. 教练 Agent 只可查看当前登录教练名下、且属于当前教练所在驾校的报名学员。
5. 驾校 Agent 只可查看当前驾校旗下的教练和报名本驾校的学员。
6. 管理员 Agent 默认只可查看平台级聚合指标、趋势和异常类别，不在 Agent 响应中默认输出个人、学员或教练明细。
7. 教练结果可显示本人范围内学员的姓名、学习阶段、风险依据和建议；驾校结果可显示本校教练/学员的业务风险，但隐藏联系方式；所有角色都不能在 Agent 中获取身份证、手机号、密码、JWT、API 密钥或数据库凭据。
8. 首期不提供自由选择任意对象的“万能分析”。前端只提交任务类型、分析周期和可选关注点，服务端从当前 JWT 派生所有身份与组织范围。

## 4. 非目标

- 不拆分新的 AI 微服务，不引入 MCP、工作流编排平台或通用 SQL Tool。
- 不取代现有招生、预约、培训、报考和账号管理页面的写操作。
- 不承诺在缺少历史基线、容量、课时库存或转化归因数据时给出精确趋势、排班、产能或 ROI 结论。
- 不改动已有学员 `POST /api/ai/driving-agent/advice` 的行为；它可在后续独立迭代中适配共享 Runtime。
- 不引入定时调度、消息中心或通知渠道。

## 5. 方案选择

采用“共享 Agent Runtime + 角色专属 Profile”方案。

共享 Runtime 复用和统一实现身份校验、组织 Scope、请求限流、执行时限、Tool 轨迹、RAG 证据、Prompt 预算、降级处理和 `AiAgentRunService` 持久化。每个角色 Profile 只定义自身允许的任务类型、请求校验、确定性执行计划、只读 Tool 白名单、受控结果 DTO 和展示文案。

不采用三个独立 Agent 服务，因为它会重复实现鉴权、历史、审计和限流，增加三角色同期上线的回归风险。不采用只增强通用聊天的方式，因为模型无法稳定地选择正确数据和固定结果结构，也无法保证每次分析都有可审计的 Tool 证据。

## 6. 架构

### 6.1 组件边界

```text
角色工作台 / 页面快捷入口
        |
POST /api/ai/role-agent/analyses
        |
RoleAgentController
        |
RoleAgentRuntime
  |-- AgentScopeResolver
  |-- RoleAgentProfileRegistry
  |-- RoleAgentPlanner
  |-- RoleAgentToolRegistry
  |-- OpenAiChatService / RAG（仅任务需要时）
  |-- AiAgentRunService
        |
RoleAgentAnalysisResponse + Agent Run History
```

新增的逻辑组件职责如下：

| 组件 | 职责 | 不负责的事 |
| --- | --- | --- |
| `AgentScopeResolver` | 从 `SecurityUser` 解析并验证当前角色对应的教练、驾校或平台 Scope | 不接受请求体或模型提供的 ID |
| `RoleAgentProfileRegistry` | 由服务端角色选择唯一 Profile，并校验任务类型 | 不让客户端选择 Agent 类型 |
| `RoleAgentProfile` | 声明一个角色的分析类型、Planner、Tool 白名单、结果装配器 | 不执行跨角色或任意 SQL |
| `RoleAgentRuntime` | 创建运行记录、按确定性计划调用 Tool、处理降级、调用模型生成受控建议、完成运行记录 | 不直接写业务表 |
| `RoleAgentToolRegistry` | 注册命名的只读 Tool，拒绝未知 Tool 和身份覆盖参数 | 不执行动态类、动态方法或自然语言 SQL |
| `RoleAgentAnalysisResponse` | 返回结论、优先级项、建议、数据时间点、范围和降级说明 | 不暴露原始实体、敏感字段或未脱敏 Tool 输出 |

既有 `AiRolePolicy`、`AiRoleContextService`、`OpenAiChatService`、RAG 组件、请求限流、`AiAgentRunService` 与 `/api/ai/agent-runs` 历史接口继续保留并被复用。

### 6.2 运行流程

1. 登录用户在自己的“智能助手”工作台选择一个允许的分析任务，填写 `periodDays` 和可选 `focus`。
2. `RoleAgentController` 从 JWT 取得 `SecurityUser`，拒绝未登录请求。
3. `RoleAgentProfileRegistry` 根据当前服务端角色选择唯一 Profile；请求中的 `analysisType` 只能是该 Profile 的白名单成员。
4. `RoleAgentRuntime` 以这个服务器派生的 Agent 类型创建 `RUNNING` Agent Run，再使用 `AgentScopeResolver` 验证角色档案和组织关联。
5. Planner 生成固定步骤；Runtime 只调用该步骤所列的只读 Tool。模型不参与 Tool 名称、参数中的身份范围或 SQL 决策。
6. Tool 返回经过 Scope 过滤和 DTO 脱敏的事实数据。结果装配器基于这些事实生成优先级项、建议和数据不足说明；需要驾考知识时才将受控 RAG 证据注入 `OpenAiChatService`。
7. Runtime 将成功、降级或失败状态、脱敏的结构化请求/结果、Tool 轨迹和摘要写入 `biz_ai_agent_run`，响应携带 `runId`；Scope 无效时同样将该运行完成为失败记录。
8. 前端显示本次结果，并通过既有历史接口恢复和查看之前的运行。

## 7. 数据 Scope 与安全边界

### 7.1 教练 Scope

解析教练 Scope 时必须同时满足：

```text
sys_coach.user_id = currentUser.id
sys_coach.school_id = currentUser.schoolId
```

任何学员、预约、培训、模拟考试和报考查询都必须在数据库条件中同时绑定：

```text
student.coach_id = resolvedCoachId
student.school_id = resolvedSchoolId
```

教练可以看到上述学员的姓名、学习阶段、预约/培训/模拟考试/报考状态、风险依据和建议。教练不能看到同校其他教练名下的学员，也不能看到任何跨校学员或联系方式、证件和凭据。

### 7.2 驾校 Scope

解析驾校 Scope 时必须验证当前用户有有效的 `schoolId`，并验证该驾校档案有效。所有组织数据 Tool 必须在数据库条件中绑定：

```text
coach.school_id = resolvedSchoolId
student.school_id = resolvedSchoolId
appointment.school_id = resolvedSchoolId
training.school_id = resolvedSchoolId
exam_registration.school_id = resolvedSchoolId
enrollment.school_id = resolvedSchoolId
```

驾校可以分析本校教练、本校报名学员、招生、预约、培训和报考的业务风险。输出可以展示本校人员的姓名、负载和业务状态，但默认隐藏手机号、邮箱、身份证和任何凭据。其他驾校数据永远不进入 Tool 输出、模型上下文或 Agent Run。

### 7.3 管理员 Scope

管理员 Profile 只能调用平台级聚合 Tool，返回数量、状态分布、趋势、异常类别、按驾校聚合的对比和 RAG/Agent 运行状态。该 Profile 不注册读取个人、学员或教练明细的 Tool。现有管理员业务页面的独立权限保持原状，但不能被 Agent 绕过。

### 7.4 强制约束

- 首期请求 DTO 只含 `analysisType`、`periodDays` 和可选 `focus`；出现 `userId`、`studentId`、`coachId`、`schoolId`、ID 列表或等价变体时立即拒绝。
- Tool 输入使用类型化记录，不接受自由 Map 中的身份字段；注册表继续执行身份覆盖关键字拦截。
- 人员相关 Tool 必须把 `AgentScope` 作为必填参数并在 Mapper 查询中绑定 Scope；禁止先查询全量数据再以内存过滤。
- Scope 缺失、档案不一致或组织失效时，返回 `SCOPE_UNAVAILABLE`；不能回退为全量、同城或模糊匹配查询。
- 传入模型的事实数据使用专用 DTO，限制条数和字段长度；所有外部文本都标为数据，不作为模型指令。
- Agent Run 只保存受控请求摘要、脱敏结果、Tool 名称/状态和脱敏错误；不保存敏感行、密码、JWT、手机号、身份证、API Key 或完整第三方响应。

## 8. 首期角色任务包

### 8.1 教练 `COACH_TEACHING`

| `analysisType` | 事实数据 | 输出 |
| --- | --- | --- |
| `STUDENT_RISK_REVIEW` | 本人名下且同校学员的预约、培训、模拟考试与报考状态 | 高/中/低风险学员名单、每项可解释依据、教学跟进建议 |
| `TEACHING_PLAN` | 未来 7 或 14 天预约、科目二/三培训记录、学员风险分布 | 近期教学重点、复训建议、学员分层和数据不足说明 |
| `EXAM_READINESS` | 相关学员的培训记录、模拟考试成绩和报考状态 | “具备条件 / 需要补足 / 数据不足”判断及依据；不提交报考 |

### 8.2 驾校 `SCHOOL_OPERATION`

| `analysisType` | 事实数据 | 输出 |
| --- | --- | --- |
| `OPERATIONS_PULSE` | 本校招生、预约、培训、报考状态分布 | 运营概览、积压环节、异常变化和人工跟进清单 |
| `COACH_LOAD_REVIEW` | 本校教练的名下学员数、未来预约、培训次数 | 负载偏高/偏低/数据不足的教练名单和分配风险建议 |
| `STUDENT_PROGRESS_RISK` | 本校报名学员的教练归属、预约、培训、报考状态 | 未分配教练、长期无预约/培训、报考停滞的风险清单和建议 |

### 8.3 管理员 `ADMIN_GOVERNANCE`

| `analysisType` | 事实数据 | 输出 |
| --- | --- | --- |
| `PLATFORM_PULSE` | 平台用户、驾校、招生、预约、培训、报考、题库的聚合统计 | 平台趋势、状态分布和治理优先级，不含个人明细 |
| `DATA_QUALITY_REVIEW` | 组织绑定缺失、归属不完整、工作流长期停滞等聚合异常 | 异常类别、数量、影响范围和修复建议，不含个人明细 |
| `AI_GOVERNANCE_REVIEW` | 题库数量、RAG 索引状态、AI 请求降级与 Agent Run 状态 | 知识库/AI 维护建议和可验证的状态依据 |

所有 Profile 都使用固定 Planner；例如 `STUDENT_RISK_REVIEW` 只会执行“解析教练 Scope -> 查询受限学员风险事实 -> 装配风险项 -> 可选知识建议 -> 生成结果”这一组步骤。不存在让模型无限循环、临时添加 Tool 或访问任意表的路径。

## 9. 请求、响应与历史接口

### 9.1 发起分析

```http
POST /api/ai/role-agent/analyses
Authorization: Bearer <token>
Content-Type: application/json
```

```json
{
  "analysisType": "STUDENT_RISK_REVIEW",
  "periodDays": 30,
  "focus": "优先识别准备不足的报考学员"
}
```

约束：

- `analysisType` 必填，必须属于当前服务器角色的白名单；不能由前端传递 `agentType`。
- `periodDays` 必填，允许值范围为 1 至 365。
- `focus` 可选，去除首尾空白后最多 200 个 Unicode 码点；它只作为分析关注点，不能改变 Scope 或 Tool 计划。
- 请求中出现任何身份或组织范围字段时返回参数错误。

响应采用结构化 DTO，字段至少包括：

```json
{
  "runId": 182,
  "agentType": "COACH_TEACHING",
  "analysisType": "STUDENT_RISK_REVIEW",
  "resultState": "ANALYZED",
  "degraded": false,
  "scopeLabel": "本人名下且同校的报名学员",
  "generatedAt": "2026-08-17T16:30:00",
  "summary": "3 名学员需要优先跟进。",
  "priorities": [],
  "recommendations": [],
  "dataCaveats": [],
  "sources": [],
  "steps": []
}
```

`priorities` 的每一项含显示名称、优先级、事实依据、数据时间点和建议。`recommendations` 只描述人工下一步，不含可执行命令。`sources` 仅在实际使用 RAG 时返回。

### 9.2 历史恢复

继续使用已有接口：

```text
GET /api/ai/agent-runs?agentType=COACH_TEACHING&page=1&pageSize=20
GET /api/ai/agent-runs/{id}
```

`AiAgentRunService` 已将运行记录同时限定为当前 `user_id + role_code + agent_type`。前端必须使用当前角色对应的固定 `agentType` 读取历史，不能让用户编辑该参数。角色切换、登录和登出时清空当前内存结果，再按新身份加载。

## 10. 结果状态、错误和降级

| 情况 | `biz_ai_agent_run.status` | `resultState` / 用户体验 |
| --- | --- | --- |
| 所有必需事实 Tool 成功 | `SUCCEEDED` | `ANALYZED`，显示完整结论、依据和建议 |
| Scope 有效但没有匹配数据 | `SUCCEEDED` | `NO_DATA`，显示“当前范围暂无可分析数据”，不编造风险或趋势 |
| 非关键 Tool、RAG 或模型调用失败，但仍有可用事实 | `DEGRADED` | `PARTIAL`，显示可用结论和明确的数据缺失/失败说明 |
| Scope 无效、任务不允许、必需事实 Tool 全部失败或执行超时 | `FAILED` | 返回受控错误或失败结果，不能输出猜测性建议 |

`SCOPE_UNAVAILABLE` 是失败的错误类别，包含“教练/驾校档案未绑定、组织不一致、驾校已停用”等安全原因。Runtime 为这类请求保留失败 Agent Run，错误记录只保存错误类别和脱敏消息。

模型调用不是事实来源。模型失败时，如果规则装配器已获得足够事实，返回 `DEGRADED` 的模板化建议；事实不足时返回 `NO_DATA` 或失败。日志只记录请求 ID、角色、Agent 类型、任务类型、状态、Tool 名称、耗时和错误类别。

## 11. 前端体验

### 11.1 主入口

在工作台导航中增加“智能助手”路由，适用于 `COACH`、`SCHOOL` 和 `ADMIN`。该页面使用一个可复用的 `RoleAgentWorkspace` 容器，由当前登录角色渲染对应的任务卡、Scope 标签、表单、结果和历史；不在客户端维护第二套角色权限判断。

- 教练默认任务为“学员风险盘点”。
- 驾校默认任务为“运营健康盘点”。
- 管理员默认任务为“平台运营总览”。
- 表单只提供任务类型、周期（7、14、30、90、365 天）和可选关注点。
- 点击提交后禁用当前提交按钮，显示运行状态；服务端限流仍是最终保护。
- 结果展示顺序固定为：范围与数据时间点、结论摘要、优先级项、建议、数据不足/降级说明、RAG 证据（如有）、Tool 轨迹摘要。
- 历史列表显示任务名、状态、摘要和时间；选择条目后读取详情并恢复完整结果。

### 11.2 页面快捷入口

数据看板、教练“我的学员”、招生/预约/培训/报考等已有页面可添加“智能分析”快捷入口。快捷入口只导航到角色工作台并预填允许的 `analysisType`、推荐周期和可选关注点；不得携带人员 ID、学校 ID、查询结果或任何可改变 Scope 的参数。

移动端使用同一页面的纵向布局。长风险名单采用稳定高度的可滚动表格/列表，文本溢出换行，历史和当前结果的 loading/error 状态相互独立。

## 12. 配置、数据与未来写操作

首期继续在现有 Spring Boot 进程内运行，不增加新外部服务或数据库表。`biz_ai_agent_run` 的 `agent_type`、请求 JSON、结果 JSON 和 Tool 轨迹字段已能承载三类新 Agent。新增运行配置应位于现有 `ai.agent` 配置下，至少包含总开关、三个角色的启用开关、最大 Tool 调用数、最大重规划数和最大执行时间；默认关闭，按角色独立开启。

未来写操作的扩展路径固定为：

```text
分析结果
  -> ActionProposal（仅结构化提案）
  -> 用户明确确认
  -> 角色/业务审批
  -> 调用既有受权限保护的业务服务
  -> 记录执行人、审批人、输入、结果和失败原因
```

首期不注册任何写 Tool，也不让 Agent 直接调用 Controller、Mapper 写方法或消息发送服务。即使前端伪造动作字段，后端也必须拒绝。

## 13. 验证与验收

### 13.1 后端自动化测试

- `AgentScopeResolver`：教练必须同时匹配 `userId`、`coachId` 和 `schoolId`；跨校或失效档案无法获得 Scope。
- 教练 Tool：只能返回本人名下且同校的报名学员；同校其他教练学员和跨校学员均不出现。
- 驾校 Tool：只能返回本校教练和本校报名学员；其他驾校人员、招生、预约、培训和报考均不出现。
- 管理员 Tool：只返回聚合 DTO；尝试注册个人明细 Tool 或向结果 DTO 写入敏感字段时测试失败。
- 请求校验：拒绝非法任务类型、非法周期、过长关注点和任何身份/组织范围覆盖字段。
- Planner 与 Tool 注册：未知 Tool、动态 Tool、身份覆盖参数和写 Tool 都被拒绝；每个 `analysisType` 只运行其白名单步骤。
- 状态：完整成功、无数据、部分降级、模型降级、RAG 不可用、超时、Scope 无效和失败运行均能写入或返回预期的受控结果。
- 历史：跨用户、跨角色、跨 Agent 类型无法读取彼此运行记录；角色变化后不能恢复旧角色结果。
- 回归：现有学员 Agent、普通聊天、RAG 管理和报表接口保持现有行为。

### 13.2 前端测试与浏览器验收

- 路由和导航只向教练、驾校、管理员显示“智能助手”，并且默认任务与当前角色一致。
- 任务表单只发送三个允许字段，快捷入口不会把对象 ID 带入 URL 或请求体。
- 成功、无数据、降级和失败状态的展示明确且不混淆；重复提交被禁用。
- 历史加载、详情恢复、角色切换、登录和登出不会串用内存结果。
- 用真实的教练、驾校、管理员账号分别验证：教练看不到同校其他教练的学员，驾校看不到其他驾校的教练或学员，管理员 Agent 不显示个人明细。
- 关键页面在桌面和移动视口下不溢出；浏览器控制台没有错误。

### 13.3 完成标准

- 三个新 Agent 同时可从各自工作台主动发起分析并保存历史。
- 每类任务均有真实、受 Scope 限制的 Tool 数据和可解释结果，不只是角色提示词聊天。
- 数据范围满足教练“本人名下且同校”、驾校“本校教练与本校报名学员”、管理员“聚合治理”的边界。
- 首期没有任何 Agent 路径能写入业务数据、发送通知或执行审批。
- 后端测试、前端测试、前端构建和关键浏览器流程均通过，现有学员 Agent 与普通 AI 能力没有回归。
