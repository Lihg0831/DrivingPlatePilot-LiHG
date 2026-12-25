# 全四角色 Fact-ID 锚定轻量写作与后台无中断通知实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 将学员、教练、驾校、管理员四个工作台 Agent 统一升级为「确定性骨架 + Fact-ID 锚定轻量洞察」架构以根治真实大模型下的频繁降级与高延迟，并构建 App 级后台无中断跟踪与切页完成弹窗直达能力。

**Architecture:** 后端新增独立 `com.jiakao.ydt.agent.admin`（管理员 v2 分域监测引擎）与 `com.jiakao.ydt.agent.graph.l2.grounded`（`FactCatalog`、四角色构建器、轻量提示词、`FactGroundedAuthorOptions`、`InsightSafetyGate`、`FactGroundedReportComposer`），由 `L2GraphExecutionPipeline` 在 `fact-grounded-insights-enabled=true` 时统一路由并在关闭时原子回退；前端新增 App 级单例 `useGlobalAgentRunTracker` 与挂在 `App.vue` 的 `AgentRunNotificationHost.vue`，与 `useAgentRunSession`、`RoleAgentWorkspace`、`DrivingAgentPanel` 协同实现全站路由切页不中断与弹窗一键直达报告。

**Tech Stack:** Spring Boot 3.5.16, Spring AI 1.1.2, Spring AI Alibaba 1.1.2.4-security-fix, Java 17, JUnit 5 / AssertJ / Mockito, Vue 3, Pinia, Vue Router, Element Plus (`ElNotification`), Vitest.

**Spec:** `docs/superpowers/specs/2026-12-25-fact-grounded-agent-v2-and-background-notify-design.md`

## Global Constraints

- **零数据库迁移**：严禁改动 `database/migrations` 或 `springboot/src/main/resources/db/migration`，保持 Flyway 16 版本 `V20261223`。
- **冻结资产 0 diff**：严禁修改 `vue/package.json`、`springboot/src/main/resources/agent-graphs.yml`、`springboot/src/test/resources/golden/v1`、`springboot/src/main/java/com/jiakao/ydt/service/OpenAiChatService.java`。
- **安全与隐私红线**：API Key、JWT、SQL、真实表名（`biz_*`/`sys_*`）、完整 Prompt、完整上游响应与真实 PII 严禁进入响应、日志、轨迹或通知弹窗；角色范围严格由服务端 `SecurityUser` 推导。
- **开关默认与回退纪律**：Java POJO 中 `adminReportVersion` 默认 `"v1"`、`factGroundedInsightsEnabled` 默认 `false`（保护 `golden/v1` 与既有单测）；`application.yml` 生产默认 `"v2"` 与 `true`；关闭 `AI_AGENT_FACT_GROUNDED_INSIGHTS_ENABLED=false` 原子回退全四角色至旧路径。
- **降级非空中文**：任何真故障导致的 `DEGRADED` 均必须输出可读非空中文看板与完整章节骨架，绝不空白或 500；管理员端诚实显示真实降级状态与诊断 Span。
- **分支与提交纪律**：在独立分支 `feat/fact-grounded-agent-v2-and-background-notify` 开发，中文提交信息，全量验证通过后 `--no-ff` 合并回 `main` 并打标签 `post-fact-grounded-agent-v2`。
- **本机 Maven 约定**：在 `springboot/` 下执行验证使用 `-s ../.tools/maven-settings.xml`（仅本机命令使用，不写入源码/脚本/CI）。

## Review Focus

1. **推理模型与第三方网关兼容**：`qwen3`（DashScope 兼容模式）或 `deepseek-reasoner` 带着 `<think>...</think>` 或不支持 `response_format`/`extraBody`/`temperature` 返回 HTTP 400 时，必须自动剥离可选参数重试并剥离 `<think>` 后成功解析，绝不因 400 或 `1400` token 上限截断直接降级（已在 Task 1 & Task 5 测试锁定）。
2. **管理员专项任务（`DATA_QUALITY_REVIEW` / `AI_GOVERNANCE_REVIEW`）部分分桶形态**：只含数据质量或 AI 治理聚合行时，不能出现空白 KPI 卡、NaN 比率或空章节（已在 Task 2 & Task 3 测试锁定）。
3. **顶栏 `headline` / `plainActions` 未授权数字与学员题号渗漏**：大模型若在未回填的 `headline`/`plainActions` 中编造数字，或学员端输出 `第 15 题`/`题号 8`，必须静默回退该槽位到服务端确定性文案且 0 降级（已在 Task 4 测试锁定）。
4. **切到门户首页 `/` 后再点弹窗跳转**：用户从工作台跳到 `/`（`MainLayout` 卸载），后台任务仍需完成并弹出通知；点击「立即查看」须跨布局跳回原路径并自动加载展示对应 `runId` 报告，且同 `runId` 绝不重复弹窗（已在 Task 6 & Task 7 测试锁定）。
5. **退出登录或切换账号时的后台监听隔离**：A 用户发起任务后登出切换 B 用户，A 的全局 SSE/轮询与弹窗必须立即销毁，绝不能向 B 弹出 A 的完成通知或覆盖 B 的页面（已在 Task 6 & Task 7 测试锁定）。

