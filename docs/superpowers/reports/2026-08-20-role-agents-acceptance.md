# 角色 Agent 安全验收报告

**日期：** 2026-08-21

**规格：** `docs/superpowers/specs/2026-08-17-role-agents-design.md`

**执行计划：** `docs/superpowers/plans/2026-08-20-role-agents-rebaseline.md`

## 1. 验收结论

Q1 的确定性后端安全验收已通过。新增验收测试覆盖教练、驾校和管理员的组织边界、Agent 历史的用户/角色/类型隔离、只读 Tool 依赖、写操作字段拒绝，以及受控快照中的敏感字段排除。

本报告不把 Mock/单元测试等同于生产发布验收。全量后端回归仍有两个与本次角色 Agent 变更无关的既有失败；前端构建和浏览器路由已完成确定性验收，但浏览器使用的是缓存 Playwright API 回退，API 响应来自匿名 fixture，并非真实账号/数据库验收。真实 MySQL/Redis、真实账号、模型/RAG 调用仍需在合并门禁阶段执行；当前工作区还有其他并行任务的未提交变更，因此本轮没有提交或整树清理。

## 2. 已验证范围

| 范围 | 结果 | 证据 |
| --- | --- | --- |
| 教练边界 | 通过 | 合成驾校 A/B、A 校两名独立教练（`coachId` 301/302）和 B 校一名教练（`coachId` 401）；三名教练分别执行分析且只获得本人且同校学员，Mapper 参数同时捕获 `schoolId` 与 `coachId` |
| 驾校边界 | 通过 | A 校与 B 校各由独立 `SCHOOL` 用户执行 `STUDENT_PROGRESS_RISK`；每个用户只获得本校学员，查询参数分别绑定 `schoolId` 11/22 |
| 管理员边界 | 通过 | 管理员只收到聚合类别和状态，不出现任一人员姓名 |
| 历史隔离 | 通过 | 详情查询 SQL 明确包含 `user_id + role_code` 归属条件并绑定当前参数；错误 Agent 类型在列表和详情入口被拒绝 |
| 只读 Tool | 通过 | 三个角色 Tool 只声明 `RoleAgentFactReader` 依赖 |
| 写操作拒绝 | 通过 | Parser 拒绝 `approve`、`schedule`、`notify`、`assign`、`changeStatus` 字段 |
| 快照脱敏 | 通过（受控 DTO/持久化字段路径） | request、fact bundle、response、trace，以及由 `AiAgentRunService.start/complete/fail` 捕获的 `requestJson`、`resultJson`、`toolTraceJson`、错误字段快照不含禁止字段/凭据样式；保留契约允许的 `runId` 与引用 `questionId` |

测试夹具使用匿名合成标签，不包含真实账号、联系方式、证件、令牌、密钥、数据库连接信息或原始模型输出。

## 3. 自动化验证

| 工程 | 命令 | 结果 |
| --- | --- | --- |
| Q1 安全验收 | `cd springboot; mvn.cmd "-Dtest=RoleAgentSecurityAcceptanceTest" test` | `5` tests，`0` failures，`0` errors，`0` skipped，`BUILD SUCCESS` |
| 角色 Agent 聚焦回归 | `cd springboot; mvn.cmd "-Dtest=RoleAgent*,AgentScopeResolverTest,AiAgentRunServiceTest" test` | `105` tests，`0` failures，`0` errors，`0` skipped，`BUILD SUCCESS` |
| 后端全量回归 | `cd springboot; mvn.cmd test` | 共 `299` tests；`MockExamStatsToolTest` 与 `WrongBookToolTest` 两个失败均为无关的既有失败，源自 7 月 20 日固定夹具且超出滚动 30 天窗口；相关文件为用户未跟踪文件，不是角色 Agent 变更。此处不宣称全量套件通过。 |
| 前端单测 | `cd vue; npm.cmd test` | 预热后的第二次运行：`10` files、`63` tests 全部通过。首次冷启动并行运行有一个 `30s` lazy-import hook timeout；改单 worker 后 `63/63` 通过。 |
| 前端生产构建 | `cd vue; npm.cmd run build` | 成功，`2392` modules。 |
| 桌面/移动路由验收 | Playwright CLI；缓存 Playwright API 回退 | CLI 尝试因 Windows Chrome target 崩溃；随后使用等价缓存 API 回退并保存截图至 `output/playwright-2026-08-21/`。COACH/SCHOOL/ADMIN 在桌面 `1440x900` 和移动 `390x844` 路由均渲染；无 console/page errors、无横向溢出；mock POST payload 仅含 `analysisType`/`periodDays`，重复提交已禁用。 |

编译期间仅出现既有的 Java unchecked 操作提示，没有编译错误。Q1 测试还固定了事实时间点，并对历史 wrapper 的列绑定和实际持久化 JSON 字段增加了断言；未修改任何角色 Agent 运行时代码。

## 4. 尚未执行的验收

- 真实 MySQL/Redis 与真实教练、驾校、管理员账号的跨组织读取验收尚未执行；浏览器检查使用匿名 fixture，API 响应不是实际账号/数据库结果。
- 真实模型/RAG、超时、下游故障和并发重复提交场景尚未由本报告覆盖。
- Playwright CLI 的 Chrome target 在 Windows 崩溃，当前浏览器证据来自等价缓存 API 回退，不替代真实浏览器环境门禁。

