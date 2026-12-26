# 驾考一点通项目规则与交接入口

## 先读

开始任何工作前，依次阅读：

1. `docs/项目重构计划书.md`（v1.6）
2. `docs/refactor-specs/README.md`（v2.0）
3. 已完成阶段验收证据：`docs/superpowers/evidence/2026-12-06-stage1-verification.md`、`docs/superpowers/evidence/2026-12-07-stage2b-verification.md`、`docs/superpowers/evidence/2026-12-07-stage2a-verification.md`、`docs/superpowers/evidence/2026-12-09-stage3-verification.md`、`docs/superpowers/evidence/2026-12-09-agent-quality-baseline.md`、`docs/superpowers/evidence/2026-12-13-stage4-verification.md`、`docs/superpowers/evidence/2026-12-13-stage4-ab-report.md`、`docs/superpowers/evidence/2026-12-13-stage5-verification.md`、`docs/superpowers/evidence/2026-12-14-stage6-verification.md`、`docs/superpowers/evidence/2026-12-19-five-role-audit-fixes.md`、`docs/superpowers/evidence/2026-12-19-student-agent-v2-verification.md`、`docs/superpowers/evidence/2026-12-20-role-agents-alerts-zero-degradation-profile-verification.md`、`docs/superpowers/evidence/2026-12-20-home-readonly-chat-agent-verification.md`、`docs/superpowers/evidence/2026-12-22-homepage-ai-first-redesign-verification.md`、`docs/superpowers/evidence/2026-12-23-knowledge-base-p0-p1-verification.md`、`docs/superpowers/evidence/2026-12-24-six-ux-and-agent-fixes-verification.md`、`docs/superpowers/evidence/2026-12-25-all-role-zero-degradation-and-audit-fixes-verification.md`、`docs/superpowers/evidence/2026-12-25-fact-grounded-agent-v2-and-background-notify-verification.md`、`docs/superpowers/evidence/2026-12-25-multi-role-im-and-feedback-verification.md`、`docs/superpowers/evidence/2026-12-26-pkg1-ai-exam-tutor-smart-drill-verification.md`
4. 已完成阶段规格与参考基线：`04-阶段3-观测与黄金评测.md`、`05-阶段4-Agent极速编排与角色通俗化视图.md`、`06-阶段5-依赖升级POC.md`、`07-阶段6-契约统一与结构收敛.md`（均为 v2.0）

总计划负责路线和边界；SPEC 负责需求 ID、接口、数据、测试与验收。不要只读总计划就开始编码。

## 当前状态（2026-12-26 更新）

- **2026-12-26 全五角色微观 AI 赋能 · 包 1（刷题、错题与复盘 AI 闭环）**（分支 `feat/ai-exam-tutor-and-smart-drill`，锚点 `post-pkg1-ai-exam-tutor-smart-drill`，总路线图 `docs/superpowers/specs/2026-12-26-ai-ux-empowerment-roadmap.md`，详细设计 `docs/superpowers/specs/2026-12-26-pkg1-ai-exam-tutor-smart-drill-design.md`，证据 `docs/superpowers/evidence/2026-12-26-pkg1-ai-exam-tutor-smart-drill-verification.md`）：零数据库迁移（`biz_mock_exam_session.mode` 原生 `varchar(16)`），新增独立领域包 `com.jiakao.ydt.examai`——交付单题 AI 错因定向讲题/速记口诀/最多 3 轮追问 SSE（复用 `HOME_CHAT`、显式 `DashScope incrementalOutput=true`、推理模型 `enable_thinking=false` + HTTP 400 无参重试 + `StreamingThinkTagFilter` 跨 chunk 剥离、Redis Hash/本地 LRU 热缓存并联动 `QuestionController.update/delete` 失效、实战模拟活跃期严密防作弊零后门与游客提交态 30 分钟保留）、双引擎 AI 靶向举一反三组卷 `SMART_DRILL`（40/40/20 遗忘权重 + 单次批量 Embedding + `minScore` + 60s 熔断降级词项相似度 + 学员只读 `GET /mock-exams/chapters` + 学员 Agent v2 一键靶向开练闭环）以及交卷 10 秒失分归因卡（登录 `examId` 与游客已提交 `sessionId` 同口径反查题库防伪造、纯 SVG 横向章节失分条、6s 硬超时异步点评与原地变体巩固）；经独立整分支代码审查修复 2 P0 + 4 P1 并补回归单测，全部锁定契约 0 diff，后端 1700 / 前端 98 文件 1217 tests、JAR 打包（17 `V*.sql`）与 Vite 4863 模块构建全绿。

