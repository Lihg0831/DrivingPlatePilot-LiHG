# 包 4：平台反馈智能分诊、题库 AI 质检与经营简报详细设计（v1.1 已终审通过）

- **日期**：2026-12-26
- **所属总路线图**：[2026-12-26-ai-ux-empowerment-roadmap.md](2026-12-26-ai-ux-empowerment-roadmap.md)（v1.1，已终审通过）
- **基线版本**：`main @ post-pkg3-ai-venue-coach-im-copilot`（Flyway 18 份 `V*.sql`，MySQL 8 本地已同步 `v20261227`）
- **规划特性分支**：`feat/ai-admin-governance-ops-copilot`
- **规划锚点标签**：`post-pkg4-ai-admin-governance-ops-copilot`
- **评审修订状态**：**已终审通过**（v1.0 经 `pkg4-backend-reviewer` 与 `pkg4-frontend-reviewer` 双视角只读审校，全部 10 项 P0 与 7 项 P1 发现均已完整吸收收敛至本 v1.1 终稿）。
- **覆盖条目（四包总路线图收官包）**：
  - `#9` 平台反馈收件箱（`PlatformFeedbackView.vue`）：AI 情绪与真实紧急度分诊、闭集规范共性工单聚类与服务端筛选、结合脱敏 `contextSnapshotJson` 与文档 RAG 一键生成官方回复草稿（**严格仅管理员可见，零透出给提交人**）
  - `#10A` 题库管理（`QuestionList.vue`）：新增/编辑弹窗 AI 一键生成规范解析、推荐标准章节、答案反向核验与双引擎（向量 + 纯文本 CJK/数字 Bigram）相似题查重 + 题库一键体检抽屉（缺解析/脏章节/格式异常/倒排索引查重 + 最多 10 题批量生成待审草稿，带完整权威快照走既有 `PUT /questions/{id}` 联动缓存与 RAG 脏标记）
  - `#10B` 报表导出页（`ReportExport.vue`）：Fact-ID 锚定周/月经营简报一键生成（同时赋能 `SCHOOL` 本校经营简报与 `ADMIN` 平台治理简报，100% 确定性自然日环比 KPI 账本 + 一键复制 Markdown / 下载 `.md` / `<Teleport>` 专用 `@media print` 干净打印导出 PDF）
- **数据库变更**：新增 **1 份纯加性迁移** `database/migrations/V20261228__feedback_ai_triage_metadata.sql` 与配对回滚脚本 `R20261228__feedback_ai_triage_metadata.sql`（在 `biz_platform_feedback` 追加 **6 列**可空 AI 分诊列与 1 个索引，历史行保持 `NULL` 兼容，Flyway 全链由 18 份扩展至 **19 份**）。
- **依赖变更**：后端 `springboot/pom.xml` **零新增依赖**；前端 `vue/package.json` **零新增依赖**。

---

## 1. 架构总览与不可破坏锁定契约

### 1.1 模块划分与低耦合边界