---

### Task 1: 配置开关、模型调用参数加固与 `TracedChatModel` 透传

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/config/AiAgentProperties.java`
- Modify: `springboot/src/main/resources/application.yml`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/TracedChatModel.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/AgentGraphRunService.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/grounded/FactGroundedAuthorOptions.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/graph/l2/grounded/FactGroundedAuthorOptionsAndTracedModelTest.java`

**Interfaces:**
- Consumes: `AgentModelProvider`, `DashScopeChatOptions`, `DashScopeResponseFormat`, `OpenAiChatOptions`, `ResponseFormat`, `ResolvedAgentModelConfig`.
- Produces:
  - `AiAgentProperties.Graph`: `getAdminReportVersion()`/`setAdminReportVersion(String)`/`isAdminV2Enabled()`, `isFactGroundedInsightsEnabled()`/`setFactGroundedInsightsEnabled(boolean)`.
  - `TracedChatModel`: overloaded constructor accepting `String baseUrl`, `getBaseUrl()`, `isDashScopeCompatibleEndpoint()`, plus `pinDashScopeOptions`/`pinOpenAiOptions` preserving `responseFormat`, `enableThinking`, `extraBody`.
  - `FactGroundedAuthorOptions`:
    - `static boolean isReasoningModel(String modelName)`
    - `static ChatOptions buildStructuredOptions(AgentModelProvider provider, String modelName, boolean dashScopeCompatibleEndpoint)`
    - `static ChatOptions buildPlainFallbackOptions(AgentModelProvider provider, String modelName)`
    - `static boolean isUnsupportedOptionsBadRequest(Throwable ex)`

- [ ] **Step 1: Write failing unit tests in `FactGroundedAuthorOptionsAndTracedModelTest.java`**
  Cover:
  - `AiAgentProperties.Graph` safe POJO defaults (`adminReportVersion="v1"`, `isAdminV2Enabled()==false`, `isFactGroundedInsightsEnabled()==false`) and setter transitions.
  - `FactGroundedAuthorOptions.buildStructuredOptions` for:
    - `DASHSCOPE_NATIVE` + `qwen-plus` -> `DashScopeResponseFormat.Type.JSON_OBJECT`, `enableThinking=false`, `temperature=0.2`, `maxTokens=1400`.
    - `OPENAI_COMPATIBLE` + `qwen3.8-flash` on `dashscope.aliyuncs.com` -> `ResponseFormat.Type.JSON_OBJECT`, `temperature=0.2`, `maxTokens=1400`, `extraBody` contains `"enable_thinking": false`.
    - `OPENAI_COMPATIBLE` + `deepseek-reasoner` -> `isReasoningModel==true`, `maxTokens >= 4096`, `temperature == null`, no `enable_thinking` extraBody.
  - `TracedChatModel.call` preserves `responseFormat`, `enableThinking`, and `extraBody` through `pinOptions` on both `DASHSCOPE_NATIVE` and `OPENAI_COMPATIBLE`.
  - `isUnsupportedOptionsBadRequest` detects HTTP 400 (`HttpClientErrorException.BadRequest`, `RestClientResponseException` 400, `NonTransientAiException` wrapping 400) and rejects HTTP 401/429/500/timeouts.
- [ ] **Step 2: Run targeted test to confirm RED**
  Run: `mvn -s ../.tools/maven-settings.xml -B "-Dtest=FactGroundedAuthorOptionsAndTracedModelTest" test` (in `springboot/`). Expected: FAIL (missing class/methods).