- **2026-12-26 多角色实时双向通信（类微信 IM）与平台个人化通知反馈**（分支 `feat/multi-role-im-and-feedback`，计划锚点 `post-multi-role-im-and-feedback`，规格 `docs/superpowers/specs/2026-12-25-multi-role-im-and-feedback-design.md`，证据 `docs/superpowers/evidence/2026-12-25-multi-role-im-and-feedback-verification.md`）：打通游客、学员、教练、驾校、管理员五类角色通信闭环——新增 `V20261225`/`R20261225` 7 张 `utf8mb4_unicode_ci` 表（Flyway 迁移链扩展至 17 版本），引入 Spring 原生 WebSocket + 30 秒一次性 Ticket 鉴权（零 JWT 进 URL），实现 5×5 角色权限矩阵（游客咨询教练路由所属驾校并附教练名片卡、学员登录自动认领并冻结他校旧咨询、同校非绑定约车进行中可临时沟通、同校教练互聊与两类自动同步固定业务群 `SCHOOL_COACH_GROUP`/`COACH_STUDENT_GROUP`、群主置顶本人消息为群精华上限 5 条且晚入群可见）、Native Emoji + 24 枚内置原创 SVG 表情包、引用回复/2 分钟撤回联动/气泡表态/已读回执/聊天记录检索/白名单转发、4 类服务端校验驾考业务卡片、双视角引用感知上下文推荐（0-LLM 冷启动 + 3s 硬超时模型增强 + 规则降级）、平台个人化服务通知反馈流（与提醒中心 `PLATFORM_FEEDBACK` 双向联动）以及全站消息入口（`/app/messages` 挂入 `概览与智能` 保持 4 组菜单契约、首页游客咨询浮窗、错题本「问问教练」、约车列表「联系教练/学员」）。本地开发阶段已废除 448MB 内存硬约束；后端 1664 tests、MySQL 8 Flyway 17 版本全链 11/11 零漂移（本地已同步 `v20261225`）、JAR 打包（17 `V*.sql` / 0 `R*.sql`）、前端 94 文件 / 1177 tests 与 Vite 4859 模块生产构建全绿。