| 维度 | 新增模块 | 既有文件改动与测试零破坏策略 |
| :--- | :--- | :--- |
| **数据库迁移（`#9`）** | `V20261228__feedback_ai_triage_metadata.sql` + `R20261228__feedback_ai_triage_metadata.sql` | 纯加性 `ALTER TABLE biz_platform_feedback ADD COLUMN ... NULL`（6 列 + 1 索引）；同步更新 `FlywayMySqlIntegrationTest` 至 19 版本 / `target="20261228"` / 模拟文件升至 `V20261229` + 新增 `v20261228ForwardRollbackAndReapplyDrillOnIsolatedDatabase` 与 `FeedbackAiMigrationContractTest` |
| **后端 `#9` 反馈分诊** | 新包 `com.jiakao.ydt.feedbackai`（Properties/DTO/Event/Service/Listener/Controller）+ `com.jiakao.ydt.feedback.dto.FeedbackAiTriageVO`（放 `feedback.dto` 防包循环依赖） | ① `BizPlatformFeedback` 追加 6 个可空字段，**全部加 `@TableField(updateStrategy = FieldStrategy.NEVER)`** 彻底阻断 `PlatformFeedbackService.updateById(fb)` 覆写分诊列；<br>② `FeedbackSummaryVO` / `FeedbackDetailVO` 追加 `FeedbackAiTriageVO aiTriage` 并**保留原 18 参重载构造器**；<br>③ `PlatformFeedbackController.listAdmin` 加可选 `@RequestParam(required = false) String clusterKey`；`PlatformFeedbackService` **保留原 9 参构造器**与原 7 参 `listAdminInbox` 重载，以 `@Autowired(required = false) ApplicationEventPublisher` 发布提交事件，且 `toDetailVO(..., boolean adminView)` 严控仅管理员装配 `aiTriage` |
| **后端 `#10A` 题库质检** | 新包 `com.jiakao.ydt.questionai`（Properties/DTO/DuplicateScorer/Service/Controller） | `QuestionController`、`QuestionQueryService`、`QuestionSimilarityService` **全部 0 改动**；在 `QuestionAiController` 增配只读 `GET /api/ai/questions/{id}`（`@PreAuthorize("hasRole('ADMIN')")`）供抽屉跳编辑拉取完整题面 |
| **后端 `#10B` 经营简报** | 新包 `com.jiakao.ydt.opsbrief`（Properties/DTO/FactCollector/Service/Controller） | `ReportController` **0 改动**；`ReviewInsightService` 仅加性新增 1 个纯只读方法 `getPlatformInsightReadOnly()`（0 写库、0 LLM、零破坏既有测试）供 `ADMIN` 简报读取平台口碑标签 |
| **后端共享护栏** | `AiRateLimitProperties` & `AiRequestGuard` 追加 3 个限流方法（`checkFeedbackCopilot`、`checkQuestionCopilot`、`checkOpsBrief`） | `SecurityConfig`、`YdtApplication` **0 改动**；Controller `@RequestMapping` 不重复写 `/api`（使用 `/ai/feedback`、`/ai/questions`、`/ai/reports`） |
| **前端 API & 样式** | 扩展 `vue/src/api/copilot.js`（+ `copilot.test.js`）；在 `vue/src/assets/css/tailwind.css` 追加全局非 scoped `@media print` 规则（仅在 `body.ydt-printing-ops-brief` 生效） | ① 不污染 `biz.js`/`feedback.js`/`chat.js`/`ai.js` mock；<br>② `PlatformFeedbackView.vue` **严禁在 `onMounted` 无条件动态 import `@/api/copilot`**，仅在 `items` 含真实 `aiTriage` 或管理员主动点击动作时按需 `await import('@/api/copilot')`（100% 保护 `ChatWorkspace.test.js` 与 `ChatFiveRoleAuditFixes.test.js`）；<br>③ `ReportExport.vue` 通过 `:is-admin`/`:is-school` props 驱动 `OperatingBriefCard`（绝不读 `store.user`，保护 `ReportExport.test.js` 极简 store mock） |
| **前端业务组件** | `FeedbackAiTriagePanel.vue`、`QuestionEditAiAssist.vue`、`QuestionQualityAuditDrawer.vue`、`OperatingBriefCard.vue` | 增量嵌入 `PlatformFeedbackView.vue`、`QuestionList.vue`、`ReportExport.vue` |

### 1.2 锁定契约与写安全红线
- `HomeChatToolCatalog`（13 工具）、`BizAiMessage`（13 字段）、`OpenAiChatService`、`SecurityConfig`、`agent-graphs.yml`、`golden/v1/`、`database/jiakao_yidiantong.sql`、`springboot/pom.xml`、`vue/package.json`、`MainLayout.vue`：**全部 0 改动**。
- **人在回路写安全（Human-in-the-Loop）**：
  - `#9` 官方回复草稿仅预填回复框与建议状态，由管理员手动确认发送；
  - `#10A` 单题 AI 助手仅支持分项「采用」回填表单；批量补全缺失解析仅产出待审草稿（含完整题面快照），由管理员逐条勾选确认后串行调既有 `PUT /api/questions/{id}` 落库；
  - `#10B` 经营简报为纯只读分析与导出，全部 KPI 数字由服务端确定性 Fact-ID 账本装配。
- **超时、脱敏与降级底线**：
  - 所有 LLM 超时硬钳制 `[1000, 10000]ms`（`AgentModelClientCache` 自动 0 重试），所有 `resolve` 调用包 `try/catch` 确保无 Key 时无缝降级至确定性中文底座；
  - 所有送入 LLM/RAG 的文本及落库 `ai_summary` 均经 `RoleAgentSensitiveDataPolicy.redactModelText` + `readableTableNames` 清洗，所有 LLM 输出经 `StreamingThinkTagFilter.stripAll` + 脱敏清洗。