- [ ] **Step 3: Implement Task 1 changes across `AiAgentProperties`, `application.yml`, `TracedChatModel`, `AgentGraphRunService`, `FactGroundedAuthorOptions`**
  - Keep all existing `TracedChatModel` constructors delegating with `baseUrl = null`.
  - Copy `responseFormat`, `enableThinking`, `thinkingBudget`, and `extraBody` in `pinDashScopeOptions` / `pinOpenAiOptions` safely without mutating caller options.
  - Pass `modelSnapshot.baseUrl()` in `AgentGraphRunService.resolveRunModel`.
- [ ] **Step 4: Run targeted test to verify GREEN**
  Run: `mvn -s ../.tools/maven-settings.xml -B "-Dtest=FactGroundedAuthorOptionsAndTracedModelTest,TracedChatModelTest" test`. Expected: PASS.
- [ ] **Step 5: Commit Task 1**
  Message: `feat(agent): 新增 Fact-Grounded 开关与双协议 JSON Mode 及推理模型参数透传`

---

### Task 2: 管理员 v2 分域监测引擎与自适应看板

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/admin/AdminGovernanceReport.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/admin/AdminGovernanceMonitorEngine.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/dashboard/BusinessDashboardAssembler.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/admin/AdminGovernanceMonitorEngineAndDashboardTest.java`

**Interfaces:**
- Consumes: `RoleAgentAnalysisType`, `RoleAgentFactBundle`, `RoleAgentFactRows.AggregateRow`, `AggregateLabelCatalog`, `BusinessDashboardView`.
- Produces:
  - `AdminGovernanceReport`:
    - `RoleAgentAnalysisType analysisType()`
    - `int periodDays()`, `LocalDateTime dataAsOf()`, `int rawAggregateCount()`
    - `List<DerivedMetric> derivedMetrics()` (e.g. `appointment_total`, `appointment_cancel_rate`, `exam_total`, `user_total`, `training_total` — derived ONLY when source buckets exist; `BigDecimal HALF_UP` max 2 decimals)
    - `List<AdminFinding> findings()` (`HIGH > MEDIUM > LOW`, each with `code`, `domain`, `title`, `metricText`, `severity`, `reason`, `recommendedAction`)
    - `int highCount()`, `int mediumCount()`, `int lowCount()`
    - `Integer staleThresholdDays()`
  - `AdminGovernanceMonitorEngine.evaluate(RoleAgentAnalysisType analysisType, RoleAgentFactBundle bundle, int periodDays) -> AdminGovernanceReport`
  - `BusinessDashboardAssembler.assembleAdminV2(RoleAgentAnalysisType analysisType, RoleAgentFactBundle facts, AdminGovernanceReport report, String verifiedHeadline, List<String> verifiedPlainActions) -> BusinessDashboardView`

- [ ] **Step 1: Write failing tests in `AdminGovernanceMonitorEngineAndDashboardTest.java`**
  Cover:
  - `PLATFORM_PULSE` with realistic screenshot data (`enrollment_total=80`, `school_count=8`, `ai_request_total=31`, `ai_failure_total=0`, `appointment_status={BOOKED:6, CANCELLED:40, COMPLETED:152}`, `stale_enrollment={APPROVED:9, PENDING:2}`, `stale_threshold_days=90`): derives `appointment_total=198`, `appointment_cancel_rate=20.2%`, distinguishes `报名待处理（21条）` vs `长期未更新报名·待处理（2条）`, flags stale enrollments as `HIGH` and pending enrollments as `MEDIUM`, does NOT mutate `RoleAgentFactBundle`.
  - `DATA_QUALITY_REVIEW` (only `student_without_school`, `student_without_coach`, `stale_enrollment`, `stale_threshold_days`): derives zero platform-only totals, `assembleAdminV2` produces non-empty data-quality KPI cards & charts without blank/NaN items.
  - `AI_GOVERNANCE_REVIEW` (only `ai_request_status`, `ai_degraded`, `rag_index_status`, `ai_request_total`, `ai_failure_total`, `ai_degraded_total`, `ai_failure_rate`, `ai_degraded_rate`): `assembleAdminV2` produces AI-governance KPI cards, charts & highlights cleanly.
- [ ] **Step 2: Run targeted test to confirm RED**
  Run: `mvn -s ../.tools/maven-settings.xml -B "-Dtest=AdminGovernanceMonitorEngineAndDashboardTest" test`. Expected: FAIL.
- [ ] **Step 3: Implement `AdminGovernanceReport`, `AdminGovernanceMonitorEngine`, and `BusinessDashboardAssembler.assembleAdminV2`**
- [ ] **Step 4: Run targeted test to verify GREEN**
  Run: `mvn -s ../.tools/maven-settings.xml -B "-Dtest=AdminGovernanceMonitorEngineAndDashboardTest,BusinessDashboardAssemblerTest" test`. Expected: PASS.
- [ ] **Step 5: Commit Task 2**
  Message: `feat(admin-agent): 新增管理员 v2 分域监测引擎与自适应经营看板装配`

---

### Task 3: 统一事实目录（`FactCatalog`）、四角色构建器与轻量提示词

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/grounded/FactEntry.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/grounded/FactCatalog.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/grounded/FactCatalogBuilders.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/grounded/FactGroundedPromptFactory.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/graph/l2/grounded/FactCatalogAndPromptFactoryTest.java`