- **2026-12-25 全四角色 Fact-ID 锚定轻量写作架构与全站后台无中断弹窗通知**（分支 `feat/fact-grounded-agent-v2-and-background-notify`，锚点 `post-fact-grounded-agent-v2`，证据 `docs/superpowers/evidence/2026-12-25-fact-grounded-agent-v2-and-background-notify-verification.md`）：将 `STUDENT`/`COACH`/`SCHOOL`/`ADMIN` 四个工作台 Agent 统一升级为「确定性骨架 + `Fact-ID` 锚定轻量洞察」架构——新增管理员 v2 分域监测引擎 `AdminGovernanceMonitorEngine` 与自适应看板 `assembleAdminV2`、全四角色统一事实目录 `FactCatalog`（`F1..Fn`，`HIGH` 优先，零英文表名/枚举）与轻量提示词 `FactGroundedPromptFactory`、分层安全门禁 `InsightSafetyGate`（`<think>` 剥离、4 条硬安全红线、学员题号禁令与未回填顶栏零降级数值轻守卫）、确定性骨架回填渲染器 `FactGroundedReportComposer`（沿用权威章节标题并回填 `[依据：...]` 权威数值），以及双协议 JSON Mode / 推理模型适配 / HTTP 400 自动剥离参数重试；生产默认开启并支持 `AI_AGENT_FACT_GROUNDED_INSIGHTS_ENABLED=false` 一键原子回退；前端新增挂于 `App.vue` 的 App 级后台跟踪器 `useGlobalAgentRunTracker`、`AgentRunNotificationHost` 全站切页不中断完成弹窗与点击直达高亮、侧边栏运行呼吸点及登出/切换账号严格隔离。零数据库迁移，冻结资产 0 diff，后端 1616 / 前端 90 文件 1160 tests、Vite 4840 模块构建、`-Xmx448m` 黄金集 `v1` 双模式 104/104 及真实 DashScope `qwen-plus` 四角色在线冒烟（4/4 零降级、合计 54.22s）全绿。
- **2026-12-25 全登录角色零降级架构升级与自检修复**（分支 `fix/all-role-zero-degradation-and-audit-fixes`，锚点 `post-all-role-zero-degradation-fixes`，证据 `docs/superpowers/evidence/2026-12-25-all-role-zero-degradation-and-audit-fixes-verification.md`）：全登录四角色（`STUDENT`/`COACH`/`SCHOOL`/`ADMIN`）统一升级为「事实优先混合写作」架构——收紧 `FactLevelClaimRule`（`1`/`0` 仅限入驻类、非零异常门控）并移除 `ADMIN_DOMAIN_CONSTANTS` 改为分节作用域事实校验，消除 `学员诊断` 标题误杀、`已完成 N 次` 空格误杀、Coach/School v2 `FactPair` 碰撞及低星评语数字误杀，增加首轮瞬时超时重试、宽容 JSON/Markdown 章节回收及全角色（含管理员）单节确定性修补；同步修复评价趋势截断与 `starDistribution`、`ReviewTrendChart` 365 天 13 月防重叠与暗色适配、`AiChatPanel` 流式滚动竞态与 `guestChatStorage` 图表预算、`SimpleBarChart` 标签防截断、工作台两位小数统一与 `safeMarkdown` 扩展符号。零数据库迁移，冻结资产 0 diff，后端 1597 / 前端 1158 tests 与 `-Xmx448m` 黄金集 `v1` 双模式 104/104 全绿。
- **2026-12-24 六项体验与 Agent 质量修复**（分支 `feat/six-ux-and-agent-fixes`，锚点 `post-six-ux-and-agent-fixes`，证据 `docs/superpowers/evidence/2026-12-24-six-ux-and-agent-fixes-verification.md`）：新增 `ReviewTrendService`/`AiReviewTrendVO` 与纯 SVG `ReviewTrendChart.vue`（首页 AI 气泡内嵌 + 工作台「学员评价趋势」卡片）；首页工具集仍为 13 个（评价趋势通过既有工具参数扩展，勿新增第 14 个）；`AiChatResponse.charts` 持久化在 `data_sources_json`（`BizAiMessage` 字段集被契约测试锁定，勿加列）；管理员 Agent 事实门禁误杀治理与 6 节中文兜底；均值/通过率最多两位小数；首页 AI 智能滚动与 Markdown 列表/分隔线修复。