---

## 2. 数据库加性迁移设计（`V20261228` / `R20261228`）

### 2.1 正向迁移：`database/migrations/V20261228__feedback_ai_triage_metadata.sql`
```sql
ALTER TABLE `biz_platform_feedback`
  ADD COLUMN `ai_sentiment` varchar(16) NULL DEFAULT NULL COMMENT 'AI分诊情绪：POSITIVE/NEUTRAL/FRUSTRATED/ANGRY' AFTER `context_snapshot_json`,
  ADD COLUMN `ai_urgency` varchar(16) NULL DEFAULT NULL COMMENT 'AI评估真实紧急度：LOW/MEDIUM/HIGH/CRITICAL' AFTER `ai_sentiment`,
  ADD COLUMN `ai_cluster_key` varchar(64) NULL DEFAULT NULL COMMENT 'AI共性主题聚类键（规范闭集 分类:归因）' AFTER `ai_urgency`,
  ADD COLUMN `ai_summary` varchar(200) NULL DEFAULT NULL COMMENT 'AI一句话核心诉求摘要（已脱敏）' AFTER `ai_cluster_key`,
  ADD COLUMN `ai_triage_source` varchar(16) NULL DEFAULT NULL COMMENT 'AI分诊来源：RULE/LLM' AFTER `ai_summary`,
  ADD COLUMN `ai_triaged_at` datetime NULL DEFAULT NULL COMMENT 'AI最近分诊时间' AFTER `ai_triage_source`,
  ADD KEY `idx_fb_ai_cluster` (`ai_cluster_key`, `status`, `create_time`);
```

### 2.2 回滚脚本：`database/migrations/R20261228__feedback_ai_triage_metadata.sql`
```sql
ALTER TABLE `biz_platform_feedback`
  DROP INDEX `idx_fb_ai_cluster`,
  DROP COLUMN `ai_triaged_at`,
  DROP COLUMN `ai_triage_source`,
  DROP COLUMN `ai_summary`,
  DROP COLUMN `ai_cluster_key`,
  DROP COLUMN `ai_urgency`,
  DROP COLUMN `ai_sentiment`;
```

---

## 3. 模块 `#9`：平台反馈智能分诊、共性聚类与官方回复草稿（`com.jiakao.ydt.feedbackai`）

### 3.1 后端数据结构、并发安全与接口（`@RequestMapping("/ai/feedback")`，全线 `@PreAuthorize("hasRole('ADMIN')")`）

1. **`FeedbackAiTriageVO`**（置于 `com.jiakao.ydt.feedback.dto`，挂于 `FeedbackSummaryVO.aiTriage` / `FeedbackDetailVO.aiTriage`）：
   - **严格隔离**：`PlatformFeedbackService.toDetailVO(..., boolean adminView)` 与 `mapSummaryPage(..., boolean adminView)` 仅在 `adminView == true` 时装配；`submit` / `listMyFeedbacks` / 非管理员 `getDetail` / `addReply` / `resolve` 恒为 `null`；
   - **防 N+1**：`listAdminInbox` 一次批量统计同页出现 `ai_cluster_key` 的近 30 天未解决计数填 `similarCount`（列表项 `similarFeedbacks = List.of()`），详情页与 `POST /triage` 返回同簇 Top 5 `similarFeedbacks`；
   - **闭集聚类键**：按 `FeedbackCategoryCatalog` 预定义有限子归因枚举（每类 2–4 个子归因 + `<CATEGORY>:其他`，总长 `<= 64`），规则引擎与 LLM 后置校验均强收敛至该闭集，杜绝模型自由造词导致聚类碎裂。