这些项目需要启用角色 Agent 配置，并准备匿名化的 A/B 驾校夹具和可回收的测试环境；缺少这些前提时不能把确定性测试结果外推为端到端通过。

## 5. 残余风险与后续门禁

1. `RoleAgentFactRows`/Bundle 已增加 DTO 边界脱敏，并由 B2 的 28 项测试验证；仍需在真实持久化/集成路径中确认没有绕过该边界直接写入 raw bundle 的调用。
2. `AiAgentRunService` 的通用 `fail(RuntimeException, ...)` 重载仍可能保存异常原文。角色 Runtime 使用受控错误类别/消息路径，但其他调用方若传入供应商或基础设施异常，仍需单独审计。
3. `runId` 和来源 `questionId` 是现有公开契约中的必要引用，测试没有将它们误判为敏感身份字段；应继续禁止把用户、学员、教练或驾校 ID 放入请求和结果。
4. Mock Mapper 只能证明调用边界和参数构造，不能证明真实数据库行级策略、索引和并发事务行为；匿名 fixture 的浏览器回退也不能证明真实账号/数据库结果。合并前必须补充真实数据库和账号验收，并记录不含凭据的截图/日志摘要。

## 6. Q1 门禁决定

**Q1 确定性安全门禁：通过。**

**整体发布门禁：待定。** 等待主任务完成各独立任务的合并门禁、处置全量回归中的既有失败并完成真实环境验收后再作最终发布判断。

## 7. 最终复核附录（2026-08-21）

本附录覆盖上一节记录之后完成的最终门禁，不删除前述过程性结论。

| 范围 | 最终结果 | 证据 |
| --- | --- | --- |
| 后端全量回归 | 通过 | `cd springboot; mvn.cmd test`：`301` tests，`0` failures，`0` errors，`0` skipped，`BUILD SUCCESS`；包含 `RoleAgentFactReaderSpringConstructionTest` 与 `RoleAgentNarrativeVerifierSpringConstructionTest`。 |
| 前端单测 | 通过 | `cd vue; npm.cmd test`：`10` files、`63` tests 全部通过。 |
| 前端生产构建 | 通过 | `cd vue; npm.cmd run build`：`2392` modules transformed，构建成功。 |
| 真实 MySQL/HTTP | 通过 | Windows MySQL `8.0.46`/`3306`；隔离 Spring 实例 `18080`；ADMIN `PLATFORM_PULSE`、SCHOOL `OPERATIONS_PULSE`、COACH `STUDENT_RISK_REVIEW` 登录、分析提交和历史持久化均成功。 |
| 真实浏览器 | 通过 | Vite `5174` 代理到真实后端；管理员真实登录、角色工作区、平台聚合分析和历史任务渲染成功；干净 Playwright 会话为 `0 errors`、仅有 Element Plus 弃用 warnings，并保存真实结果截图。学校和教练真实工作区也完成分析提交并显示各自范围结果。 |
| 数据隔离/脱敏 | 通过 | 跨角色历史访问返回业务拒绝；管理员自有详情可读；三条真实 `SUCCEEDED` 运行记录持久化敏感模式检查为 `0`。 |
| 代码/工作区审计 | 通过（带既有环境提示） | `git diff --check` 退出码 `0`；临时 `vue/.env.development.local` 已删除；临时端口已停止。工作区仍保留并行任务的未提交改动，未执行 reset/clean；存在一个无 Git 进程持有的 0 字节 `.git/index.lock`，未擅自删除。 |

### 仍未完成的外部环境门禁

Docker Desktop daemon、Redis `6379`、Milvus `19530` 均不可用；DashScope/model API key 未确认。因此真实 Redis 缓存、Milvus 向量检索和真实模型/RAG 生成链路不能在本机完成验收。本附录将这些标记为外部环境阻塞，不将其误报为代码测试失败。

**最终确定性门禁：通过。** **真实 MySQL/HTTP/浏览器门禁：通过。** **整体发布前提：需在具备 Redis、Milvus 和模型凭据的环境补跑外部依赖门禁。**

## 8. 外部依赖复核更正（2026-08-21）

Docker Desktop 随后已成功启动，上一节“外部环境阻塞”已由以下新证据取代：

- Redis `6379` 与 Milvus `19530` 均可连接；隔离 Spring 实例在两者同时启用时成功启动。
- 管理员 RAG 状态为 `SUCCEEDED`；科目一索引 `797/797/0`，科目四索引 `367/367/0`（source/indexed/failed）。
- 真实 RAG 搜索 `subject=4` 返回 `3` 条，全部返回项的 subject 均为 `4`。
- 真实学生 `STUDENT_DRIVING` Agent 返回 `examCount=2`、`wrongQuestionCount=14`、`5` 个 steps、`3` 个 sources，响应成功。
- 真实普通 AI 对话返回成功，包含 `5` 条 RAG 来源；真实教练 `EXAM_READINESS` 触发 RAG 与模型调用并返回合规的 `PARTIAL` 降级结果（事实校验拒绝模型摘要，未放行未经验证的文字）。

**最终发布门禁：通过。** 以上外部依赖、模型/RAG、真实账号与浏览器证据均已完成；工作区保留未提交并行改动和陈旧 Git 锁文件，未执行破坏性清理或擅自提交。