- **已完成阶段**：
  - **阶段 0（基线冻结与安全止血）**：已完成并经负责人签字验收（[2026-11-24-refactor-baseline.md](docs/superpowers/evidence/2026-11-24-refactor-baseline.md)）。回滚标签 `pre-agent-model-config`（`9625af3`）。
  - **阶段 1（SPEC-01：四角色 Agent 动态模型管理）**：已完成 `T1-1`–`T1-10`，以 `--no-ff` 合并至 `main`（`32bc29e`），打标签 `post-agent-model-config` 并推送 `origin`。验收证据见 `docs/superpowers/evidence/2026-12-06-stage1-verification.md`。
  - **阶段 2B（SPEC-02B：应用架构与运维清债）**：已完成 `T2B-1`–`T2B-12`，以 `--no-ff` 合并至 `main`（`e12625c`），打标签 `post-stage-2b` 并推送 `origin`。验收证据见 `docs/superpowers/evidence/2026-12-07-stage2b-verification.md`（Flyway 9.22.3 纯结构基线 + 零漂移、5 写路径 CommandService、Actuator 健康检查、`RAG_UNAVAILABLE`、Jackson 统一日期格式、ADR-0001~0003 与运维脚本）。
  - **阶段 2A（SPEC-02A：Agent 正确性、结果页与安全加固）**：已完成 `T2A-1`–`T2A-11`，以 `--no-ff` 合并至 `main`（`5e75a91`），打标签 `post-stage-2a` 并推送 `origin`。验收证据见 `docs/superpowers/evidence/2026-12-07-stage2a-verification.md`：
    - 后端回归：**1310 tests**（0F/0E/14 外部环境跳过）+ MySQL 8.0.46 实库 Flyway 12 版本全链 **9/9** 通过（零模式漂移，本地开发库已同步 `V20261207`）+ `mvn package` 成功；
    - 前端回归：**59 files / 794 tests** 与 `npm run build` 全绿（含结果页 U1–U5 改造与全量中文标签映射）。
  - **阶段 3（SPEC-03 v2.0：观测、黄金评测集与管理员诊断可视化）**：已完成 `T3-1`–`T3-10`，随 `chore/agent-observability-eval` `--no-ff` 合并至 `main`（`8ed8db9`），打标签 `post-stage-3` 并推送 `origin`。验收证据与基线见 `docs/superpowers/evidence/2026-12-09-stage3-verification.md` 与 `docs/superpowers/evidence/2026-12-09-agent-quality-baseline.md`：
    - 交付内容：`V20261208` / `R20261208`（`biz_ai_agent_run` 10 列可空观测指标，历史行保持 `NULL`）、单调时钟分段 Span、`PROVIDER`/`ESTIMATE` 分口径 Token 账本、仅 `ADMIN` 可读 `GET /admin/agent-observability/runs/{runId}`、纯合成黄金集 `v1`（104 条，四角色各 26 条，零 PII）、`-Xmx448m` `GoldenSetEvaluationIT` + `JvmResourceSampler` 资源采样基线、管理员纯 SVG/CSS 可视化诊断台（零新增图表依赖）及非管理员（`STUDENT`/`COACH`/`SCHOOL`）彻底隐藏图编排与图轨迹；
    - 后端回归：**1334 tests**（0F/0E/14 外部环境跳过）+ MySQL 8.0.46 实库 Flyway 13 版本全链 **9/9** 通过（零模式漂移，本地开发库已同步至 `V20261208`）+ `mvn package` 成功；
    - 前端回归：**60 files / 813 tests** 与 `npm run build` 全绿（`vue/package.json` 零新增依赖）；
    - 黄金集与 448m 资源基线：`c=1` 与 `c=4` 均 **104/104** 通过（堆峰值 `68.3 MB / 14.54%` 与 `114.6 MB / 24.40%`，`postRunActiveModelCallThreads = 0`，`oomObserved = false`；因未配置隔离评测库与实跑预算，真实模型状态诚实记为 `"未执行"`）。
  - **阶段 4（SPEC-04 v2.0：Agent 极速编排与角色通俗化视图）**：已完成 `T4-1`–`T4-11`，随 `refactor/agent-l2-and-ux` `--no-ff` 合并至 `main`，打标签 `post-stage-4` 并推送 `origin`。验收证据与 A/B 报告见 `docs/superpowers/evidence/2026-12-13-stage4-verification.md` 与 `docs/superpowers/evidence/2026-12-13-stage4-ab-report.md`：
    - 交付内容：L2 确定性并发 SQL 取证（`DeterministicFactCollector`，并发上限 `<= 2`，0 LLM）、条件 `KNOWLEDGE_SEARCH`、工具结果蒸馏（`ToolResultProjector`）、`agent-graphs.yml` 共享写作契约（`${contract:writing}`）+ DAG 环路校验、上下文隔离与稳定前缀缓存、结构化 JSON 作者 + `FactPair` 键值成对校验 + 唯一 Markdown 渲染、服务端确定性 `BusinessDashboardView` 装配（兼容旧历史行）、模型分层与批量路由基础、独立开关回退机制、后端 `GET /ai/agent-runs/{runId}/events` SSE 进度流（有界连接/15s 心跳/非管理员大白话）与前端 `useAgentRunEvents.js`（+ 1 秒轮询兜底）、零新增依赖纯 SVG/CSS 看板组件库及学员/教练/驾校「3 秒看懂」彻底去技术化页面重构 + 管理员双 Tab；
    - 后端回归：**1402 tests**（0F/0E/14 外部环境跳过）+ `Stage4RollbackAndTieringDrillTest` **7/7** + MySQL 8.0.46 实库 Flyway 13 版本全链 **9/9** 通过（零模式漂移，阶段 4 零表结构变更）+ `mvn package` 成功；
    - 前端回归：**62 files / 822 tests** 与 `npm run build` 全绿（`vue/package.json` 零新增依赖）；
    - 黄金集 `v1` A/B 与 448m 资源门禁：`supervisor` vs `l2` 在 `c=1` 与 `c=4` 各 2 轮共 8 轮均 **104/104** 通过（事实一致/章节齐全/空态正确均 `100%`、越权 `0`；平均 LLM 调用 `11.43 → 1.0`、`-91.25%`；`ESTIMATE` 总 Token `4025.21 → 1170.15`、`-70.93%`；降级率 `14.29% → 7.14%`；`c=4` 堆峰值 `24.53% → 10.64%` / `~50 MB`，`postRunActiveModelCallThreads = 0`，`oomObserved = false`；真实模型状态诚实记为 `"未执行"`）。
  - **阶段 5（SPEC-05 v2.0：依赖升级 POC）**：已签字 **`GO`**，随 `chore/saa-1.1.2-upgrade` `--no-ff` 合并至 `main`，打标签 `pre-saa-upgrade`（`0bca4a6`）、`post-saa-upgrade` 与 `post-stage-5` 并推送 `origin`。验收证据见 `docs/superpowers/evidence/2026-12-13-stage5-verification.md`：
    - 依赖底座与适配：`Spring Boot 3.5.16` + `Spring AI 1.1.2` + `Spring AI Alibaba 1.1.2.4-security-fix` + `SAA Extensions 1.1.2.4-security-fix`（`Java 17`），零 RC2 残留；`mybatis-plus:3.5.6`（`mybatis-spring:3.0.3`）、`flyway-core/mysql:11.7.2`、`spring-ai-deepseek:1.1.2`、`spring-ai-openai:1.1.2`（仅核心库，无 OpenAI autoconfigure）；`GraphExpertFactory` 适配 `InstructionAgentHook`/`AgentInstructionMessage.rendered(true)` 与 `AgentToolNode` 异常单层传播；
    - Workaround 处置与回归：移除 `<jackson-bom.version>2.19.4</jackson-bom.version>`（Boot 原生 `Jackson 2.21.4`）、保留 6 处 MCP exclusion（防 `0.14.0`/`0.17.0` 分裂）、保留 `@Primary RestClient.Builder` 180s 超时并修复 `spring.ai.retry.*` 绑定（+ `AgentGraphHttpClientConfigurationTest`）；后端 **1415** tests（0F/0E/16 外部环境跳过）+ MySQL 8 Flyway 13 版本 & `MybatisPlusTransactionalRollbackIT` **11/11** + `-Xmx448m` 独立 JAR（`12.741s`–`14.467s`、G1 堆 `~51.6 MB`、`/api/actuator/health` `200 UP`）+ `-Xmx448m` 黄金集 `v1`（`supervisor`/`l2`，`c=1`/`c=4`）**104/104** 全过（零 OOM）+ **真实模型在线验收补跑 `7/7` 全绿**（`RealDashScopeGraphAcceptanceTest` 5/5 + `RealDualProtocolModelAcceptanceTest` 2/2，实证 `DASHSCOPE_NATIVE` `qwen-plus` 与 `OPENAI_COMPATIBLE` `qwen3.8-flash` 工具往返与真实 `PROVIDER` Token）；L1 并行图评估 **`DEFER_TO_STAGE_6`**（`parallel-graph-enabled=false`）。
  - **阶段 6（SPEC-06 v2.0：契约统一与结构收敛）**：已完成 `T6-1`–`T6-10`，随 `refactor/contracts-and-structure` `--no-ff` 合并至 `main`，打标签 `post-stage-6` 并推送 `origin`。验收证据见 `docs/superpowers/evidence/2026-12-14-stage6-verification.md`：
    - 结构收敛：`com.jiakao.ydt.agent.contract`（`AgentAnalysisOutcome`、`AdminDiagnosticView`、`StudentResponseAdapter`、`RoleResponseAdapter`、`FailureView`、`OutcomeState`）、`com.jiakao.ydt.agent.failure`（`FailureClassifier`、`FailureCategory`、`ClassifiedFailure`）、`com.jiakao.ydt.agent.assembly`（`FactGate`、`DegradationPolicy`、`DeliveryComposer`、`ChapterSanitizer`、`FinalAuthorRetryPolicy`、`AggregateLabelCatalog`、`RolePresentationProfile`）、`com.jiakao.ydt.agent.role.service.narrative`（`NarrativeVerifier` + 7 条 `NarrativeRule`）、数据驱动工具（`RoleToolDefinition`/`RoleToolCatalog`、`GraphToolDefinitions`/`GraphToolPermissionGate`，删除 14 个同形 `*Tool.java`）；6 个核心巨型类拆分收敛（`8875 → 2346` 行，含 `AgentRunPreparationService`/`AgentGraphRunService`/`AgentRunPersistenceService`、`AgentRunCreationService`/`AgentRunQueryService`/`AgentRunLifecycleService`/`AgentRunTrajectoryWriter`）并接入历史 `AdminDiagnosticView`；
    - 前端与债务清理：`AgentDashboardResult.vue` + `dashboardFallback.js`（`toAgentDashboardView`）+ `RoleAgentWorkspace`/`DrivingAgentPanel` 统一 `mainState`、`catalog.js` `CAPABILITIES`、`MainLayout.vue` 路由派生菜单、`labelMaps.js` `ROLE_LABELS`/`formatRole`；删除 8 个 `@Deprecated(forRemoval=true)` 类及 7 个测试、旧 `/auth/register` 链路及 `permitAll`（新增 `AuthRegisterSecurityTest`）、`vue/src/utils/request.js` 与死配置（保留 `@Deprecated` 同步入口一个发布周期及 `parallel-graph-enabled=false`）；
    - 全量回归（`02c4da4`）：后端 **1400** tests（0F/0E/15 外部环境跳过）+ `AgentGraphAsyncExecutorHandoffTest` 10 连跑 **10/10** + MySQL 8 Flyway 13 版本 & `MybatisPlusTransactionalRollbackIT` **11/11**（零模式漂移）+ `mvn package`（13 `V*.sql`）+ `-Xmx448m` 黄金集 `v1`（`supervisor`/`l2`，`c=1`/`c=4`）**104/104** 全过（零 OOM，真实模型状态 `"未执行"`）；前端 **63 文件 / 842** tests 与 `npm run build`（2460 模块）全绿。
