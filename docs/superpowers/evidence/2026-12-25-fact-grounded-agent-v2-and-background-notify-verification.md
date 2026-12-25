# 2026-12-25 全四角色 Fact-ID 锚定轻量写作架构与全站后台无中断弹窗通知验收证据

- **日期**：2026-12-25
- **开发分支**：`feat/fact-grounded-agent-v2-and-background-notify`（从 `main` @ `d8f3ef8` 切出，`--no-ff` 合并回 `main`）
- **回滚锚点标签**：`post-fact-grounded-agent-v2`（基线：`post-all-role-zero-degradation-fixes` / `d8f3ef8`）
- **设计规格**：`docs/superpowers/specs/2026-12-25-fact-grounded-agent-v2-and-background-notify-design.md`
- **实施计划**：`docs/superpowers/plans/2026-12-25-fact-grounded-agent-v2-and-background-notify.md`
- **数据库迁移**：零表结构与迁移脚本变更（当前 Flyway 仍为 16 版本 `V20261223`）
- **冻结资产校验**：`vue/package.json`、`springboot/src/main/resources/agent-graphs.yml`、`springboot/src/test/resources/golden/v1`、`springboot/src/main/java/com/jiakao/ydt/service/OpenAiChatService.java`、`database/migrations` 全部 **0 diff**

---

## 一、核心交付与验收条款闭环（AC-FG-01 ~ AC-FG-07 & AC-BG-01 ~ AC-BG-04）

### 1. 全四角色「确定性骨架 + Fact-ID 锚定轻量洞察」后端架构
- **AC-FG-01（管理员 v2 分域监测引擎与自适应经营看板）**：
  - 新增 [AdminGovernanceReport.java](../../../springboot/src/main/java/com/jiakao/ydt/agent/admin/AdminGovernanceReport.java) 与 [AdminGovernanceMonitorEngine.java](../../../springboot/src/main/java/com/jiakao/ydt/agent/admin/AdminGovernanceMonitorEngine.java)，严格维持既有三种分析类型（`PLATFORM_PULSE` / `DATA_QUALITY_REVIEW` / `AI_GOVERNANCE_REVIEW`）只读 SQL 边界，仅在对应分桶存在时于 Java 层确定性派生合计项与比率（如预约总数 `198`、取消率 `20.2%`），且显式区分近期 `enrollment_status` 与超阈值 `stale_enrollment`，绝不回灌污染 `RoleAgentFactBundle`。
  - 扩展 [BusinessDashboardAssembler.java](../../../springboot/src/main/java/com/jiakao/ydt/agent/dashboard/BusinessDashboardAssembler.java) 新增 `assembleAdminV2`，按分析类型自适应装配指标卡、分布图与高亮治理项。
- **AC-FG-02（全四角色统一事实目录与紧凑轻量提示词）**：
  - 新增 [FactEntry.java](../../../springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/grounded/FactEntry.java)、[FactCatalog.java](../../../springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/grounded/FactCatalog.java)、[FactCatalogBuilders.java](../../../springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/grounded/FactCatalogBuilders.java) 与 [FactGroundedPromptFactory.java](../../../springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/grounded/FactGroundedPromptFactory.java)，为 `ADMIN`、`STUDENT`、`COACH`、`SCHOOL` 四角色统一装配上限 24 条、`HIGH` 优先不截断的纯中文 `F1..Fn` 事实目录（零英文表名/枚举、`StablePrefixPromptBuilder` 稳定静态前缀哈希）。
- **AC-FG-03 / AC-FG-04（分层安全门禁、零误杀与确定性骨架回填）**：
  - 新增 [FactGroundedInsightPayload.java](../../../springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/grounded/FactGroundedInsightPayload.java)、[InsightSafetyGate.java](../../../springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/grounded/InsightSafetyGate.java) 与 [FactGroundedReportComposer.java](../../../springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/grounded/FactGroundedReportComposer.java)，并在 [DeliveryFacts.java](../../../springboot/src/main/java/com/jiakao/ydt/agent/role/service/narrative/DeliveryFacts.java) / [NarrativeVerifier.java](../../../springboot/src/main/java/com/jiakao/ydt/agent/role/service/narrative/NarrativeVerifier.java) 建立无重复桥接。
  - 自动剥离 `<think>...</think>` 与宽容解析 JSON；对 `insights`/`focusAnswer` 仅执行 4 条硬安全红线（敏感/SQL/表名泄露、AI 自执行写操作声明、虚构人名、学员具体题号禁令）与 `factIds` 闭集清洗，彻底消除数字/状态/成对规则误杀；对未回填顶栏 `headline`/`plainActions` 保留零降级数值轻守卫（单槽位静默回退确定性文案，0 降级风险）。
  - 服务端按 `StructuredAuthorContract` 权威章节顺序拼装完整 Markdown 并回填 `[依据：...]` 权威指标；仅真故障（模型持续失败/超时、部分 SQL 取证失败、重试后无合法 JSON 或 0 条安全洞察）才标记 `DEGRADED`；局部修补/无效 `factId` 剔除保持 `SUCCEEDED` 并在 `VERIFY` Span 记录 `repaired_items=` / `dropped_fact_ids=`。
