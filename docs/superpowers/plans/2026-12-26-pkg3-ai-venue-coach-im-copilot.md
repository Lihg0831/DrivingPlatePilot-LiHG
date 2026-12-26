# 包 3：实操考场 AI 陪练、教练带教提效与 IM 智能副驾驶实施计划

> 严格依据已终审通过的设计规格：[2026-12-26-pkg3-ai-venue-coach-im-copilot-design.md](../specs/2026-12-26-pkg3-ai-venue-coach-im-copilot-design.md)（v1.1）。
> **特性分支**：`feat/ai-venue-coach-im-copilot`（基于已合并包 3 规格的 `main` 切出）
> **零 DDL / 零新增第三方依赖 / 零改动既有锁定契约**

---

## 任务拆分与并行所有权

### 后端线（独占 `springboot/**`，`pkg3-backend-dev`）

- **Task 1：共享底座与限流配置**
  - `application.yml`：新增 `ai.venue-tips.*`、`ai.coach-copilot.*`、`ai.chat-copilot.*` 与 `ai.rate-limit.{venue-tips,coach-copilot,chat-copilot}-requests-per-window`。
  - `AiRateLimitProperties` & `AiRequestGuard`：追加 `checkVenueTips`、`checkCoachCopilot`、`checkChatCopilot`（零破坏既有构造器与单测）。
  - `com.jiakao.ydt.copilot.service.DocumentRagSnippetLookup`：共享文档 RAG 有界熔断辅助组件（未启用直接 0 分配返空；query 先 `redactModelText` + `<=200` 字符；`core=2, max=4, queue=16, AbortPolicy` + `@PreDestroy`；2.5s 硬超时 `cancel(true)` + 恢复中断位 + 60s 熔断；返回最多 2 条 `<=260` 字符脱敏摘要与文档标题）。
  - 单测：`DocumentRagSnippetLookupTest`、`AiRequestGuard` 新增限流验证。

- **Task 2：`#6A` 考场线路 AI 3 分钟避坑清单（`com.jiakao.ydt.venueai`）**
  - `VenueTipsProperties`（`[1000, 10000]ms` 钳制）、`VenueRouteTipsRequest`、`VenueRouteTipsVO`（含 `PitfallItem`）。
  - `VenueRouteTipsCache`：30s Redis 不可用熔断器 + 独立键 `ydt:ai:venue-tips:v1:{routeId}` + `opsForValue().set(key, json, ttl)` + 单键 `DEL` + 本地有界 LRU（上限 500、TTL 6h）。
  - `VenueRouteTipsService`：先查 DB 校验线路存在（404）再进单飞 `CompletableFuture`（`try/finally` 无条件 `complete` & `remove`）；严禁注入 `BizExamVenue.phone`；162 号令科二/科三确定性避坑底座 + 可选 `DocumentRagSnippetLookup` + `HomeChatModelResolver`（`try/catch` + `FactGroundedAuthorOptions` + HTTP 400 无参重试 + `StreamingThinkTagFilter.stripAll` + `redactModelText` + `readableTableNames`）；`(userId, routeId)` 30s 原子冷却（超 2000 清理过期键）。
  - `VenueRouteTipsController`（`@RequestMapping("/ai/venues")`，`POST /routes/{routeId}/tips`，`@PreAuthorize("isAuthenticated()")`）。
  - `ExamVenueController`：保留既有 5 参构造器，按 `QuestionController` 范式用 `@Autowired` + `ObjectProvider<VenueRouteTipsCache>` 注入，在 `updateRoute`/`deleteRoute`/`updateVenue` 用 `try/catch` 触发安全缓存失效。
  - 单测：`VenueRouteTipsCacheTest`、`VenueRouteTipsServiceTest`、`VenueRouteTipsControllerTest`。