2. **双向防覆写与事件安全（已闭环所有并发竞态）**：
   - `BizPlatformFeedback` 的 6 个 `ai_*` 字段标注 `@TableField(updateStrategy = FieldStrategy.NEVER)`，确保 `PlatformFeedbackService.updateById(fb)` 永远不覆写分诊列；
   - 分诊服务写库**一律**使用 `LambdaUpdateWrapper<BizPlatformFeedback>` 仅更新 6 个 `ai_*` 列；
   - `PlatformFeedbackSubmittedEvent` 由 `FeedbackTriageEventListener`（`@TransactionalEventListener(phase = AFTER_COMMIT, fallbackExecution = true)`）消费：
     - 整体包裹 `try/catch`（绝不向上冒泡导致已提交的 `submit()` 返 500），不加 `@Transactional(REQUIRED)`；
     - 先同步条件写入 0ms 规则分诊（`WHERE id=? AND ai_triaged_at IS NULL`）；
     - 若 `llmEnabled=true`，以 `ConcurrentHashMap.newKeySet()` 单飞锁提交有界守护池（`core=1, max=2, queue=32, AbortPolicy` + `@PreDestroy`，在 `RejectedExecutionException` 与 `finally` 双重释放锁），异步 LLM 写库带乐观条件（`WHERE id=? AND (ai_triage_source IS NULL OR ai_triage_source = 'RULE') AND (ai_triaged_at IS NULL OR ai_triaged_at <= ?)`）防覆盖管理员手动重分诊。

3. **四个接口联动**：
   - `GET /api/feedback/admin`（既有接口加性扩展）：新增可选 `@RequestParam(required = false) String clusterKey`，命中 `idx_fb_ai_cluster` 过滤（原 7 参 service 重载保持兼容）；
   - `GET /api/ai/feedback/clusters?days=30&limit=6`：遇近 `days` 天内 `ai_cluster_key IS NULL` 的历史单，先以条件 `LambdaUpdateWrapper`（`WHERE id=? AND ai_cluster_key IS NULL`）懒补算持久化规则分诊，再聚合返回 `List<FeedbackClusterVO>`（`clusterKey`, `clusterLabel`, `openCount`, `totalCount`, `highUrgencyCount`, `latestAt`, `sampleIds`），保证点击聚类胶囊 100% 命中列表；
   - `POST /api/ai/feedback/{id}/triage`（可选 `{ "forceRefresh": false }`）：限流 `checkFeedbackCopilot`（20 次/分钟）+ 按 `feedbackId` 20s 原子冷却（Map `> 2000` 自动清理过期项）；`forceRefresh=false` 且已为 `LLM` 直接返库内最新分诊 + Top 5 相似工单，否则即时精炼落库返回；
   - `POST /api/ai/feedback/{id}/reply-draft`（`{ "tone": "OFFICIAL" | "EMPATHETIC" | "CONCISE" }`）：送入严格脱敏后的标题、正文、`contextSnapshotJson`（脱敏 `displayName`/`specialty` 并剔除原始 `schoolId`）、近 4 条脱敏回复、同簇数与可选脱敏 `DocumentRagSnippetLookup`（2.5s 超时 + 60s 熔断），输出 `FeedbackReplyDraftVO`（`draftText <= 800` code points、`suggestedStatus`、`checkPoints`、`ragEvidence`、`source`、`generatedAt`），严禁编造退款金额/赔付承诺。

### 3.2 前端嵌入（[PlatformFeedbackView.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/components/chat/PlatformFeedbackView.vue) + `FeedbackAiTriagePanel.vue`）
- 全部新增 UI 包在 `v-if="isAdmin"` 下，全部方法入口加 `if (!isAdmin.value) return`；
- **零破坏惰性导入**：`onMounted` 不无条件 import `@/api/copilot`；仅当 `feedbackListAdmin` 返回的列表项含真实 `aiTriage`，或管理员主动点击「✨ 加载共性聚类」/「重新分诊」/「✨ AI 拟官方回复」时再按需 `await import('@/api/copilot')`（包 `try/catch` 与 `typeof === 'function'` 守卫）；
- 为 `loadList`/`openDetail`/`reTriage`/`generateReplyDraft` 补齐单调请求序号 + `disposed` 防串单守卫；**仅当切换至不同 `id`（`id !== prevId`）时**清空 `replyContent`、重置 `replyTargetStatus = 'REPLIED'` 并收起 AI 草稿（保护 `latestFeedbackNotify` 同单刷新不误清正在编写的回复）；「重新分诊」成功后同步刷新 `detail.aiTriage`、`items` 对应项与 `clusters`。

---

## 4. 模块 `#10A`：题库 AI 编题质检助手与一键体检（`com.jiakao.ydt.questionai`）

### 4.1 后端接口（`@RequestMapping("/ai/questions")`，全线 `@PreAuthorize("hasRole('ADMIN')")`）