**Interfaces:**
- Consumes: `AdminGovernanceReport`, `DeterministicFactSnapshot.StudentFactsSnapshot`, `StudentDiagnosticSummary`, `StudentPlanBudget`, `StudentPreferences`, `CoachStudentDetailFacts.Snapshot`, `CoachStudentMonitorEngine.MonitorReport`, `SchoolCoachQualityFacts.Snapshot`, `SchoolCoachMonitorEngine.MonitorReport`, `ConditionalKnowledgeSearchNode.Result`, `StablePrefixPromptBuilder`.
- Produces:
  - `FactEntry(String factId, String domain, String subjectName, String label, String metricText, String severity, String hint)`
  - `FactCatalog` (max 24 entries, `HIGH` entries prioritized and never dropped before non-HIGH, `Map<String, FactEntry> byId()`, `Set<String> knownEntityNames()`, `Set<String> allowedNumbers()`, `String promptBlock()`)
  - `FactCatalogBuilders`:
    - `forAdmin(RoleAgentAnalysisType, RoleAgentFactBundle, AdminGovernanceReport, String focus)`
    - `forStudent(int subject, DeterministicFactSnapshot.StudentFactsSnapshot, StudentDiagnosticSummary, StudentPlanBudget, StudentPreferences, String sanitizedGoal, ConditionalKnowledgeSearchNode.Result rag)`
    - `forCoach(RoleAgentAnalysisType, CoachStudentDetailFacts.Snapshot, CoachStudentMonitorEngine.MonitorReport, String focus, ConditionalKnowledgeSearchNode.Result rag)`
    - `forSchool(RoleAgentAnalysisType, SchoolCoachQualityFacts.Snapshot, SchoolCoachMonitorEngine.MonitorReport, String focus)`
  - `FactGroundedPromptFactory`:
    - `buildPrompt(FactCatalog catalog, String userFocusOrGoal, String scopeNote, List<String> ragSnippets, String styleHint)` -> `StablePrefixPromptBuilder.StablePrefixPrompt`

- [ ] **Step 1: Write failing tests in `FactCatalogAndPromptFactoryTest.java`**
  Cover:
  - All 4 builders produce compact Chinese `F1..Fn` `promptBlock` with zero raw English DB table names (`biz_*`/`sys_*`), zero `Map.toString()` `{displayLabel=...}` dumps, and `<= 24` entries preserving all `HIGH` severity items even when >30 candidate rows exist.
  - `Admin` catalog covers all 3 analysis types (`PLATFORM_PULSE`, `DATA_QUALITY_REVIEW`, `AI_GOVERNANCE_REVIEW`) and exposes derived totals in `allowedNumbers`.
  - `FactGroundedPromptFactory.buildPrompt` produces deterministic `prefixHash` across requests of the same role, includes compact `FactGroundedInsightPayload` JSON schema, and does NOT duplicate writing contract text or mention legacy `## 治理结论` free-writing rules.
- [ ] **Step 2: Run targeted test to confirm RED**
  Run: `mvn -s ../.tools/maven-settings.xml -B "-Dtest=FactCatalogAndPromptFactoryTest" test`. Expected: FAIL.
- [ ] **Step 3: Implement `FactEntry`, `FactCatalog`, `FactCatalogBuilders`, `FactGroundedPromptFactory`**
- [ ] **Step 4: Run targeted test to verify GREEN**
  Run: `mvn -s ../.tools/maven-settings.xml -B "-Dtest=FactCatalogAndPromptFactoryTest" test`. Expected: PASS.
- [ ] **Step 5: Commit Task 3**
  Message: `feat(agent): 新增全四角色统一 FactCatalog 事实目录与轻量洞察提示词工厂`

---

