# AI 会话与 Agent 结果持久化设计

## 1. 目标

解决普通 AI 对话和学员驾考 Agent 建议仅保存在 Vue 组件内存、刷新页面后丢失的问题，并为后续教练、驾校、管理员专属 Agent 提供统一但严格隔离的任务记录基础。

本设计只覆盖持久化基础和现有学员 Agent 历史。教练、驾校、管理员的新工作流以及主入口与 Dashboard 拆包分别进入后续独立设计和实施计划。

## 2. 已确认范围

- 登录用户的普通对话持久化到 MySQL，支持多会话、刷新恢复、新建、切换和删除本人会话。
- 登录用户的 Agent 每次执行保存为独立任务记录，可恢复结构化结果、来源和执行轨迹。
- 数据同时按服务端认证得到的 `user_id` 和 `role_code` 隔离。角色变化后，当前角色不能读取旧角色记录。
- 游客不写 MySQL，只在当前浏览器的版本化 `localStorage` 中保存一个会话，可跨刷新恢复但不跨设备同步。
- 游客登录后不自动迁移本地会话；登出后也不把登录用户记录复制到游客会话。
- 普通会话由用户主动删除；Agent 历史首版只读。两类记录本轮均不自动过期。

## 3. 架构边界

普通对话与 Agent 任务分开建模：

1. 会话域负责会话列表、消息分页、归属校验和成功对话落库。
2. Agent 运行域负责运行状态、结构化输入输出、Tool 轨迹和失败记录。
3. `OpenAiChatService` 继续负责角色上下文、Prompt 预算、RAG 和模型调用，不直接承担列表与删除职责。
4. 各角色 Agent 保持独立 Planner、工具白名单、结果 DTO 和权限校验，只复用 Agent 运行记录服务。
5. 前端复用会话列表、聊天面板和 Agent 历史组件，但身份切换时必须丢弃内存态并重新加载。

不建设通用事件平台、异步任务调度器或独立 Tool 调用表。Tool 轨迹以有界 JSON 随 Agent 运行保存。

## 4. 数据模型

### 4.1 `biz_ai_conversation`

保存登录用户的普通 AI 会话元数据：

| 字段 | 类型 | 约束与用途 |
| --- | --- | --- |
| `id` | `bigint` | 自增主键 |
| `user_id` | `bigint` | 当前 JWT 用户 ID，不接受请求体覆盖 |
| `role_code` | `varchar(16)` | 创建会话时的服务端角色 |
| `title` | `varchar(128)` | 初始为“新对话”，首条成功问题截取前 40 个 Unicode 字符生成标题 |
| `message_count` | `int` | 成功持久化的消息数 |
| `last_message_at` | `datetime(3)` | 最近成功消息时间，可为空 |
| `create_time` | `datetime(3)` | 创建时间 |
| `update_time` | `datetime(3)` | 更新时间 |

索引为 `idx_ai_conversation_owner_recent(user_id, role_code, update_time, id)`，用于当前身份的最近会话分页。

### 4.2 `biz_ai_message`

保存成功完成的普通对话消息：

| 字段 | 类型 | 约束与用途 |
| --- | --- | --- |
| `id` | `bigint` | 自增主键，同时作为稳定消息顺序 |
| `conversation_id` | `bigint` | 所属会话 |
| `user_id` | `bigint` | 冗余保存所有者，用于纵深身份校验 |
| `role_code` | `varchar(16)` | 冗余保存创建时角色 |
| `message_role` | `varchar(16)` | 仅允许 `USER` 或 `ASSISTANT` |
| `content` | `mediumtext` | 已通过现有长度校验的消息正文 |
| `model` | `varchar(128)` | 助手消息使用的模型，用户消息为空 |
| `sources_json` | `mediumtext` | 助手消息的 `AiSource` 数组，用户消息为空 |
| `request_id` | `varchar(64)` | 服务端请求链路 ID，不保存密钥或原始 HTTP 头 |
| `status` | `varchar(16)` | 本轮落库消息固定为 `COMPLETED`，为读取契约保留显式状态 |
| `create_time` | `datetime(3)` | 创建时间 |

索引为 `idx_ai_message_owner_page(conversation_id, user_id, role_code, id)`。不依赖数据库级联删除；服务层在同一事务内按所有者删除消息和会话，保持与现有迁移风格一致。

### 4.3 `biz_ai_agent_run`

保存学员及后续角色 Agent 的独立运行记录：