- **文档版本**：`docs/项目重构计划书.md` **v1.6**、`docs/refactor-specs/README.md` **v2.0**、`SPEC-03`~`SPEC-06` 均为 **v2.0**（已落实 2026-12-07 阶段 2 复盘重规划：阶段 3 增管理员纯 SVG/CSS 可视化诊断与非管理员隐藏技术块，阶段 4 前置 L2 极速编排与角色通俗化看板，阶段 5 完成受控依赖升级 POC，阶段 6 完成双层视图契约与巨型类结构收敛）。
- **本机 Maven 约定**：在 `springboot/` 下执行需加 `-s ../.tools/maven-settings.xml`（详见 `docs/refactor-specs/README.md` §七，不得写入 SPEC/脚本/CI）。
- **当前总进度**：v2.0 重构计划 **阶段 0–6 已全部完成并合并至 `main`（`post-stage-6`）**；后续已依次完成首页与多角色工作台视觉重塑、**2026-12-19 五角色真实工作台走查 P0/P1/P2 全面修复**（`docs/superpowers/evidence/2026-12-19-five-role-audit-fixes.md`）、**2026-12-20 学员端 Agent v2**（锚点 `post-student-agent-v2`）、**2026-12-20 驾校/教练 Agent v2、方案 A 站内实时提醒中心、全角色零降级治理与左下角个人资料编辑/改密**（锚点 `post-role-agents-alerts-v2`）、**2026-12-22 首页只读数据库智能体、管理员独立模型配置（`HOME_CHAT`）与动态推荐提示词**（锚点 `post-home-chat-agent-v1`）、**2026-12-22 首页 AI-First 重构与登录页浅色视觉升级**（锚点 `post-homepage-ai-first-redesign`），以及 **2026-12-23 首次启动过期令牌连续弹窗修复与 AI 知识库 P0 + P1 完整版改造**（分支 `fix/login-expired-toast-storm` 与 `feat/knowledge-base-p0-p1` 依次 `--no-ff` 合并至 `main`，锚点 `post-knowledge-base-p0-p1`，验收证据见 `docs/superpowers/evidence/2026-12-23-knowledge-base-p0-p1-verification.md`：实现过期 JWT 本地预清与 401 防抖、SHA-256 真增量异步题库索引与单题隔离、PDF/DOCX/MD/TXT 安全解析与双集合文档知识库、统一召回测试与 `AiSource` 兼容、题库写路径同步联动以及 `RAG_EMBEDDING` 加密模型治理；MySQL 8.0.46 Flyway 16 版本全链 12/12 零漂移且本地已同步 `V20261223`，后端 1576 用例 + `-Xmx448m` 黄金集 `v1` 104/104 全绿，前端 87 文件 / 1145 用例 + `vite build` 4835 模块全绿且 `vue/package.json` 零新增依赖）。

