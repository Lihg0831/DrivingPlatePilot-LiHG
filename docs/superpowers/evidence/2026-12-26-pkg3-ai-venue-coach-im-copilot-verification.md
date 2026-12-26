# 包 3：实操考场 AI 陪练、教练带教提效与 IM 智能副驾驶验收证据报告

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-26 |
| 对应设计规格 | 总路线图 `docs/superpowers/specs/2026-12-26-ai-ux-empowerment-roadmap.md`（v1.1）；包 3 详细设计 `docs/superpowers/specs/2026-12-26-pkg3-ai-venue-coach-im-copilot-design.md`（v1.1，覆盖 `AC-P3-01`–`AC-P3-08`） |
| 对应实施计划 | `docs/superpowers/plans/2026-12-26-pkg3-ai-venue-coach-im-copilot.md`（Tasks 1–9） |
| 开发分支 | `feat/ai-venue-coach-im-copilot`（基于 `main @ a7ce307` 切出，`--no-ff` 合并回 `main` 并打锚点标签 `post-pkg3-ai-venue-coach-im-copilot`） |
| 数据库迁移 | **零 DDL（0 新增迁移脚本）**；保持既有 18 份 Flyway `V*.sql`（`V20260101` 至 `V20261227`）零改动 |
| 依赖变更 | 后端 `springboot/pom.xml` **零新增依赖**；前端 `vue/package.json` **零新增依赖** |
| **最终验收结论** | **PASS（`AC-P3-01`–`AC-P3-08` 全 8 项验收通过，经独立只读审查 `pkg3-qa-reviewer` 捕获并闭环修复 1 项 P0 与 6 项 P1 问题并补充回归单测；后端全量单测 1764 tests 0F/0E/18 外部环境跳过；JAR 打包含 18 `V*.sql` / 0 `R*.sql`；前端全量 107 文件 / 1275 tests + Vite 4875 模块生产构建全绿；全部锁定资产 0 diff）** |

> 说明：本报告中 Maven 命令按 `docs/refactor-specs/README.md` 通用字面格式书写；本机执行遵循 README §七的本地 Maven settings 约定，未将该本地配置写入任何源码、脚本或 CI 文件。

---

## 1. AC-P3-01 ~ AC-P3-08 逐条验收核对

