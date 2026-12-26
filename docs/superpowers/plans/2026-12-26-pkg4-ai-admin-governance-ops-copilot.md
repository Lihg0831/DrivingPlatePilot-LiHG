# 包 4：平台反馈智能分诊、题库 AI 质检与经营简报实施计划

> 严格依据已终审通过的设计规格：[2026-12-26-pkg4-ai-admin-governance-ops-copilot-design.md](../specs/2026-12-26-pkg4-ai-admin-governance-ops-copilot-design.md)（v1.1）。
> **特性分支**：`feat/ai-admin-governance-ops-copilot`（基于已合并包 4 规格的 `main` 切出）
> **数据库迁移**：新增 `V20261228__feedback_ai_triage_metadata.sql` + `R20261228__feedback_ai_triage_metadata.sql`（Flyway 全链扩至 19 份）
> **依赖变更**：前后端均零新增依赖；全部锁定资产 0 diff

---

## 任务拆分与并行所有权

### 后端与迁移线（独占 `database/migrations/V20261228*`、`database/migrations/R20261228*` 与 `springboot/**`，`pkg4-backend-dev`）

- **Task 1：加性迁移 `V20261228` / `R20261228`、配置与限流**
  - 新增 `database/migrations/V20261228__feedback_ai_triage_metadata.sql`（`biz_platform_feedback` 追加 6 个可空 `ai_*` 列 + `idx_fb_ai_cluster` 索引）与配对回滚脚本 `R20261228__feedback_ai_triage_metadata.sql`（零改动 `database/jiakao_yidiantong.sql`）。
  - 更新 `FlywayMySqlIntegrationTest.java`：全链断言 `>= 19` / `"20261228"`，模拟增量升至 `V20261229__simulated_followup.sql`（`baselineVersion("20261228")`），新增 `v20261228ForwardRollbackAndReapplyDrillOnIsolatedDatabase()`；新增 `FeedbackAiMigrationContractTest`。
  - `application.yml`、`AiRateLimitProperties`、`AiRequestGuard`：追加 `ai.feedback-copilot.*`、`ai.question-copilot.*`、`ai.ops-brief.*` 与 `checkFeedbackCopilot`/`checkQuestionCopilot`/`checkOpsBrief`（补充 `AiRequestGuardTest`）。

- **Task 2：`#9` 平台反馈智能分诊、闭集聚类与官方回复草稿（`com.jiakao.ydt.feedback` 增量 + 新包 `com.jiakao.ydt.feedbackai`）**
  - `BizPlatformFeedback`：追加 6 个可空字段并全部标注 `@TableField(updateStrategy = FieldStrategy.NEVER)`（彻底阻断 `PlatformFeedbackService.updateById(fb)` 覆写分诊列）。
  - `com.jiakao.ydt.feedback.dto.FeedbackAiTriageVO`（放 `feedback.dto` 零循环依赖）；`FeedbackSummaryVO` & `FeedbackDetailVO` 追加 `FeedbackAiTriageVO aiTriage` 并保留原 18 参重载构造器。
  - `PlatformFeedbackController.listAdmin` 加可选 `@RequestParam(required = false) String clusterKey`；`PlatformFeedbackService` 保留原 9 参构造器与 7 参 `listAdminInbox` 重载，以 `@Autowired(required = false) ApplicationEventPublisher` 在 `submit()` 发布 `PlatformFeedbackSubmittedEvent`，`toDetailVO(..., boolean adminView)` 严控仅管理员装配 `aiTriage`（列表一次批量查同簇计数防 N+1，提交人恒为 `null`）。
  - `com.jiakao.ydt.feedbackai`：`FeedbackCopilotProperties`（超时钳制 `[1000,10000]ms`）、`FeedbackClusterCatalog`（闭集规范聚类词表）、`FeedbackClusterVO`/`FeedbackTriageRequest`/`FeedbackReplyDraftRequest`/`FeedbackReplyDraftVO`、`FeedbackSubmittedEvent`、`FeedbackAiTriageService`（确定性词典分诊 + `LambdaUpdateWrapper` 条件写库 + 乐观条件异步 LLM 精炼单飞防覆写 + 懒补算历史单聚类 + 20s 原子冷却 + 脱敏官方回复草稿融合 `DocumentRagSnippetLookup`）、`FeedbackTriageEventListener`（`AFTER_COMMIT` 整体 `try/catch` 绝不冒泡）、`FeedbackAiController`（`@RequestMapping("/ai/feedback")`，全线 `@PreAuthorize("hasRole('ADMIN')")`）。
  - 单测：`FeedbackAiMigrationContractTest`、`FeedbackAiTriageServiceTest`、`FeedbackAiControllerTest`、`PlatformFeedbackServiceTest` 增量验证非管理员隔离与 `clusterKey` 筛选。