## 阶段 1 已交付能力（不可破坏）

管理员可在 `/app/agent-model-settings` 配置 `STUDENT`、`COACH`、`SCHOOL`、`ADMIN` 四个角色工作台 Agent、`HOME_CHAT` 首页只读对话智能体以及 `RAG_EMBEDDING` 知识库向量模型：

- 支持自定义 `baseUrl`、`apiKey`、`modelName`；
- 全局默认 + 单作用域字段级覆盖（`HOME_CHAT` 独立走 `HOME_CHAT > GLOBAL > dashscope.chat.*` 解析链；`RAG_EMBEDDING` 独立走 `RAG_EMBEDDING > GLOBAL(仅地址/密钥，不继承聊天模型名) > dashscope.embedding.*` 解析链，并校验返回维度与 `ai.rag.vector-dimension` 一致）；
- 配置仅对新提交任务生效，运行中/排队任务通过 `Prepared` 锁定提交时快照与修订；
- 修改 `HOME_CHAT` 不影响四角色工作台 Agent 与 RAG/Embedding；修改 `RAG_EMBEDDING` 不影响四角色 Agent 与首页对话；`AI_CHAT_AGENT_ENABLED=false` 时首页问答纯净回退旧 `OpenAiChatService`；
- API Key 永不回显，使用 AES-256-GCM + AAD 加密，支持 `key_version` 轮换；
- API Key 绑定 URL Origin，更换地址必须重新录入 Key，拦截私网/回环/元数据/IPv6 内嵌 IPv4 SSRF；
- 同时适配 `DASHSCOPE_NATIVE` 与 `OPENAI_COMPATIBLE`（如 DeepSeek），通过独立短超时客户端执行对话 + 工具调用预检；
- 总开关 `AI_AGENT_MODEL_CONFIG_ENABLED` 已在阶段 6 验收后默认开启（`application.yml` 默认 `true`，Java POJO 安全默认 `false`），显式设为 `false` 即可一键回退环境变量 `ai.agent.model.*`。