| AC 编号 | 验收目标与交付摘要 | 核心实现与测试证据 | 结论 |
|---|---|---|---|
| **AC-P3-01** | **考场线路 AI 3 分钟避坑清单（`#6A`）**：`POST /api/ai/venues/routes/{routeId}/tips` 结合线路描述、162 号令规则底座与可选文档 RAG（`DocumentRagSnippetLookup` 2.5s 硬超时 + 60s 熔断，禁注 `venue.phone`）输出避坑清单；同 `contentHash` 走 Redis（带 30s 不可用熔断 + 独立键 `ydt:ai:venue-tips:v1:{routeId}` TTL + 写入成功清理本地旧条目）/ 本地 LRU 秒返；先查 DB 再入单飞 `CompletableFuture` `try/finally` 无泄漏；瞬时 LLM 失败不写 6h 长缓存；`ExamVenueController` 保留原 5 参构造器并在更新/删除线路与更新考场时安全失效缓存。 | `DocumentRagSnippetLookup`、`VenueRouteTipsCache`、`VenueRouteTipsService`、`VenueRouteTipsController`、`ExamVenueController`、`VenueRouteTipsDrawer.vue`、`VenueList.vue`、`DocumentRagSnippetLookupTest`、`VenueRouteTipsCacheTest`、`VenueRouteTipsServiceTest`、`VenueRouteTipsControllerTest`、`VenueRouteTipsDrawer.test.js`、`VenueList.test.js` | **PASS** |
| **AC-P3-02** | **科三语音考官模拟灯光盲测（`#6B`）**：纯前端零依赖实现 162 号令 5 题全真随机盲测 + 12 题全考点专项强化 + 5 秒实考倒计时 + 语音/静音文字双模式 + `onend` 死锁兜底计时器（`[1800, 4500]ms`）；自定义 `<Teleport to="body">`（`v-if="open"`、`data-ws-portal=""`、`z-index: 1000` 稳压游客浮窗）；`FEEDBACK` 态自动聚焦下一步并挂 `document` Escape 监听；首页 `ExamHub`（`.exam-grid` 外纯 `--hp-*` scoped CSS，与 `focusedExam` 互斥无 `body.overflow` 锁死）与工作台 `VenueList`（`<KeepAlive>` `onDeactivated` 立即停语音清定时器）双入口直达。 | `subject3LightingBank.js`、`Subject3LightingSimulatorDialog.vue`、`ExamHub.vue`、`VenueList.vue`、`subject3LightingBank.test.js`、`Subject3LightingSimulatorDialog.test.js`、`ExamHub.test.js`、`VenueList.test.js` | **PASS** |
| **AC-P3-03** | **培训快捷标签一键扩写评语与可选 IM 同步（`#7A`）**：`POST /api/ai/coach/training-comment/expand` 强校验 `COACH` 同校+本人学员 / `SCHOOL` 本校学员（越权 403）、逐条脱敏 `tags` 与 `rawNotes`、`content` 按 UTF-16 安全截断 `<= 480` 字符（兼容 `TrainingCommandService` 512 上限）；`TrainingList.vue` 集成科二/三快捷标签 helper、`maxlength="512"` + 字数计数、取消按钮/关闭均重置状态、独立于 `form` 的「同步发给学员（IM）」复选框（默认关，零引入 `useChatStore`），保存前快照并静默发送合并单条提示，IM 失败不回滚已保存培训记录。 | `TrainingCommentExpandService`、`CoachCopilotController`、`TrainingCommentAiHelper.vue`、`TrainingList.vue`、`TrainingCommentExpandServiceTest`、`CoachCopilotControllerTest`、`TrainingCommentAiHelper.test.js`、`TrainingList.test.js` | **PASS** |
| **AC-P3-04** | **教练学员抽屉 AI 带教备课卡（`#7B`）**：`POST /api/ai/coach/students/{studentId}/prep-card` 强校验 `COACH` 同校+本人学员（越权 403）；确定性指标复用 `CoachStudentDetailCollector.collectSingleStudent` + 同校限定近 5 培训/近 3 待练预约，学员称呼脱敏防手机号用户名泄露；`coachId:studentId` 指纹驱动 5 分钟缓存 + 30 秒原子冷却；`CoachStudents.vue` 抽屉按需生成、模块级跨开关持久化各学员冷却 Map、切学员/改 `learningStage` 防串态、剪贴板判空降级。 | `StudentPrepCardService`、`CoachCopilotController`、`StudentPrepCardPanel.vue`、`CoachStudents.vue`、`StudentPrepCardServiceTest`、`CoachCopilotControllerTest`、`StudentPrepCardPanel.test.js`、`CoachStudents.test.js` | **PASS** |
| **AC-P3-05** | **IM 驾校/教练专业答复草稿（`#8A`）**：`POST /api/chat/conversations/{id}/ai/reply-draft` 全线 `identityResolver.fromSecurityUser(SecurityUtils.requireUser())` 禁用 guest fallback，限定 `SCHOOL`/`COACH` 活跃成员；校内 `SCHOOL_COACH_GROUP` 与双方皆 `SCHOOL`/`COACH` 的 `DIRECT` 一律进校内协同模式（禁出对外报价）；对外咨询以 `actor.schoolId()` 仅读合法公开字段 + `ReviewInsightService.getPublicBatch` 纯读缓存 0 LLM + 脱敏文档 RAG；`ChatComposer.vue` 点击动态 `import('@/api/copilot')`、`role="region"` 展示预览条并仅支持填入输入框（绝不自动发）。 | `ChatAiCopilotService`、`ChatAiCopilotController`、`ChatComposer.vue`、`ChatWorkspace.vue`、`ChatAiCopilotServiceTest`、`ChatAiCopilotControllerTest`、`ChatAiCopilot.test.js` | **PASS** |
| **AC-P3-06** | **IM 群聊近 50 条 AI 总结与群主转群精华（`#8B`）**：`POST /api/chat/conversations/{id}/ai/group-summary` 先 `requireParticipant` 再验 `isGroupType`，`READ_ONLY_LEFT` 水位线永不 fail-open 且禁读 `replySnapshotJson`；不足 3 条 0 LLM 返 `INSUFFICIENT_MESSAGES`；按可见消息 ID 有序列表 SHA-256 隔离纯内容缓存（TTL 60s + 单飞 + 20s 冷却），每次实时重算 `canPinEssence`/`currentPinnedCount`；`ChatRightDrawer.vue` 适配暗色与实时 `pinnedEssenceCount`、只读隐藏写入操作、切会话防串态、Step 2 设精华失败静默提示且仅重试 `toggleEssence` 防重复发群。 | `ChatAiCopilotService`、`ChatAiCopilotController`、`ChatRightDrawer.vue`、`ChatWorkspace.vue`、`vue/src/api/chat.js`、`vue/src/stores/chat.js`、`ChatAiCopilotServiceTest`、`ChatAiCopilotControllerTest`、`ChatAiCopilot.test.js` | **PASS** |
| **AC-P3-07** | **零破坏与优雅降级**：`ai.venue-tips.enabled=false`、`ai.coach-copilot.enabled=false`、`ai.chat-copilot.enabled=false`、未配置模型 Key（resolve 抛 400）及 Milvus/Redis 不可用时均返回可用中文降级结果；全部既有前后端单测（含 `ChatWorkspace.test.js`、`ChatFiveRoleAuditFixes.test.js`、`TrainingList.test.js`、`VenueList.test.js`、`ExamHub.test.js`、`CoachStudents.test.js`）零破坏全绿。 | `AiRequestGuardTest`、`DocumentRagSnippetLookupTest`、`VenueRouteTipsServiceTest`、`TrainingCommentExpandServiceTest`、`StudentPrepCardServiceTest`、`ChatAiCopilotServiceTest` 及 §2 全量回归 | **PASS** |
| **AC-P3-08** | **零 DDL 与锁定资产 0 diff 全量门禁**：后端全量 `mvn test` + `mvn package`（JAR 精确保持 18 份 `V*.sql` / 0 份 `R*.sql`）、前端全量 `vitest run` + `vite build` 100% 全绿，全部 9 项锁定资产 0 diff。 | 见 §2 实测记录 | **PASS** |