- **Task 3：`#10A` 题库 AI 编题质检助手与一键体检（新包 `com.jiakao.ydt.questionai`，`QuestionController`/`QuestionQueryService`/`QuestionSimilarityService` 0 改动）**
  - `QuestionCopilotProperties`（超时钳制 `[1000,10000]ms`、`batchItemTimeoutMs=6000`、`batchTotalBudgetMs=25000`、`batchMaxSize=10`、`auditMaxScan=2000`）。
  - DTO：`QuestionSnapshotVO`（含完整权威字段 `id/subject/qType/title/optionA..D/answer/analysis/chapter/imageUrl/hasFormatAnomaly`）、`QuestionAssistRequest`/`QuestionAssistVO`（含 `AnswerAuditVO`/`DuplicateCandidateVO`）、`QuestionAuditRequest`/`QuestionAuditVO`（含 `MissingAnalysisItem`/`DirtyChapterItem`/`FormatAnomalyItem`/`DuplicatePairVO`）、`BatchAnalysisDraftRequest`/`QuestionAnalysisDraftVO`（携带完整 `QuestionSnapshotVO` 防 `PUT` 清空选项）。
  - `QuestionTextDuplicateScorer`：归一化精确匹配 `1.0` + CJK/数字/字母 Bigram Jaccard（保留 `120km/h`/`6分`/`30米` 特征）+ `/audit` 倒排索引查重（按 `subject` 分区、跳过停用词及 `DF > 60`、硬限 50,000 对 / 1500ms、0 外部网络 I/O）。
  - `QuestionAiService`：
    - `getQuestionSnapshot(id)`（只读查全量 `BizQuestion`，不存在 404）；
    - `assist(req)`（`title <= 2000`；哨兵 ID `-1L` 调 `QuestionSimilarityService.findSimilar` 仅采向量高分 `>= max(0.80, minScore)` + `QuestionTextDuplicateScorer` `>= 0.60` 合并去重；`ChapterNameNormalizer` 章节推荐 `<= 64` 字；`DocumentRagSnippetLookup` + `ADMIN` 模型 → `HomeChatModelResolver` → 确定性兜底产出解析与答案反向核验）；
    - `audit(req)`（SQL `selectPage(new Page<>(1, auditMaxScan, false), ...)` 硬限 2000 题，严禁调 `listBySubject(null)`；产出健康分与 4 维问题）；
    - `batchAnalysisDrafts(req)`（强限 `1..10` 题；固定传 `batchItemTimeoutMs=6000ms` 调 `AgentModelClientCache.getOrCreate` 绝不传动态剩余时间污染缓存，剩余预算不足自动走确定性解析，纯读不写库）。
  - `QuestionAiController`（`@RequestMapping("/ai/questions")`，全线 `@PreAuthorize("hasRole('ADMIN')")`：`GET /{id}`、`POST /assist`、`POST /audit`、`POST /batch-analysis-drafts`）。
  - 单测：`QuestionTextDuplicateScorerTest`、`QuestionAiServiceTest`、`QuestionAiControllerTest`。