| 字段 | 类型 | 约束与用途 |
| --- | --- | --- |
| `id` | `bigint` | 自增主键 |
| `user_id` | `bigint` | 当前 JWT 用户 ID |
| `role_code` | `varchar(16)` | 当前服务端角色 |
| `agent_type` | `varchar(32)` | `STUDENT_DRIVING`、`COACH_TEACHING`、`SCHOOL_OPERATION` 或 `ADMIN_GOVERNANCE` |
| `title` | `varchar(128)` | 有界的运行摘要标题 |
| `request_json` | `mediumtext` | 规范化后的类型化请求，不保存任意身份字段 |
| `result_json` | `longtext` | 对应角色 DTO 序列化结果，失败时为空 |
| `tool_trace_json` | `mediumtext` | 有界 Tool 步骤、状态和脱敏错误信息 |
| `status` | `varchar(16)` | `RUNNING`、`SUCCEEDED`、`DEGRADED` 或 `FAILED` |
| `degraded` | `tinyint(1)` | 是否发生部分降级 |
| `summary` | `varchar(512)` | 列表页使用的结果摘要 |
| `error_type` | `varchar(64)` | 脱敏错误类别，成功时为空 |
| `error_message` | `varchar(512)` | 脱敏业务错误，成功时为空 |
| `started_at` | `datetime(3)` | 开始时间 |
| `expires_at` | `datetime(3)` | `RUNNING` 租约截止时间，用于识别进程中断留下的陈旧任务 |
| `completed_at` | `datetime(3)` | 完成时间，可为空 |
| `duration_ms` | `bigint` | 执行耗时 |
| `create_time` | `datetime(3)` | 创建时间 |
| `update_time` | `datetime(3)` | 更新时间 |

索引为 `idx_ai_agent_run_owner_recent(user_id, role_code, agent_type, create_time, id)` 和 `idx_ai_agent_run_stale(status, expires_at)`。查询历史前，将已过 `expires_at` 的 `RUNNING` 记录更新为 `FAILED`，错误类别为 `INTERRUPTED`，避免永久显示执行中。

正向迁移创建三个表和索引；回滚脚本按消息、会话、Agent 运行的顺序删除表。迁移脚本包含 `SHOW INDEX` 验证语句。

## 5. 后端接口契约

### 5.1 普通会话

- `POST /api/ai/conversations`：创建当前身份的空会话并返回摘要。
- `GET /api/ai/conversations?page=1&pageSize=20`：按最近更新时间倒序返回当前 `user_id + role_code` 的会话。
- `GET /api/ai/conversations/{id}/messages?beforeId={id}&pageSize=50`：按消息 ID 向前游标分页；首次返回最近 50 条。
- `DELETE /api/ai/conversations/{id}`：事务内删除当前身份的会话和消息；不存在或越权统一返回无可操作记录，不泄露资源是否存在。
- `POST /api/ai/chat`：保持现有路径并增加可选 `conversationId`。登录用户未传时自动创建会话，以兼容旧客户端；游客传入该字段时不读取任何数据库会话。

`AiChatResponse` 增加 `conversationId`、`userMessageId`、`assistantMessageId` 和 `conversationTitle`。现有 `reply`、`model`、`sources`、`roleCode` 与 `capabilities` 保持兼容。

登录用户的历史只从数据库读取，客户端 `history` 不参与模型上下文。游客继续提交最近历史，并沿用现有服务端角色和长度校验。

### 5.2 Agent 历史

- `GET /api/ai/agent-runs?agentType={type}&page=1&pageSize=20`：返回当前身份允许查看的运行摘要。
- `GET /api/ai/agent-runs/{id}`：返回当前身份的完整结构化结果和 Tool 轨迹。

Agent 执行 endpoint 的成功响应增加 `runId`。失败运行通过历史接口可见，本轮不提供 Agent 历史删除接口。

学员只允许 `STUDENT_DRIVING`；教练、驾校和管理员在后续子项目中分别只允许与自身角色匹配的 `agent_type`。请求体不能选择其他用户、组织或角色。

## 6. 数据流与事务

### 6.1 登录用户对话

1. Controller 从 `SecurityUtils` 获取当前用户，不接受客户端身份字段。
2. 会话服务用 `conversation_id + user_id + role_code` 校验归属；未传会话 ID 时创建当前身份的会话。
3. 服务按消息 ID 读取最近成功消息，并交给现有 Prompt 字符预算逻辑从后向前裁剪。
4. 当前问题单独传入 `OpenAiChatService`，不重复加入历史。
5. 模型成功返回后，在短事务中写入用户消息和助手消息，更新 `message_count`、标题、`last_message_at` 和 `update_time`。
6. 前端使用响应中的会话与消息 ID 更新本地状态。

模型调用发生在数据库事务之外。模型、RAG 或网络调用失败时，不写入伪助手消息，也不改变已有成功历史；前端保留当前输入和错误提示供用户重试。

### 6.2 游客对话

游客不创建数据库会话。前端从 `ydt.ai.guest.v1` 恢复最多 50 条、总正文不超过 64,000 字符的最近消息，超限时从最旧消息开始丢弃。提交模型的历史继续受现有更严格的消息数量和 Prompt 总预算限制。

本地数据格式包含 `version`、`messages` 和 `updatedAt`。解析失败、版本不匹配或字段不合法时清空该键并进入空会话。清空按钮立即删除该键。

### 6.3 Agent 运行

1. Agent Controller 完成角色权限校验和请求规范化。
2. 运行记录服务写入 `RUNNING`，设置 `expires_at` 为当前时间加 Agent 最大执行预算和 60 秒宽限。
3. Planner、只读 Tool、Executor、Replanner 和模型调用在数据库事务外执行。
4. 有完整结果时写入 `SUCCEEDED`；部分工具、RAG 或模型失败但仍有可用结果时写入 `DEGRADED`；没有可用结果时写入 `FAILED`。
5. 结束更新使用 `id + user_id + role_code + status=RUNNING` 条件，防止重复完成覆盖。
6. 运行记录更新失败时记录不含输入正文的错误日志，并向请求返回明确的持久化失败，不能谎称任务已保存。