- **Task 3：`#7A/#7B` 教练带教提效（`com.jiakao.ydt.coachai`）**
  - `CoachCopilotProperties`（`[1000, 10000]ms` 钳制）、`TrainingCommentExpandRequest`、`TrainingCommentExpandVO`、`StudentPrepCardRequest`、`StudentPrepCardVO`（完整 JSON 契约含 `metrics`/`readinessLevel`/`todayFocus`/`cautionPoints`/`drillSequence`/`coachScript`/`cached`/`cooldownRemainingSeconds`）。
  - `TrainingCommentExpandService`：`COACH` 强校验 `st.schoolId == coach.schoolId && st.coachId == coach.id`，`SCHOOL` 校验 `st.schoolId == u.schoolId`；校验 `subjectType`/`score`/`durationHours`/`tone`；逐条脱敏 `tags` 与 `rawNotes`；`AgentModelResolver(role) + AgentModelClientCache(<=8s)` → `HomeChatModelResolver` → 确定性中文底座；`content` 安全 UTF-16 截断 `<= 480` 字符（不拆代理对）、`imMessageDraft <= 400` code points。
  - `StudentPrepCardService`：强校验 `COACH` 同校+本人学员；复用 `CoachStudentDetailCollector.collectSingleStudent` + 同校限定近 5 条 `BizTraining` 与近 3 条待练 `BizAppointment`（`status IN ('BOOKED','CHECKED_IN') AND appointment_time >= now`）；确定性指标与底座 + 脱敏精炼；LRU 键 `coachId:studentId`（值内存 `factFingerprint`）+ 30s 原子冷却。
  - `CoachCopilotController`（`@RequestMapping("/ai/coach")`：`POST /training-comment/expand`、`POST /students/{studentId}/prep-card`）。
  - 单测：`TrainingCommentExpandServiceTest`、`StudentPrepCardServiceTest`、`CoachCopilotControllerTest`。

- **Task 4：`#8A/#8B` IM 智能副驾驶（`com.jiakao.ydt.chat` 新增独立类）**
  - `ChatAiCopilotProperties`（`[1000, 10000]ms` 钳制，含 `summaryRefreshCooldownSeconds=20`）、`ChatReplyDraftRequest`、`ChatReplyDraftVO`、`ChatGroupSummaryRequest`、`ChatGroupSummaryVO`。
  - `ChatAiCopilotService`：
    - `#8A`：校验活跃成员与 `replyToMsgId` 权限（跨会话/不可见 403，并发已撤回忽略）；校内协同模式覆盖 `SCHOOL_COACH_GROUP` 与双方皆 `SCHOOL`/`COACH` 的 `DIRECT`（严禁对外报价）；`SCHOOL` 对外咨询用 `actor.schoolId()` 仅读合法公开字段 + `ObjectProvider<ReviewInsightService>` 调 `getPublicBatch("SCHOOL", List.of(schoolId))`（0 写库 0 LLM）+ 脱敏 `DocumentRagSnippetLookup`；`COACH` 仅读 `specialty` + 脱敏 `intro`，1v1 已绑定学员才注阶段、约车查 `school_id + coach_id`；过滤自称呼与校内营销词，`draftText <= 500` code points；
    - `#8B`：先 `requireParticipant` 再校验 `isGroupType`；`READ_ONLY_LEFT` 强制 `maxVisibleInclusive = leftAtMsgId == null ? 0L : leftAtMsgId`；禁读 `replySnapshotJson`；`< 3` 条返 `INSUFFICIENT_MESSAGES`；缓存仅存纯内容摘要（键 `convId:sha256(orderedVisibleMsgIds)`，TTL 60s）+ 同键单飞合并 + 20s 原子冷却；每次实时重算 `canPinEssence`、`currentPinnedCount`、`maxPinnedCount=5`、`cached`；`essenceDraft <= 800` code points。
  - `ChatAiCopilotController`（`@RequestMapping("/chat")`：`POST /conversations/{id}/ai/reply-draft`、`POST /conversations/{id}/ai/group-summary`，一律用 `identityResolver.fromSecurityUser(SecurityUtils.requireUser())`）。
  - 单测：`ChatAiCopilotServiceTest`、`ChatAiCopilotControllerTest`。

### 前端线（独占 `vue/**`，`pkg3-frontend-dev`）

- **Task 5：独立 API 层与纯前端 `#6B` 科三模拟灯光盲测**
  - `vue/src/api/copilot.js`（+ `copilot.test.js`）：`venueRouteTips`、`coachTrainingCommentExpand`、`coachStudentPrepCard`、`chatAiReplyDraft`、`chatAiGroupSummary`。
  - `vue/src/api/chat.js`：向后兼容为 `chatOpenDirect` / `chatSendMessage` 追加可选尾参 `config`。
  - `vue/src/features/exam/subject3LightingBank.js`（+ `subject3LightingBank.test.js`）：162 号令完整指令库、5 题全真随机组卷与 12 题专项强化。
  - `vue/src/components/exam/Subject3LightingSimulatorDialog.vue`（+ `.test.js`）：自定义 `<Teleport to="body">` + `v-if="open"` + `data-ws-portal=""` + `z-index: 1000`；Escape/Tab 焦点陷阱、安全 `body.overflow` 锁、语音/静音文字双模式 + `onend` 死锁兜底计时器 + 5 秒倒计时、`open -> false` / `onBeforeUnmount` 完整清理、移动端与 `prefers-reduced-motion` 适配。