- **AC-FG-05 / AC-FG-06（双协议 JSON Mode、推理模型适配与原子回退开关）**：
  - 新增 [FactGroundedAuthorOptions.java](../../../springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/grounded/FactGroundedAuthorOptions.java)，补齐 [TracedChatModel.java](../../../springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/TracedChatModel.java) 与 [AgentGraphRunService.java](../../../springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/AgentGraphRunService.java) 对 `baseUrl`、`responseFormat`、`enableThinking`、`thinkingBudget`、`extraBody` 的安全透传；推理模型自动放宽 `maxTokens=4096` 且不强传 `temperature`；HTTP 400 自动剥离可选约束参数重试 1 次。
  - [AiAgentProperties.java](../../../springboot/src/main/java/com/jiakao/ydt/config/AiAgentProperties.java) 与 [application.yml](../../../springboot/src/main/resources/application.yml) 新增 `AI_AGENT_FACT_GROUNDED_INSIGHTS_ENABLED`（Java POJO 默认 `false` 保护黄金集 `v1`，生产默认 `true`）与 `AI_AGENT_ADMIN_REPORT_VERSION`（Java 默认 `v1`，生产默认 `v2`）；设为 `false` 即可原子回退全四角色至旧路径。
- **AC-FG-07（全四角色 L2 管线接入与真实大模型在线冒烟）**：
  - [L2GraphExecutionPipeline.java](../../../springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/L2GraphExecutionPipeline.java) 全四角色接入统一 `invokeFactGroundedAuthor`，并清理旧 `retryFailedSectionsOnce` 非学员图残留章节提示。
  - 新增受控集成测试 [RealModelFactGroundedAcceptanceTest.java](../../../springboot/src/test/java/com/jiakao/ydt/agent/graph/l2/grounded/RealModelFactGroundedAcceptanceTest.java) 并使用真实 DashScope `qwen-plus` 在线实跑通过 **4/4 全角色零降级直出**（总耗时 **54.22 s**，平均约 **13.5 s/角色**，较升级前管理员单次 59.6 s 仍降级实现根本跃升）。

### 2. 全站切页不中断与后台完成弹窗直达（前端架构）
- **AC-BG-01 / AC-BG-03（App 级无中断后台跟踪与重返无缝接管）**：
  - 新增 [useGlobalAgentRunTracker.js](../../../vue/src/features/agent/useGlobalAgentRunTracker.js)（挂载于脱离组件作用域的 `effectScope(true)`，支持 SSE 实时进度/看板预览 + 1s 轮询兜底、有界去重 `notifiedRunIds` 上限 50 与页面刷新 `recoverActiveRun()`）。
  - 升级 [useAgentRunSession.js](../../../vue/src/features/agent/useAgentRunSession.js) 支持 `trackGlobal: true` 协同模式，页面切换/卸载（`stop()`）仅解绑视图订阅而不中断后台任务，切回报告页即时接管进度预览或已完成结果。
- **AC-BG-02（全站完成弹窗、一键直达与侧边栏运行呼吸点）**：
  - 新增 [AgentRunNotificationHost.vue](../../../vue/src/components/ai/AgentRunNotificationHost.vue) 并挂载至 [App.vue](../../../vue/src/App.vue)（覆盖 `/app/*` 及门户首页 `/`），按角色口径弹出右上角非阻塞 `ElNotification`（非管理员屏蔽降级词、管理员诚实标示 `（已降级）`、失败呈 `error`、停留在原报告页自动静默抑制），点击「立即查看」跨布局直达目标页并自动加载高亮对应 `runId`。
  - 升级 [RoleAgentWorkspace.vue](../../../vue/src/components/ai/RoleAgentWorkspace.vue) 与 [DrivingAgentPanel.vue](../../../vue/src/components/DrivingAgentPanel.vue) 启用 `trackGlobal: true`、消费 `pendingOpenRun` / `route.query.runId` 并在历史列表高亮 `:active-run-id`；在 [MainLayout.vue](../../../vue/src/layout/MainLayout.vue) 侧边栏入口增设后台运行呼吸点 `data-testid="agent-bg-running-dot"`。