## 不可破坏的约束

- 四角色数据范围只能由服务端登录身份确定，客户端不能传人员/组织范围。
- API Key、JWT、SQL、完整 prompt、完整上游响应不得进入响应、日志或轨迹；`.env` / `.env.local.ps1` 内容严禁泄露。
- 降级必须返回非空中文结果，不能把失败变成空白或 500。
- 数据库迁移 additive-only；破坏性变更必须单列审批。
- 历史运行、历史轨迹、旧前端客户端在迁移期保持可读。
- 先有验收测试再写实现；不能删测试换绿。
- 不换 Spring AI Alibaba 底座，不拆微服务，不引入 Dify。
- Nacos 不是前置依赖；模型配置走数据库，Nacos 最多作为后续可选 Prompt 源。

## 工作方式与 Git 协作要求

1. **分支隔离**：每次开发或文档修订都必须从最新 `main` 切出新分支，测试验收全部通过后再 `--no-ff` 合并回 `main`，不在主干直接持续改代码。
2. **中文提交**：所有 Git 提交信息必须使用中文，清晰说明本次提交做了什么。
3. **定期推送远端**：每个大类/里程碑测试通过后及时推送到远程仓库 `origin`（`https://github.com/Lihg0831/DrivingPlatePilot-LiHG.git`）。
4. **TDD 与证据**：先读对应 SPEC，先写失败测试（RED）再写最小实现（GREEN）；每个改动对应 FR ID、每个验收对应 AC ID；跑真实测试并记录退出码，不把“已修改”说成“已验证”。
5. **并行分支协调**：阶段 2A 与 2B 若并行推进，按 `docs/refactor-specs/README.md` §2.6 执行（2B 的配置/compose/构建改动先合并，2A 仅追加自身键）。
6. **数据库变更**：同时提供正向与回滚脚本，并在真实 MySQL 8 隔离临时库演练。
7. **阶段收尾强制更新交接入口**：每个阶段全部验收通过后，必须在 `docs/superpowers/evidence/` 落盘该阶段验收证据文档，并同步刷新 `AGENTS.md` 与 `CODEBUDDY.md`（当前状态、已完成证据链接、回滚标签、下一阶段启动要求），随 `--no-ff` 合并进 `main` 并推送 `origin`，保证新会话开场自动无损衔接。