1. **`GET /api/ai/questions/{id}`**（新增只读单题查询，`QuestionController` 保持 0 改动）：
   - 返回完整权威 `BizQuestion`（不存在返 404），供体检抽屉（尤其是 `duplicatePairs`）跳编辑前拉取最新完整题面（含 `optionA..D`、`analysis`、`imageUrl`），彻底杜绝缺字段覆盖风险。

2. **`POST /api/ai/questions/assist`**（新增/编辑单题即时 AI 助手）：
   - 限流 `checkQuestionCopilot`（20 次/分钟）；请求 `QuestionAssistRequest`：`title` 允许 `<= 2000` 字符（与 `QuestionController` 长题干兼容，拼 Prompt/Embedding 前安全截断），校验 `subject ∈ {1,4}`、`qType ∈ {1,2,3}`、`title` 非空；
   - **双引擎精准查重（解决虚拟种子与词项误报）**：
     - 向量路径：调用既有 `QuestionSimilarityService.findSimilar`（0 改动），给虚拟种子赋哨兵 ID（`questionId != null ? questionId : -1L`，`excludeIds` 仅放真实 `questionId`），**仅采纳 `SOURCE_VECTOR` 高分命中**（`>= Math.max(0.80, ragProperties.getMinScore())`）；
     - 纯文本路径：`QuestionTextDuplicateScorer` 对归一化题干精确匹配给 `1.0`，否则计算 **CJK + 数字/字母字符 Bigram Jaccard**（独立于 `chapter`/`qType`，保留 `120km/h`、`6分`、`30米` 等交规数字特征，阈值 `>= 0.60`）；两路合并去重返回 Top 3 `duplicateCandidates`；
   - **标准章节推荐 + 规范解析生成 + 答案反向核验**：
     - 结合 `QuestionQueryService.chapters(subject)`（过 `ChapterNameNormalizer` 去脏值）与可选 `DocumentRagSnippetLookup`（`subject` = 1/4），经 `ADMIN` 模型 → `HomeChatModelResolver` → 确定性规则兜底输出：`suggestedAnalysis`（`<= 400` 字）、`suggestedChapter`（硬钳 `<= 64` 字符）、`answerAudit`（`MATCH`/`MISMATCH`/`NEED_REVIEW` + `currentAnswer` + `suggestedAnswer` + `reason`）、`formatWarnings`、`duplicateCandidates`、`ragEvidence`、`source`。

3. **`POST /api/ai/questions/audit`**（题库一键体检，0 外部网络 I/O、稳定 `< 200ms`）：
   - 严禁调用 `QuestionQueryService.listBySubject(null)`；校验 `subject == null || subject == 1 || subject == 4`（否则 400），使用 `questionMapper.selectPage(new Page<>(1, auditMaxScan, false), wrapper)` SQL 层硬限 2000 题；
   - **四维确定性诊断**（每个问题项均携带完整可编辑题目快照 `QuestionSnapshotVO`：`id/subject/qType/title/optionA..D/answer/analysis/chapter/imageUrl`）：
     - `missingAnalysisItems`（`analysis` 空或 `< 10` 字）
     - `dirtyChapterItems`（空章节、含脏英文或与 `ChapterNameNormalizer.normalize` 不一致，附 `suggestedChapter <= 64`）
     - `formatAnomalyItems`（选项/答案与题型不匹配，附 `reason`）
     - `duplicatePairs`（按 `subject` 分区，先 O(N) 规范化题干精确哈希分桶，再以 CJK+数字 Bigram 倒排索引跳过停用词及 `DF > 60` 高频词项，仅对共享 `>= 2` 词项候选对算精确 Jaccard，硬限最大评估 50,000 对 / 1500ms，返回 Top 20 高相似题对）。

4. **`POST /api/ai/questions/batch-analysis-drafts`**（缺失解析批量生成待审草稿，纯读不写库）：
   - 强校验 `questionIds` 数量 `1..10`；单批总预算 `25s`、固定单题超时 `6000ms`（**严禁将动态递减的 `remainingBudgetMs` 传入 `AgentModelClientCache.getOrCreate`** 污染连接池缓存！每题前若剩余预算 `< 6000ms` 直接走确定性解析兜底）；
   - 每个 `QuestionAnalysisDraftVO` 均携带**完整题目权威快照**（`questionId/subject/qType/title/optionA..D/answer/currentAnalysis/currentChapter/imageUrl/hasFormatAnomaly`）以及 `suggestedAnalysis`、`suggestedChapter`（`<= 64`）、`source`；若 `hasFormatAnomaly == true`，前端标明「需先修复题型/答案格式再编辑保存」防 `PUT` 400。