### Task 4: 分层安全门禁（`InsightSafetyGate`）与四角色确定性骨架回填渲染器（`FactGroundedReportComposer`）

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/grounded/FactGroundedInsightPayload.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/grounded/InsightSafetyGate.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/grounded/FactGroundedReportComposer.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/graph/l2/grounded/InsightSafetyGateAndComposerTest.java`

**Interfaces:**
- Consumes: `FactCatalog`, `FactEntry`, `RoleAgentSensitiveDataPolicy`, `WriteOperationImperativeRule`, `UnknownNameCandidateRule`, `StructuredAuthorContract`.
- Produces:
  - `FactGroundedInsightPayload(String headline, String focusAnswer, List<InsightItem> insights, List<String> plainActions)` + `InsightItem(List<String> factIds, String title, String analysis, String action)`
  - `InsightSafetyGate.parseAndSanitize(String rawOutput, FactCatalog catalog) -> SanitizedInsights`
    - `SanitizedInsights`: `boolean parsedOk`, `String parseError`, `String headline`, `String focusAnswer`, `List<VerifiedInsight> insights`, `List<String> plainActions`, `int repairedItemsCount`, `int droppedFactIdsCount`, `boolean hasUsableContent()`
  - `FactGroundedReportComposer`:
    - `composeAdmin(RoleAgentAnalysisType, RoleAgentFactBundle, AdminGovernanceReport, FactCatalog, SanitizedInsights)`
    - `composeStudentV2(int subject, DeterministicFactSnapshot.StudentFactsSnapshot, StudentDiagnosticSummary, StudentPlanBudget, StudentPreferences, String sanitizedGoal, FactCatalog, SanitizedInsights)`
    - `composeCoachV2(CoachStudentDetailFacts.Snapshot, CoachStudentMonitorEngine.MonitorReport, FactCatalog, SanitizedInsights)`
    - `composeSchoolV2(SchoolCoachQualityFacts.Snapshot, SchoolCoachMonitorEngine.MonitorReport, FactCatalog, SanitizedInsights)`

- [ ] **Step 1: Write failing tests in `InsightSafetyGateAndComposerTest.java`**
  Cover:
  - `<think>...</think>` + fenced JSON + trailing commas parsed cleanly into `SanitizedInsights`.
  - Zero false rejection: `insights[].analysis` containing natural math (`合计 198 条`), periods (`48 小时内`, `每 3 天`), count phrases (`3 类核心问题`), or zero-state prose (`AI 失败为 0 条`) passes cleanly.
  - Hard safety enforcement:
    - PII/SQL/secret leak (`13812345678`, `sk-xxx`, `SELECT * FROM sys_user`) drops offending item;
    - AI self-execution write claim (`我已为您删除滞留报名`, `系统已自动审批`) drops offending item;
    - Fabricated person name (`学员王五`, `教练赵六` not in `catalog.knownEntityNames()`) drops offending item while allowing legitimate business compounds (`学员诊断`, `教练团队`);
    - Student specific question number (`第 15 题`, `题号 8`) drops offending item / clears banner slot;
    - Invalid `factId` (`F99`) is stripped while valid `F1`/`F2` stay and `droppedFactIdsCount` increments;
    - Unverified number in `headline` or `plainActions` silently clears ONLY that banner/action slot (`repairedItemsCount++`), leaving `hasUsableContent() == true` and NEVER causing failure.
  - `FactGroundedReportComposer` for all 4 roles outputs exact canonical `##` headings matching `StructuredAuthorContract` (Admin 6, Student v2 6, Coach v2 4, School v2 4), backfills `[依据：...]` server metrics verbatim, and ends with Chinese sentence punctuation.
- [ ] **Step 2: Run targeted test to confirm RED**
  Run: `mvn -s ../.tools/maven-settings.xml -B "-Dtest=InsightSafetyGateAndComposerTest" test`. Expected: FAIL.
- [ ] **Step 3: Implement `FactGroundedInsightPayload`, `InsightSafetyGate`, and `FactGroundedReportComposer`**
- [ ] **Step 4: Run targeted test to verify GREEN**
  Run: `mvn -s ../.tools/maven-settings.xml -B "-Dtest=InsightSafetyGateAndComposerTest" test`. Expected: PASS.
- [ ] **Step 5: Commit Task 4**
  Message: `feat(agent): 新增分层安全门禁 InsightSafetyGate 与全四角色确定性骨架回填渲染器`

---