- **Task 6：`#6A` 考场避坑抽屉 + `VenueList.vue` / `ExamHub.vue` 集成**
  - `vue/src/components/exam/VenueRouteTipsDrawer.vue`（+ `.test.js`）：避坑清单抽屉、冷却倒计时与代际防串态。
  - `vue/src/views/exam/VenueList.vue`（+ `VenueList.test.js` 增量测试）：顶栏「🔊 科三模拟灯光盲测」按钮、线路卡片「✨ AI 避坑清单」按钮（无高德锚点仍可用）、`onDeactivated` 关闭抽屉/弹窗。
  - `vue/src/components/home/ExamHub.vue`（+ 增量测试）：`.exam-grid` 外新增纯 `--hp-*` scoped CSS 预热横条卡片，并与 `openPractice`/`openSimulation` 互斥关闭灯光弹窗。

- **Task 7：`#7A/#7B` 教练提效组件 + `TrainingList.vue` / `CoachStudents.vue` 集成**
  - `vue/src/components/teaching/TrainingCommentAiHelper.vue`（+ `.test.js`）：科目二/三快捷标签（独立 `aria-label`，零 `WsStatusBadge`）、语气切换、AI 扩写填充与切科目清标签。
  - `vue/src/views/teaching/TrainingList.vue`（+ `TrainingList.test.js` 增量测试）：集成 helper、`form.content` 增加 `maxlength="512"` 与字数计数、独立于 `form` 的「保存后同步发给学员（IM）」复选框（默认 false，先快照再静默发送 + 显式 `clientMsgId` + 单条合并提示，不引入 `useChatStore`）。
  - `vue/src/components/teaching/StudentPrepCardPanel.vue`（+ `.test.js`）：按需生成备课卡、按 `studentId` 独立冷却 Map、切学员/改阶段重置防串态、安全剪贴板复制。
  - `vue/src/views/teaching/CoachStudents.vue`（+ `CoachStudents.test.js` 增量测试）：`<Sheet>` 内 `v-if="current.studentId != null"` 嵌入备课卡，传 `:learning-stage="current.learningStage"`，零新增 `WsStatCard`/`WsEmptyState`/`WsStatusBadge`。

- **Task 8：`#8A/#8B` IM 智能副驾驶集成**
  - `vue/src/components/chat/ChatComposer.vue`：增加 `:conversation-id` / `:is-guest` 与 `defineExpose({ setDraft })`；点击「✨ AI 拟答复」动态 `await import('@/api/copilot')`，`role="region"` 预览条支持语气切换/填入输入框，切会话/只读自动关闭。
  - `vue/src/components/chat/ChatRightDrawer.vue`：宽度 `w-[320px] xl:w-[310px]` + 完整 `dark:` 样式；新增 `:read-only` / `:pinned-essence-count` 与 `watch([() => props.open, () => props.initialTab])`；新增 `summary` Tab 动态导入 `copilot.js`，实现只读隐藏、实时满 5 提示及「发送到群并设为群精华」部分失败仅重试设精华幂等闭环。
  - `vue/src/components/chat/ChatWorkspace.vue`：群聊顶栏 `min-h-14 flex-wrap py-1.5` 新增「✨ 群总结」按钮，桥接 `setDraft` 与 `publishSummary` / `retryPinEssence`（锁定 `targetConvId` + `publishing` 互斥锁）。
  - 新增测试：`vue/src/components/chat/ChatAiCopilot.test.js`（覆盖 `#8A/#8B` 全交互与部分失败重试，零破坏 `ChatWorkspace.test.js` / `ChatFiveRoleAuditFixes.test.js`）。

### 收尾与质量门禁（Task 9）
- 独立只读 QA 审查（`pkg3-qa-reviewer`）审校全量 `git diff main` 并闭环修复全部 P0/P1；
- 运行全量门禁：`mvn test`、`mvn package -DskipTests` + `jar tf`（核验精确 18 份 `V*.sql` / 0 份 `R*.sql`）、锁定资产 0 diff、`npm run test`、`vite build`；
- 落盘验收证据 `docs/superpowers/evidence/2026-12-26-pkg3-ai-venue-coach-im-copilot-verification.md`，刷新 `AGENTS.md` & `CODEBUDDY.md`，中文提交、`--no-ff` 合并 `main`、打标签 `post-pkg3-ai-venue-coach-im-copilot` 并推送 `origin`。