---

## 2. 最终全量验证实测（2026-12-26）

### 2.1 锁定资产零改动核验

| 验证项 | 字面命令 | 退出码 | 实测结果 |
|---|---|---:|---|
| 锁定契约 0 diff 核验 | `git diff main --stat -- vue/package.json springboot/pom.xml springboot/src/main/resources/agent-graphs.yml springboot/src/main/java/com/jiakao/ydt/entity/BizAiMessage.java springboot/src/main/java/com/jiakao/ydt/ai/chatagent/HomeChatToolCatalog.java springboot/src/main/java/com/jiakao/ydt/service/OpenAiChatService.java springboot/src/main/java/com/jiakao/ydt/config/SecurityConfig.java database/ vue/src/layout/MainLayout.vue` | `0` | **空输出（0 行改动）**，确认零新增依赖、零 DDL、13 工具、`BizAiMessage` 13 字段、`OpenAiChatService`、`SecurityConfig`、`agent-graphs.yml` 与 4 组菜单全部未动 |

### 2.2 后端与前端构建及全量回归门禁

| 验证项 | 工作目录与字面命令 | 退出码 | 实测结果 |
|---|---|---:|---|
| 后端全量单测 | `springboot/`：`mvn test` | `0` | **Tests run: 1764, Failures: 0, Errors: 0, Skipped: 18**（`01:16 min`；新增 31 项包 3 用例全部通过，18 项跳过为既有受控 MySQL / 真实模型 Key 外部环境门禁） |
| 后端生产打包与 JAR 核验 | `springboot/`：`mvn package -DskipTests` + `jar tf target/jiakao-ydt-server-1.0.0.jar \| Select-String db/migration/` | `0` | **BUILD SUCCESS**（`4.700 s`）；JAR 内精确保持 **18 份 `V*.sql`**（`V20260101` 至 `V20261227`）与 **0 份 `R*.sql`** |
| 前端全量单测 | `vue/`：`npm run test`（`vitest run`） | `0` | **Test Files 107 passed (107) \| Tests 1275 passed (1275)**（`45.71 s`，0 失败 / 0 跳过；新增 7 套包 3 单测文件与 31 项用例，全部既有单测全绿） |
| 前端生产构建 | `vue/`：`npm run build`（`vite build`） | `0` | **✓ 4875 modules transformed, built in 10.20s**（零错误） |