- **AC-BG-04（跨账号严格隔离与登出即时清理）**：
  - 在 [user.js](../../../vue/src/stores/user.js) `clearAuth()` 与账号切换、`AgentRunNotificationHost.vue` 身份变更及工作台页内身份切换处同步调用 `resetGlobalAgentRunTracker()` 并关闭全部在屏通知，杜绝跨账号串扰。

---

## 二、真实全量门禁验证证据

| 门禁项 | 真实执行命令 | 退出码 | 核心结论 |
| --- | --- | :---: | --- |
| 冻结资产零改动检查 | `git diff main -- vue/package.json springboot/src/main/resources/agent-graphs.yml springboot/src/test/resources/golden/v1 springboot/src/main/java/com/jiakao/ydt/service/OpenAiChatService.java database/migrations` | `0` | 无任何输出（0 diff） |
| 后端全量测试 | `mvn -s ../.tools/maven-settings.xml -B test`（`springboot/`） | `0` | **1,616 tests**（0 Failures / 0 Errors / 16 外部环境门禁跳过），含新增 `FactGroundedAuthorOptionsAndTracedModelTest`(4)、`AdminGovernanceMonitorEngineAndDashboardTest`(3)、`FactCatalogAndPromptFactoryTest`(2)、`InsightSafetyGateAndComposerTest`(4)、`FactGroundedPipelineAllRolesTest`(5) |
| **真实大模型四角色在线冒烟** | `$env:RUN_REAL_MODEL_TESTS='true'; mvn -s ../.tools/maven-settings.xml -B "-Dtest=RealModelFactGroundedAcceptanceTest" test`（`springboot/`） | `0` | **1/1 通过（真实 DashScope `qwen-plus` 覆盖 ADMIN 截图数据形态 + STUDENT v2 + COACH v2 + SCHOOL v2）**：4/4 `STATUS_COMPLETED`、`degraded=false`、全量权威章节与 `[依据：...]` 服务端精确回填核验通过，4 角色串行合计 **54.22 s**（平均 ~13.5 s/角色） |
| 黄金集 `v1`（`-Xmx448m`, `l2`, `c=4`） | `$env:RUN_GOLDEN_EVAL='true'; mvn -s ../.tools/maven-settings.xml -B "-Dtest=GoldenSetEvaluationIT" "-DargLine=-Xmx448m" "-Dgolden.dataset=v1" "-Dgolden.mode=fixture" "-Dgolden.orchestration=l2" "-Dgolden.concurrency=4" test` | `0` | **104/104** 通过（`failedCases=0`、`unauthorizedPassCount=0`、事实一致/章节齐全/空态均 `100.00%`、平均 LLM 调用 `1.0`、堆峰值 `60.39 MB / 12.85%`、`oomObserved=false`、`realModelStatus="未执行"`） |
| 黄金集 `v1`（`-Xmx448m`, `supervisor`, `c=1`） | `$env:RUN_GOLDEN_EVAL='true'; mvn -s ../.tools/maven-settings.xml -B "-Dtest=GoldenSetEvaluationIT" "-DargLine=-Xmx448m" "-Dgolden.dataset=v1" "-Dgolden.mode=fixture" "-Dgolden.orchestration=supervisor" "-Dgolden.concurrency=1" test` | `0` | **104/104** 通过（`failedCases=0`、`unauthorizedPassCount=0`、堆峰值 `115.23 MB / 24.53%`、`oomObserved=false`、`realModelStatus="未执行"`） |
| 后端 JAR 生产打包 | `mvn -s ../.tools/maven-settings.xml -B -DskipTests package`（`springboot/`） | `0` | `target/jiakao-ydt-server-1.0.0.jar` 构建成功（含 16 个 `V*.sql`） |
| 前端全量 Vitest | `npx.cmd vitest run`（`vue/`） | `0` | **90 files / 1,160 tests** 全部通过（0 Failures），含新增 `useGlobalAgentRunTracker.test.js`(4)、`AgentRunNotificationHost.test.js`(3) 与 `MainLayout.test.js` 呼吸点测试 |
| 前端 Vite 生产构建 | `npx.cmd vite build`（`vue/`） | `0` | `4840 modules transformed`，`built in 12.38s` |

---

## 三、一键回退说明

- **运行时一键回退**：将环境变量 `AI_AGENT_FACT_GROUNDED_INSIGHTS_ENABLED=false`（可选同步 `AI_AGENT_ADMIN_REPORT_VERSION=v1`）重启后端，即可原子回退全四角色至既有分段校验作者管线，零数据迁移影响。
- **Git 锚点回退**：`post-all-role-zero-degradation-fixes`（合并前主干锚点）与 `post-fact-grounded-agent-v2`（本次合并后锚点）。