### Task 5: L2 管线接入全四角色 Fact-Grounded 作者引擎与真实模型冒烟测试

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/L2GraphExecutionPipeline.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/graph/l2/grounded/FactGroundedPipelineAllRolesTest.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/graph/l2/grounded/RealModelFactGroundedAcceptanceTest.java`

**Interfaces:**
- Consumes: `FactGroundedAuthorOptions`, `AdminGovernanceMonitorEngine`, `FactCatalogBuilders`, `FactGroundedPromptFactory`, `InsightSafetyGate`, `FactGroundedReportComposer`, `BusinessDashboardAssembler.assembleAdminV2`.
- Produces:
  - Unified L2 routing in `L2GraphExecutionPipeline`:
    - `executeStudentV2`, `executeCoachV2`, `executeSchoolV2`, and new `executeAdminV2` execute the Fact-Grounded author engine when `properties.getGraph().isFactGroundedInsightsEnabled()` (and for Admin, also `isAdminV2Enabled()`).
    - When `factGroundedInsightsEnabled == false`, all 4 roles atomically roll back to existing legacy v2/v1 pipelines without altering `golden/v1` behavior.
    - Also cleans up legacy `retryFailedSectionsOnce` so non-student graphs do not receive hardcoded `diagnosis_overview`/`weakness_breakdown` hints.

- [ ] **Step 1: Write failing integration tests in `FactGroundedPipelineAllRolesTest.java`**
  Cover:
  - All 4 roles (`ADMIN PLATFORM_PULSE/DATA_QUALITY_REVIEW/AI_GOVERNANCE_REVIEW`, `STUDENT v2`, `COACH v2`, `SCHOOL v2`) succeed in **1 LLM call** (`degraded == false`, `STATUS_COMPLETED`) when LLM returns compact `FactGroundedInsightPayload` JSON containing natural summaries, periods, and `<think>` tags.
  - HTTP 400 unsupported-option error on first call automatically retries once without optional constraints and completes with `degraded == false`.
  - Partial safety repair (1 unsafe insight dropped + 1 invalid `factId` stripped, 2 valid insights kept) completes as `STATUS_COMPLETED` (`degraded == false`) and records `repaired_items=` & `dropped_fact_ids=` in verify span summary.
  - Catastrophic failure (provider timeout on both attempts, OR 0 valid insights after retry) degrades cleanly (`STATUS_DEGRADED`, `degraded == true`) with non-empty deterministic Chinese report & dashboard.
  - Atomic rollback (`factGroundedInsightsEnabled=false`) routes all 4 roles back to legacy path cleanly.
- [ ] **Step 2: Run targeted test to confirm RED**
  Run: `mvn -s ../.tools/maven-settings.xml -B "-Dtest=FactGroundedPipelineAllRolesTest" test`. Expected: FAIL.
- [ ] **Step 3: Wire Fact-Grounded author engine into `L2GraphExecutionPipeline.java` and add `RealModelFactGroundedAcceptanceTest.java`**
  - `RealModelFactGroundedAcceptanceTest`: gated by `@EnabledIfEnvironmentVariable(named = "RUN_REAL_MODEL_TESTS", matches = "true")` and `DASHSCOPE_API_KEY`, covering all 4 roles with realistic DB-shaped inputs (including screenshot's admin shape).
- [ ] **Step 4: Run targeted & related backend tests to verify GREEN**
  Run: `mvn -s ../.tools/maven-settings.xml -B "-Dtest=FactGrounded*,AdminGovernance*,AllRoleZeroDegradationArchitectureTest,L2GraphExecutionPipelineTest,ZeroDegradation*" test`. Expected: PASS.
- [ ] **Step 5: Commit Task 5**
  Message: `feat(agent): 全四角色 L2 管线接入 Fact-ID 锚定轻量作者引擎并补齐真实模型冒烟用例`

---

### Task 6: 前端 App 级全局后台任务跟踪器（`useGlobalAgentRunTracker`）与 `useAgentRunSession` 协同

**Files:**
- Create: `vue/src/features/agent/useGlobalAgentRunTracker.js`
- Modify: `vue/src/features/agent/useAgentRunSession.js`
- Modify: `vue/src/stores/user.js`
- Test: `vue/src/features/agent/useGlobalAgentRunTracker.test.js`

**Interfaces:**
- Consumes: `aiAgentRun`, `aiRecentAgentRun`, `streamAgentRunEvents` (`@/api/ai`), `useAgentRunEvents`, `useUserStore` (`@/stores/user`), `DETAIL_RUN_KEYS`.
- Produces (`useGlobalAgentRunTracker.js`):
  - `useGlobalAgentRunTracker()` returning reactive readonly refs & actions:
    - `activeRun` (`{ runId, agentType, roleCode, title, originPath, status, progressLabel, progressEvents, dashboardPreview, result, error, completedDetail } | null`)
    - `hasRunningTask` (computed boolean)
    - `runningAgentType` (computed string)
    - `latestNotification` (readonly ref emitted once per terminal `runId`, deduplicated by bounded `notifiedRunIds` Set max 50)
    - `trackRun({ runId, agentType, roleCode, title, originPath, identityKey })`
    - `recoverActiveRun(identityKey, roleCode)`
    - `requestOpenRun(runId, detail, agentType)` / `consumePendingOpenRun(agentType)`
    - `acknowledgeNotification(runId)`
    - `syncSessionState(agentType, identityKey)`
    - `resetGlobalAgentRunTracker()` (also called from `userStore.clearAuth()`).
  - `useAgentRunSession(options)`:
    - Opt-in `options.trackGlobal` (`boolean`, default `false` so all existing isolated unit tests remain untouched) + optional `options.title` / `options.originPath` / `options.identityKey` / `options.roleCode` getters.
    - When `trackGlobal === true`: `submitAsync` hands `runId` to `globalTracker.trackRun(...)`; `stop()` detaches view listeners WITHOUT stopping global tracking; `syncFromGlobal()` / `restore()` adopts active or newly-finished global run immediately.

- [ ] **Step 1: Write failing Vitest unit tests in `vue/src/features/agent/useGlobalAgentRunTracker.test.js`**
  Cover:
  - Submitting via `useAgentRunSession({ trackGlobal: true, ... })` registers active run on global tracker; calling `session.stop()` (simulating leaving page / unmount) does NOT cancel global polling/SSE and continues to terminal `SUCCEEDED`.
  - Terminal transition emits `latestNotification` exactly once per `runId` (dedup prevents repeat notifications).
  - Re-mounting a fresh `useAgentRunSession({ trackGlobal: true, ... })` while task is still running immediately mirrors `isActive=true`, `progressLabel`, and `dashboardPreview`; re-mounting after completion adopts the completed result cleanly.
  - `resetGlobalAgentRunTracker()` / `userStore.clearAuth()` immediately stops SSE/polling, clears `activeRun`, `pendingOpenRun`, and `latestNotification` (cross-account isolation).
  - `recoverActiveRun()` picks up an existing backend `RUNNING` run for the logged-in role and tracks it to completion.
- [ ] **Step 2: Run targeted Vitest to confirm RED**
  Run: `npx.cmd vitest run src/features/agent/useGlobalAgentRunTracker.test.js` (in `vue/`). Expected: FAIL.
- [ ] **Step 3: Implement `useGlobalAgentRunTracker.js`, update `useAgentRunSession.js` and `stores/user.js`**
- [ ] **Step 4: Run targeted & existing agent session tests to verify GREEN**
  Run: `npx.cmd vitest run src/features/agent/useGlobalAgentRunTracker.test.js src/features/agent/useAgentRunSession.test.js src/stores/user.test.js`. Expected: PASS.
- [ ] **Step 5: Commit Task 6**
  Message: `feat(web): 新增 App 级全局后台任务跟踪器并打通 useAgentRunSession 无中断接管`

---

### Task 7: 全局完成弹窗宿主（`AgentRunNotificationHost.vue`）、目标页直达与侧边栏脉冲提示

**Files:**
- Create: `vue/src/components/ai/AgentRunNotificationHost.vue`
- Modify: `vue/src/App.vue`
- Modify: `vue/src/components/ai/RoleAgentWorkspace.vue`
- Modify: `vue/src/components/DrivingAgentPanel.vue`
- Modify: `vue/src/layout/MainLayout.vue`
- Test: `vue/src/components/ai/AgentRunNotificationHost.test.js`

**Interfaces:**
- Consumes: `useGlobalAgentRunTracker`, `ElNotification`, `useRoute`, `useRouter`, `useUserStore`, `aiAgentRun`.
- Produces:
  - `AgentRunNotificationHost.vue` mounted in `App.vue`: watches `latestNotification` + `userStore` identity; suppresses notification when `normalizePath(route.path) === normalizePath(run.originPath)`; displays `ElNotification` (`type: success | warning | error`, top-right, `duration: 8000`, clickable「立即查看」/「前往查看」button); closes active notifications on logout/account switch.
  - `RoleAgentWorkspace.vue` & `DrivingAgentPanel.vue`: enable `trackGlobal: true`, pass title & originPath (`/app/intelligent-assistant` vs `/app/my-driving`), consume pending open run & `route.query.runId` on mount/activate/route-change, highlight `:active-run-id` in `AgentRunHistory`, and clear one-shot `runId` query via `router.replace`.
  - `MainLayout.vue`: displays subtle `data-testid="agent-bg-running-dot"` pulse indicator on `/app/intelligent-assistant` or `/app/my-driving` menu item while `hasRunningTask` is active for that role's entry.

- [ ] **Step 1: Write failing Vitest tests in `vue/src/components/ai/AgentRunNotificationHost.test.js`**
  Cover:
  - Task completes while user is on `/app/schools` or `/` (HomePage) -> fires `ElNotification` with title, summary, and clickable「立即查看」button; clicking button calls `requestOpenRun` + `router.push({ path: originPath, query: { runId } })`.
  - Non-admin (`STUDENT`/`COACH`/`SCHOOL`) `DEGRADED` run shows `type: 'success'` without mentioning「降级」; `ADMIN` `DEGRADED` run shows `type: 'warning'` with「已降级」; `FAILED` shows `type: 'error'`.
  - Task completes while user is ALREADY on `originPath` -> suppresses `ElNotification` (0 calls).
  - Account switch / logout closes active notification handles and resets tracker.
- [ ] **Step 2: Run targeted Vitest to confirm RED**
  Run: `npx.cmd vitest run src/components/ai/AgentRunNotificationHost.test.js`. Expected: FAIL.
- [ ] **Step 3: Implement `AgentRunNotificationHost.vue`, wire `App.vue`, `RoleAgentWorkspace.vue`, `DrivingAgentPanel.vue`, `MainLayout.vue`**
- [ ] **Step 4: Run targeted & related component tests to verify GREEN**
  Run: `npx.cmd vitest run src/components/ai/AgentRunNotificationHost.test.js src/components/ai/RoleAgentWorkspace.test.js src/components/DrivingAgentPanel.test.js src/layout/MainLayout.test.js`. Expected: PASS.
- [ ] **Step 5: Commit Task 7**
  Message: `feat(web): 新增全站报告完成弹窗提示、点击直达目标报告与后台运行状态指示`

---

### Task 8: 全量回归验证、验收证据落盘、交接刷新与主干合并推送

**Files:**
- Create: `docs/superpowers/evidence/2026-12-25-fact-grounded-agent-v2-and-background-notify-verification.md`
- Modify: `AGENTS.md`
- Modify: `CODEBUDDY.md`

- [ ] **Step 1: 冻结资产 0 diff 核验**
  Run: `git diff main -- vue/package.json springboot/src/main/resources/agent-graphs.yml springboot/src/test/resources/golden/v1 springboot/src/main/java/com/jiakao/ydt/service/OpenAiChatService.java`
  Expected: empty output, exit code 0.
- [ ] **Step 2: 后端全量单测、`-Xmx448m` 冻结黄金集 `v1`（`l2 c=4` & `supervisor c=1`）与生产 JAR 打包**
  Run in `springboot/`:
  - `mvn -s ../.tools/maven-settings.xml -B test`
  - `RUN_GOLDEN_EVAL=true mvn -s ../.tools/maven-settings.xml -B -Pgolden-eval test -Dtest=GoldenSetEvaluationIT -Dgolden.dataset=v1 -Dgolden.mode=fixture -Dgolden.orchestration=l2 -Dgolden.concurrency=4`
  - `RUN_GOLDEN_EVAL=true mvn -s ../.tools/maven-settings.xml -B -Pgolden-eval test -Dtest=GoldenSetEvaluationIT -Dgolden.dataset=v1 -Dgolden.mode=fixture -Dgolden.orchestration=supervisor -Dgolden.concurrency=1`
  - `mvn -s ../.tools/maven-settings.xml -B -DskipTests package`
  - 若环境具备 `DASHSCOPE_API_KEY`，额外实跑 `RealModelFactGroundedAcceptanceTest`；否则诚实记录 `"未执行"`。
- [ ] **Step 3: 前端全量 Vitest 与 Vite 生产构建**
  Run in `vue/`:
  - `npx.cmd vitest run`
  - `npx.cmd vite build`
- [ ] **Step 4: 落盘验收证据文档并同步更新 `AGENTS.md` 与 `CODEBUDDY.md`**
- [ ] **Step 5: 提交、切回 `main`、`--no-ff` 合并、打回滚标签 `post-fact-grounded-agent-v2` 并推送 `origin`**