- **Task 4：`#10B` Fact-ID 锚定周/月经营简报（新包 `com.jiakao.ydt.opsbrief`，`ReportController` 0 改动）**
  - `ReviewInsightService`：加性新增纯只读 `getPlatformInsightReadOnly()`（0 写库、0 LLM、零破坏既有测试）。
  - `OpsBriefProperties`（超时钳制 `[1000,10000]ms`、`cacheTtlSeconds=300`、`maxCacheEntries=100`、`refreshCooldownSeconds=30`）、`OpsBriefRequest`/`OpsBriefVO`（含 `BriefFactItem`/`BriefPointVO`/`BriefActionVO`/`BriefReviewTagsVO`）。
  - `OpsBriefFactCollector`：统一自然日左闭右开两周期窗口汇总 `F1`–`F9`（`F4` 按非空 `createTime`；`F5` `SCHOOL` 范围经 `sys_student` 投影分批 `IN` 且跳过 `biz_mock_exam.detail_json`；`F6` 复用 `ReviewTrendService.buildScopedTrend` + `getPublicBatch`/`getPlatformInsightReadOnly`；`F7`–`F9` 仅 `ADMIN`）。
  - `OpsBriefService`：服务端强定 `SCHOOL`/`ADMIN` 范围、`focus` 码点 `<= 120` 先脱敏、`AgentModelResolver(role)` → `HomeChatModelResolver` → 确定性简报引擎、Fact-ID 白名单校验 + `NarrativeVerifier.factGroundedSafetyViolation` 硬红线清洗 + 权威 Markdown 装配 + 5 分钟指纹 LRU 缓存 + 30s 原子冷却。
  - `OpsBriefController`（`@RequestMapping("/ai/reports")`，`POST /brief`，`@PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")`）。
  - 单测：`OpsBriefFactCollectorTest`、`OpsBriefServiceTest`、`OpsBriefControllerTest`。

### 前端线（独占 `vue/**`，`pkg4-frontend-dev`）

- **Task 5：扩展独立 API 层与全局打印 CSS**
  - `vue/src/api/copilot.js`（+ `copilot.test.js`）：追加 `feedbackAiClusters`、`feedbackAiTriage`、`feedbackAiReplyDraft`、`questionAiDetail`、`questionAiAssist`、`questionAiAudit`、`questionAiBatchAnalysisDrafts`、`opsBriefGenerate`。
  - `vue/src/api/feedback.js`：保持现有签名（`feedbackListAdmin(params)` 已直接透传 `params`，支持 `clusterKey` 零改动）。
  - `vue/src/assets/css/tailwind.css`：新增全局非 scoped `@media print` 规则（仅 `body.ydt-printing-ops-brief` 生效：隐藏 `#app, [data-ws-portal], .el-message`，白底黑字全宽打印 `.ops-brief-print-sheet`，`@page { margin: 14mm; }` + `break-inside: avoid`，满足 `MainLayout.vue` 0 diff 与 `tokens.test.js` 零违规）。

- **Task 6：`#9` 平台反馈智能分诊前端集成**
  - 新建 `vue/src/components/chat/FeedbackAiTriagePanel.vue`（+ `.test.js`）：管理员专属分诊卡（AI 摘要、情绪/真实紧急度与自选偏离提醒、同簇相似工单点击直达、「重新分诊」按钮与冷却提示）。
  - 修改 `vue/src/components/chat/PlatformFeedbackView.vue`（+ 新增 `FeedbackAiCopilot.test.js`）：
    - 全部新 UI 严格 `v-if="isAdmin"`；`onMounted` **绝不无条件动态 import `copilot.js`**，仅列表含 `aiTriage` 或主动点击时 `await import('@/api/copilot')`（100% 保护 `ChatWorkspace.test.js` 与 `ChatFiveRoleAuditFixes.test.js`）；
    - 共性工单聚类条支持点击按 `clusterKey` 服务端筛选；
    - 为 `loadList`/`openDetail`/`reTriage`/`generateReplyDraft` 加单调请求序号 + `disposed` 守卫，仅切换不同 `id` 时清空 `replyContent` 与 AI 草稿；
    - 回复框上方新增「✨ AI 拟官方回复」与语气切换，点击「填入回复框」同步填充正文与建议流转状态（不自动发）。