### 4.2 前端嵌入（[QuestionList.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/views/admin/QuestionList.vue) + 2 个子组件）
- **严守 `QuestionList.test.js` 既有断言**：表格之前绝不放 `<WsStatusBadge>`；弹窗内不复用 `question-chapter-input` 或使用 `role="radiogroup"`；打开新增/编辑弹窗绝不自动发 `/assist` 请求；
- 顶栏新增「✨ AI 题库体检」按钮（`data-testid="question-audit-btn"`），打开 `QuestionQualityAuditDrawer.vue`（4 个 Tab：缺失解析 / 疑似重复 / 脏章节 / 格式异常；勾选最多 10 题生成草稿后串行调 `questionUpdate(id, fullSnapshotWithUpdatedAnalysis)` 严禁将 `null` 转为 `""`，失败项保留勾选与错误提示，结束后统一刷新一次 `load()` 与 `refreshRagPendingSync()`）；
- 从抽屉点某题「编辑」时，先关 `Sheet` 再 `await nextTick()`（必要时调 `GET /api/ai/questions/{id}` 拉最新完整题面）后打开编辑 `Dialog`，避免 Reka UI 双 `modal=true` `FocusTrap` 冲突；`QuestionList.vue` `edit(row)` 保留已有 `imageUrl` 且 `onDeactivated` 关闭 `auditDrawerOpen`；
- 弹窗内嵌入 `QuestionEditAiAssist.vue`，切题/关弹窗/`onDeactivated` 递增 `assistSeq` 清空旧结果防串题。

---

## 5. 模块 `#10B`：Fact-ID 锚定周/月经营简报一键生成（`com.jiakao.ydt.opsbrief`）

### 5.1 后端接口（`@RequestMapping("/ai/reports")`，`@PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")`）
- **鉴权与范围**：`SCHOOL` 强校验 `u.getSchoolId() != null`（403）并判空 `sysSchoolMapper.selectById` 安全取 `scopeName`；`ADMIN` 固定 `schoolId = null`；`focus` 按码点限 `<= 120` 并先脱敏再算 `focusHash`；限流 `checkOpsBrief`（10 次/分钟）。
- **统一自然日口径 Fact-ID 权威账本（`OpsBriefFactCollector`，0 幻觉保证）**：
  - `WEEKLY`（7 天）/ `MONTHLY`（30 天）统一采用自然日左闭右开窗口：本周期 `[startDate.atStartOfDay(), endDate.plusDays(1).atStartOfDay())`，上周期 `[startDate.minusDays(days).atStartOfDay(), startDate.atStartOfDay())`（`BizTraining.trainingDate` 对应 `[startDate, endDate]`）：
    - `F1` 新增报名（`BizEnrollment.createTime`，含待审/已通过分布）
    - `F2` 练车预约与完成/签到率（`BizAppointment.appointmentTime`，状态 `BOOKED/CHECKED_IN/COMPLETED/CANCELLED`）
    - `F3` 实车培训次数、累计学时与平均评分（`BizTraining.trainingDate`，对可空 `durationHours`/`score` 判空并保留两位小数）
    - `F4` 考场报考数与通过率（按非空 `BizExamRegistration.createTime` 统计避免可空 `examDate` 漏行；`PASSED+FAILED==0` 标“暂无成绩”）
    - `F5` 理论模考次数与均分（`SCHOOL` 范围先查 `sys_student` 仅投影 `userId`，空集合直接短路返 0、超 500 人分批 `IN`；`biz_mock_exam` 强制列投影 `.select(BizMockExam::getScore, BizMockExam::getCreateTime)` 跳过 `detail_json`）
    - `F6` 学员评价数、综合星级与低星预警（复用 `ReviewTrendService.buildScopedTrend` 精确算两周期；`SCHOOL` 复用 `ReviewInsightService.getPublicBatch("SCHOOL", List.of(schoolId))`，`ADMIN` 调纯只读 `ReviewInsightService.getPlatformInsightReadOnly()` 0 写库 0 LLM）
    - `F7`（仅 `ADMIN`）在营驾校数与启用账号规模（`SysUser.status = 1` + 周期新注册）
    - `F8`（仅 `ADMIN`）平台反馈新增量、待处理量与高危量（兼容历史行 `aiUrgency == null`）
    - `F9`（仅 `ADMIN`）题库总量与缺失解析数（与 `#10A` `< 10` 字符口径完全一致）