## 7. 前端交互

### 7.1 普通对话

从 `HomePage.vue` 提取 `AiChatPanel.vue`，并拆出会话列表、消息列表和身份感知状态管理：

- 登录用户进入首页后加载最近会话并恢复最后使用的会话。
- 桌面端显示会话列表与聊天区；移动端通过抽屉显示会话列表。
- 支持新建、切换、分页加载旧消息和删除本人会话。
- 删除前二次确认；删除当前会话后选择下一条，没有历史时进入空白新会话。
- 登录、登出或角色变化时立即清空内存消息，再按新身份加载。
- 会话列表、消息列表和发送动作使用独立 loading 与错误状态。

游客只显示单会话和清空操作，不显示服务端会话列表。游客登录后不迁移本地内容；登出后重新读取游客键，而不是显示刚才的登录会话。

### 7.2 学员 Agent 历史

`DrivingAgentPanel.vue` 增加历史摘要列表。每条展示科目、状态、摘要和时间；选择记录后恢复完整建议、统计、来源及执行轨迹。新运行完成后进入列表首位。失败记录可重试，重试创建新运行而不覆盖旧记录。

后续统一“智能助手”页面复用 Agent 历史外壳，但不会复用学员专属表单或结果展示。

## 8. 错误与安全边界

- 所有会话、消息和 Agent 查询必须同时限定当前 `user_id` 与 `role_code`。
- 资源不存在与越权使用相同业务响应，避免枚举其他用户记录。
- JSON 只通过 Jackson 类型化序列化和反序列化，不拼接 JSON 字符串。
- 结构化结果版本由 DTO 类型和 `agent_type` 决定；未知或损坏结果返回明确“历史记录无法解析”，不把原始 JSON 暴露给前端。
- 数据库迁移缺失或持久化不可用时，登录用户请求返回明确错误，不静默退化为内存记录。
- 日志只记录 request ID、记录 ID、角色、状态、耗时和错误类别，不记录问题正文、模型全文、Token、手机号或证件信息。
- 消息正文、来源 JSON、请求 JSON、结果 JSON、Tool 轨迹和错误信息均在应用层设置长度上限。

## 9. 测试与验收

### 9.1 后端自动化测试

- 成功对话创建会话及一对消息，重新查询内容、来源、模型和顺序一致。
- 登录用户的模型历史来自数据库，客户端伪造 `history` 不进入模型请求。
- 用户 A 不能读取或删除用户 B 的会话和 Agent 记录。
- 同一用户在不同角色下不能交叉读取记录。
- 游客聊天不写入三个持久化表。
- 模型失败不产生助手消息且不修改已有成功历史。
- 会话删除事务同时删除消息；越权删除不改变数据库。
- Agent 的 `SUCCEEDED`、`DEGRADED`、`FAILED` 和过期 `RUNNING` 状态均可恢复。
- Agent 请求与结果按对应 DTO 往返序列化，未知类型和损坏 JSON 返回受控错误。
- 会话列表、消息游标分页和 Agent 列表的边界、排序与页大小上限稳定。

### 9.2 前端自动化与浏览器验收

引入 Vitest 和 Vue Test Utils，覆盖游客本地格式版本、50 条与 64,000 字符上限、损坏数据清理、清空操作和身份切换隔离。

Playwright 浏览器回归覆盖：

1. 登录用户发送两轮对话，刷新后恢复同一会话和来源。
2. 新建第二会话并在两个会话之间切换。
3. 删除当前会话后正确选择下一会话。
4. 游客对话刷新后恢复，清空后不再出现。
5. 游客登录及登录用户登出时消息不串用。
6. 学员生成建议后刷新页面，从历史恢复完整结果与执行轨迹。
7. 浏览器控制台没有错误。

### 9.3 真实 MySQL 验收

- 执行正向迁移并通过 `SHOW INDEX` 确认所有索引存在。
- 使用两个真实用户验证跨用户和跨角色查询均返回空或受控错误。
- 重启 Spring Boot 后会话和学员 Agent 结果仍可恢复。
- 执行回滚脚本验证仅删除本次三个新表，不影响用户、考试、错题、RAG 或其他业务数据。

## 10. 完成标准

- 登录用户普通对话在刷新和后端重启后可恢复，支持多会话和删除本人会话。
- 游客对话只在当前浏览器恢复，不进入 MySQL，也不与登录身份互相迁移。
- 学员 Agent 每次运行都有可查询的结构化历史，成功、降级和失败状态准确。
- 所有读取和删除均通过跨用户、跨角色隔离测试。
- 后端全量测试、前端单测和前端构建通过，关键浏览器流程和控制台检查通过。
- 教练、驾校、管理员 Agent 可在后续子项目中直接复用运行记录服务，不需要改变本设计的数据模型。