- **Task 7：`#10A` 题库 AI 编题质检助手与一键体检抽屉**
  - 新建 `vue/src/components/admin/QuestionEditAiAssist.vue`（+ `.test.js`）：手动点击触发 `/assist`（打开弹窗绝不自动发请求），展示格式提醒、双引擎疑似重复题警示、答案反向核验（`MISMATCH` 醒目标注）、推荐章节与规范解析草稿，支持分项点击「采用」；零复用 `question-chapter-input` / `role="radiogroup"` / `<WsStatusBadge>`。
  - 新建 `vue/src/components/admin/QuestionQualityAuditDrawer.vue`（+ `.test.js`）：4 Tab 体检抽屉（缺失解析 / 疑似重复 / 脏章节 / 格式异常），勾选最多 10 题生成缺失解析待审草稿（展示完整题干/答案/草稿对比，含格式异常题禁用直接批量保存并提示先编辑），确认后串行调 `questionUpdate(id, fullSnapshotWithUpdatedFields)`（绝不把 `null` 转 `""`），保留失败项与原因、成功移除并通知父页刷新一次列表与 RAG 同步条。
  - 修改 `vue/src/views/admin/QuestionList.vue`（+ `QuestionList.test.js` 增量用例）：顶栏新增 `data-testid="question-audit-btn"`「✨ AI 题库体检」（表格前零新增 `WsStatusBadge`）；抽屉跳编辑先关 `Sheet` 再 `await nextTick()`（按需 `GET /api/ai/questions/{id}` 拉最新全量题面）后开编辑弹窗；`edit(row)` 保留 `imageUrl`；`onDeactivated` 关闭 `auditDrawerOpen`；弹窗内嵌入 `QuestionEditAiAssist.vue`。

- **Task 8：`#10B` 报表导出页 Fact-ID 经营简报卡片**
  - 新建 `vue/src/components/report/OperatingBriefCard.vue`（+ `.test.js`）：接收 `:is-admin`/`:is-school` props（不读 `store.user`，严禁使用 `data-testid="export-card"`，`ElMessage.warning?.(...)` 安全可选链）；支持周/月切换、关注点、按需点击生成、KPI 环比网格、亮点/风险/行动卡（带 Fact-ID 徽章）、30s 冷却清理（`onDeactivated`/`onBeforeUnmount`）、安全复制 Markdown、净化文件名下载 `.md` 及 `<Teleport to="body">` `.ops-brief-print-sheet` 打印（`afterprint` + 超时兜底 + 切页/卸载清理 `body.ydt-printing-ops-brief`）。
  - 修改 `vue/src/views/report/ReportExport.vue`（+ `ReportExport.test.js` 增量用例）：在合规提示条下方、CSV 导出网格上方嵌入 `OperatingBriefCard`。

### 收尾与全量门禁（Task 9）
- 独立只读 QA 审查（`pkg4-qa-reviewer`）审校全量 `git diff main` 并闭环修复全部 P0/P1；
- 运行全量门禁：前端 `npm test` + `vite build`；后端 `mvn test` + `mvn package -DskipTests` + `jar tf`（精确 **19 份 `V*.sql` / 0 份 `R*.sql`**）；真实 MySQL 8.0 本地 `jiakao_yidiantong` 增量迁移至 `v20261228` + `RUN_MYSQL_FLYWAY_TESTS=true` 19 版本隔离库正反向零漂移全绿；全部锁定资产 0 diff；
- 落盘验收证据 `docs/superpowers/evidence/2026-12-26-pkg4-ai-admin-governance-ops-copilot-verification.md`，刷新 `AGENTS.md` & `CODEBUDDY.md`（宣告四包总路线图收官），中文提交、`--no-ff` 合并 `main`、打标签 `post-pkg4-ai-admin-governance-ops-copilot` 并推送 `origin`。