- **LLM 轻量洞察 + 硬安全门禁 + 确定性 Markdown 装配**：
  - 优先 `AgentModelResolver(role)` + `AgentModelClientCache(<= 10s, 0 重试)` → `HomeChatModelResolver` → 确定性中文简报引擎；
  - 对 LLM 产出的 JSON 洞察执行白名单 `factIds` 校验（兼容 `[F1]`/`f1`）、`StreamingThinkTagFilter.stripAll`、`RoleAgentSensitiveDataPolicy.redactModelText`/`readableTableNames` 及 `NarrativeVerifier.factGroundedSafetyViolation` 硬红线拦截（违规条目回落确定性条目）；
  - 进程内有界 LRU 缓存（上限 100、TTL 5 分钟、含 `factFingerprint`）+ `(userId, periodType)` 30s 原子冷却（超 2000 清理过期项）。

### 5.2 前端嵌入与专用打印方案（[ReportExport.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/views/report/ReportExport.vue) + `OperatingBriefCard.vue`）
- 嵌入在安全合规条下方、CSV 导出网格上方（**严禁使用 `data-testid="export-card"`**），接收 `:is-admin="store.isAdmin"` 与 `:is-school="store.isSchool"`（**绝不读取 `store.user`**，Toast 仅用 `ElMessage.success`/`error` 或 `ElMessage.warning?.(...)`）；
- 按需点击生成（挂载不自动请求），支持周/月切换、关注点输入、KPI 环比卡片、亮点/风险/行动项（带 Fact-ID 徽章）、冷却倒计时（`onDeactivated`/`onBeforeUnmount` 清理计时器）与三大导出动作：
  1. **复制简报（Markdown）**：`navigator.clipboard?.writeText` → `execCommand('copy')` 降级，失败自动展开原文；
  2. **下载 `.md` 文件**：净化 `scopeName` 非法文件名字符后复用 `downloadBlob`；
  3. **打印 / 导出 PDF**：在 `OperatingBriefCard.vue` 使用 `<Teleport to="body">` 渲染专用打印容器 `.ops-brief-print-sheet`（屏幕态隐藏），并在 `vue/src/assets/css/tailwind.css` 增补全局非 scoped `@media print`（严禁在 `<style scoped>` 写 `:global(...)` 以保护 `tokens.test.js`）：点击打印时加 `body.ydt-printing-ops-brief`，`@media print` 隐藏 `#app, [data-ws-portal], .el-message` 并以白底黑字全宽打印 `.ops-brief-print-sheet`（`@page { margin: 14mm; }` + `break-inside: avoid`），监听 `afterprint`（`{ once: true }` + 超时兜底 + `onDeactivated`/`onBeforeUnmount` 清理），100% 保持 `MainLayout.vue` 0 diff。

---

## 6. 新增配置项（`application.yml`）

```yaml
ai:
  feedback-copilot:
    enabled: ${AI_FEEDBACK_COPILOT_ENABLED:true}
    llm-enabled: ${AI_FEEDBACK_COPILOT_LLM_ENABLED:true}
    llm-timeout-ms: 8000
    rag-timeout-ms: 2500
    triage-cooldown-seconds: 20
  question-copilot:
    enabled: ${AI_QUESTION_COPILOT_ENABLED:true}
    llm-enabled: ${AI_QUESTION_COPILOT_LLM_ENABLED:true}
    llm-timeout-ms: 8000
    batch-item-timeout-ms: 6000
    batch-total-budget-ms: 25000
    rag-timeout-ms: 2500
    batch-max-size: 10
    audit-max-scan: 2000
  ops-brief:
    enabled: ${AI_OPS_BRIEF_ENABLED:true}
    llm-enabled: ${AI_OPS_BRIEF_LLM_ENABLED:true}
    llm-timeout-ms: 10000
    cache-ttl-seconds: 300
    max-cache-entries: 100
    refresh-cooldown-seconds: 30
  rate-limit:
    feedback-copilot-requests-per-window: 20
    question-copilot-requests-per-window: 20
    ops-brief-requests-per-window: 10
```

---

## 7. 验收标准（`AC-P4-01` – `AC-P4-08`）