---

## 3. 独立整分支 QA 审查（`pkg3-qa-reviewer`）与收口修复记录

在最终全量回归前由独立只读审查者完成全量 `git diff main` 审校，捕获并全部闭环修复 1 项 P0 与 6 项 P1 问题（均已补充回归测试并全绿）：

1. **[P0 已修复]** `ExamHub.vue` 与 `Subject3LightingSimulatorDialog.vue` 互斥切换时因 Vue 父子 watcher 顺序导致 `document.body.style.overflow` 锁死与焦点回抢：`Subject3LightingSimulatorDialog.lockBodyScroll()` 判避已有 `'hidden'` 锁并在恢复焦点前校验 `target.isConnected`；`ExamHub.vue` 绑定 `ref="lightingSimRef"` 在 `openPractice`/`openSimulation` 开头先同步执行 `stopAndCleanup({ restoreFocus: false })` 释放滚动锁，新增 `ExamHub.test.js` 滚动锁恢复回归断言。
2. **[P1 已修复]** `#6A` `VenueRouteTipsService` 在 `llmEnabled=true` 瞬时降级时不再写入 6h 长缓存；`VenueRouteTipsCache.put` 写入 Redis 成功时同步 `localCache.remove(routeId)` 防旧本地条目回流（新增 `VenueRouteTipsServiceTest` 与 `VenueRouteTipsCacheTest` 回归单测）。
3. **[P1 已修复]** `#7B` `StudentPrepCardService` 将 `portrait.displayName()` 统一经 `safeDisplayName`（`cleanText` + `"同学"` 兜底）脱敏后再拼入 Prompt、标题与开场话术（新增手机号用户名脱敏回归单测）。
4. **[P1 已修复]** `#7A` `TrainingCommentAiHelper.vue` 仅在 `score ∈ [0,100]`、`durationHours ∈ (0,12]` 时透传对应字段；`TrainingList.vue` 取消按钮走 `handleDialogOpenChange(false)` 重置表单与请求序号，且切换 `subjectType` 同步清空旧科目 `aiImDraft`。
5. **[P1 已修复]** `#7B` `StudentPrepCardPanel.vue` 将 `cooldownDeadlineByStudent` 提升至模块级 `<script>`（带超 200 条过期清理），关闭重开 `<Sheet>` 抽屉后保留各学员独立冷却倒计时。
6. **[P1 已修复]** `#8B` `ChatWorkspace.vue` 按 `lastPublishedConvId === activeConv?.id` 严格过滤重试状态与异步回写防切会话串态；为 `chatToggleEssence(msgId, config)` 与 `chatStore.toggleEssence(msgId, config)` 追加向后兼容可选尾参支持 `{ silentError: true }` 消除双 Toast。
7. **[P1 已修复]** `#6B` `Subject3LightingSimulatorDialog.vue` 进入 `FEEDBACK` 态后自动聚焦下一步按钮并在打开期间挂载 `document` Escape 监听（关闭/卸载即解绑），确保禁用灯光按钮后 `Escape` 仍可随时关闭（新增回归单测）。