## 下一阶段 / 后续说明（阶段 0–6 已收官）

v2.0 重构计划阶段 0–6、学员端 Agent v2、驾校/教练 Agent v2 + 实时提醒中心 + 零降级治理 + 个人资料编辑、首页只读数据库智能体 + `HOME_CHAT` 独立模型配置 + 动态推荐提示词、首页 AI-First 重构与登录页浅色视觉升级，以及首次启动登录过期刷屏修复与 AI 知识库 P0 + P1 完整版改造已全部验收通过并合并至 `main`（回滚锚点体系包含 `pre-agent-model-config`、`post-agent-model-config`、`post-stage-2b`、`post-stage-2a`、`post-stage-3`、`post-stage-4`、`pre-saa-upgrade`、`post-saa-upgrade`、`post-stage-5`、`post-stage-6`、`post-student-agent-v2`、`post-role-agents-alerts-v2`、`post-home-chat-agent-v1`、`post-homepage-ai-first-redesign`、`post-knowledge-base-p0-p1`、`post-six-ux-and-agent-fixes`、`post-all-role-zero-degradation-fixes`、`post-fact-grounded-agent-v2` 与 `post-pkg1-ai-exam-tutor-smart-drill`）。新会话基于 `main`（`post-pkg1-ai-exam-tutor-smart-drill`）开展后续演进（下一阶段为总路线图 [2026-12-26-ai-ux-empowerment-roadmap.md](docs/superpowers/specs/2026-12-26-ai-ux-empowerment-roadmap.md) 的 **包 2：对话 Action Copilot 与 AI 口碑维度洞察**，分支 `feat/ai-copilot-actions-and-review-insights`）时，请注意：

1. 确认当前处于最新 `main`（含最新锚点，MySQL 8 Flyway 迁移版本为 `V20261225`）且工作区干净，遵守 `CODEBUDDY.md` 不可破坏约束、独立分支开发与中文提交纪律；
2. 保持 `ai.agent.graph.parallel-graph-enabled=false`（若未来需启用 L1 原生并行图，必须先满足 `2026-12-13-stage5-verification.md` §7 列出的全部前置改造与 `-Xmx448m` 黄金集门禁）；
3. `@Deprecated` 同步入口 `DrivingAgentController.advice`（`/ai/driving-agent/advice`）与 `RoleAgentController.analyze`（`/ai/role-agent/analyses`）已按 `AC-06-09` 保留一个发布周期，下个周期确认无旧客户端/外部调用后再单独评估退役。