| AC 编号 | 验收要求 | 验证层级 |
| :--- | :--- | :--- |
| **AC-P4-01** | **加性迁移与 MySQL 8 实库零漂移**：`V20261228__feedback_ai_triage_metadata.sql`（6 列 + 1 索引）与 `R20261228` 在真实 MySQL 8.0 隔离库完成正向 → 回滚零漂移 → 重放；`FlywayMySqlIntegrationTest` 19 版本全链（含 `V20261229` 增量模拟）与本地 `jiakao_yidiantong` 零漂移。 | MySQL 8 实库迁移 + 契约测试 |
| **AC-P4-02** | **反馈智能分诊、闭集聚类与权限隔离**：提交后 `AFTER_COMMIT` 异常隔离自动完成确定性分诊 + 单飞异步 LLM 精炼；`@TableField(updateStrategy = FieldStrategy.NEVER)` 与乐观 `LambdaUpdateWrapper` 彻底防双向覆写；`GET /feedback/admin?clusterKey=...` 精准筛选；非管理员 `aiTriage` 恒为 `null`；管理员端惰性导入 `copilot.js` 零破坏既有 Chat 单测；回复草稿脱敏且仅预填不自动发。 | 后端单测 + `PlatformFeedbackView` / `FeedbackAiTriagePanel` Vitest |
| **AC-P4-03** | **单题 AI 编题质检助手**：`POST /api/ai/questions/assist` 仅 `ADMIN` 可用；支持新增题（`questionId == null` 哨兵 ID 向量 + CJK/数字纯文本 Bigram 双引擎查重）、标准章节推荐（`<=64` 字）、解析生成与答案反向核验（`MATCH`/`MISMATCH`/`NEED_REVIEW`）；前端弹窗手动触发、分项采用不自动保存。 | 后端单测 + `QuestionEditAiAssist` / `QuestionList` Vitest |
| **AC-P4-04** | **题库一键体检与批量补全待审工作流**：`POST /api/ai/questions/audit` 走 SQL 分页硬限 2000 题（0 外部网络 I/O、倒排索引查重）输出健康分与 4 维问题及完整题面快照；`GET /api/ai/questions/{id}` 供跳编辑拉全量题面；`POST /api/ai/questions/batch-analysis-drafts` 限 1..10 题、固定单题超时不污染缓存、返回完整权威快照纯读不写库；前端勾选串行调 `PUT /questions/{id}` 零损选项并触发缓存/RAG 同步条刷新。 | 后端单测 + `QuestionQualityAuditDrawer` / `QuestionList` Vitest |
| **AC-P4-05** | **Fact-ID 锚定周/月经营简报**：`POST /api/ai/reports/brief` 严格服务端定范围（`SCHOOL` 本校 / `ADMIN` 全平台）；自然日两周期环比 `F1`–`F9` 100% 确定性计算（`BizMockExam` 跳过 `detail_json` 并分批 `IN`、`ReviewInsightService.getPlatformInsightReadOnly()` 0 副作用）；LLM 洞察经 Fact-ID 白名单与硬红线安全门禁后拼装权威 Markdown；5 分钟指纹缓存 + 30 秒原子冷却。 | 后端单测 + `OperatingBriefCard` / `ReportExport` Vitest |
| **AC-P4-06** | **简报多端导出与零破坏**：`ReportExport.vue` 保持 6/5 张 `export-card` 与极简 `useUserStore` mock 全兼容；简报支持复制 Markdown（判空降级）、净化文件名下载 `.md` 及 `<Teleport>` + 非 scoped `@media print` 干净打印导出 PDF（`MainLayout.vue` 0 diff、`tokens.test.js` 全绿）。 | `ReportExport.test.js` + `OperatingBriefCard.test.js` + `tokens.test.js` |
| **AC-P4-07** | **零破坏与优雅降级**：全部开关关闭、无模型 Key（resolve 抛 400）、Milvus/Redis 不可用时均返回可用中文降级结果；全部既有前后端单测零破坏全绿。 | 后端降级测试 + 全量单测 |
| **AC-P4-08** | **全量回归与锁定资产 0 diff**：后端全量 `mvn test` + `mvn package`（JAR 精确含 19 份 `V*.sql` / 0 份 `R*.sql`）+ MySQL 8 实库演练 + 前端全量 `vitest run` + `vite build` 100% 全绿；全部锁定资产 0 diff。 | 全量回归门禁 |
