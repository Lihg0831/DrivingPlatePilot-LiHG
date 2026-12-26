# 包 2：对话 Action Copilot 预填确认卡片与 AI 口碑多维洞察实施计划

> **For agentic workers:** Follow strict TDD (failing test first -> minimal implementation -> green test). Backend (`database/migrations/V20261227*`, `R20261227*`, `springboot/**`) and Frontend (`vue/**`) tracks have strictly disjoint file ownership and run in parallel against the locked JSON contracts below.

**Goal:** 为首页 AI 对话新增 3 类人在回路预填确认 Action Card（`SCHOOL_COMPARE` / `APPOINTMENT_PREFILL` / `SMART_DRILL_LAUNCH`），并落地跨五角色的 AI 口碑 5 维语义标签与优缺点洞察缓存体系（`biz_ai_review_insight`）。

**Architecture:** 后端新建 `V20261227__ai_review_insight_cache.sql`（配对 `R20261227`）、独立包 `com.jiakao.ydt.reviewinsight`（确定性 5 维词典底座 + 单飞异步 LLM 精炼 + 原子 `ON DUPLICATE KEY UPDATE` + `CoachReviewSubmittedEvent` 监听）与 `com.jiakao.ydt.copilot`（0 额外 LLM 确定性 Action Card 派生，走 `HomeChatReadRepository.ReadResult` 侧信道与 `biz_ai_message.data_sources_json` JSON 信封持久化）；前端交付 `AiActionCardList.vue` 与纯 SVG/CSS `ReviewInsightCard.vue` 并无侵入接入首页对话、驾校榜单/详情、报名区、`Dashboard.vue` 与 `CoachStudents.vue`。

**Tech Stack:** Spring Boot 3.5.16, Spring AI 1.1.2, MyBatis-Plus, Flyway 11.7.2, MySQL 8, Vue 3.5, Tailwind v4, Vitest, JUnit 5 / Mockito / MockMvc.

**Spec:** `docs/superpowers/specs/2026-12-26-pkg2-ai-copilot-actions-and-review-insights-design.md` (v1.1, Approved)

## Global Constraints

- **锁定契约零改动**：不修改 `HomeChatToolCatalog`（13 工具）、`BizAiMessage`（13 字段）、`OpenAiChatService`、`database/jiakao_yidiantong.sql`、`golden/v1/`、`agent-graphs.yml`、`MainLayout` 4 组菜单、`vue/package.json`（零新增重型依赖）。
- **构造器与接口兼容红线**：
  - `YdtApplication` `@MapperScan` 追加 `"com.jiakao.ydt.reviewinsight.mapper"`；
  - `AiMessageView` 保留 9/8/6 参重载；`AiConversationStore.PersistedExchange` 保留 8/7/5/3 参重载；`HomeChatAgentService` 保留 4 参构造器；`HomeChatReadRepository` 不动 24 参构造器，`ReadResult` 保留 3/4 参重载；`AiHistoryJsonCodec` 保留 4 参 `writeDataSourcesAndCharts`；
  - `APPOINTMENT_PREFILL.defaultSubjectType` 严格为 `"SUBJECT2"` / `"SUBJECT3"`（String）；
  - `AiHistoryJsonCodec.writeDataSourcesMetadata` 超 `16_384` 字符时优雅裁剪/丢弃 `actionCards`，**绝不抛异常打崩 `appendExchange` 持久化**，空图表空卡片维持平铺数组格式。
- **前端测试零撞崩红线**：
  - `SchoolDiscoverySection.vue` 保持纯展示组件（零 API 导入，由 `HomePage.vue` 传 props）；榜单口碑标签必须用 `<span>`（非 `<button>`），公开模式无 `'重试'` 按钮；
  - `ReviewInsightCard.vue` 严禁复用 `WsStatCard`、`WsEmptyState`、`WsStatusBadge`、ECharts，严禁按钮文本用 `'刷新'` 或 `'重试'`（统一用 `'重新提炼口碑'`）；
  - `AiActionCardList.vue` 严禁调 `useRouter()`（emit 上抛给 `HomePage.vue`）；口碑 API 全部放 `vue/src/api/biz.js`（`HomePage`/`Dashboard`/`CoachStudents` 调用前加 `typeof fn === 'function'` 防护）；
  - `useAiChatSession.js` / `guestChatStorage.js` 仅在 `actionCards?.length > 0` 时挂载该属性并计入 64KB 预算。
- **本机 Maven 命令**：`cd springboot; mvn -s ../.tools/maven-settings.xml ...`（不得写入代码或脚本）。

## Locked Cross-End JSON Contracts

1. **`AiActionCardVO`**（挂在 `AiChatResponse.actionCards`、`AiMessageView.actionCards`、SSE `complete`/`partial`/`persisted` 帧）：
   - `SCHOOL_COMPARE`: `{ type: "SCHOOL_COMPARE", title, subtitle, schools: [{ schoolId, name, city, priceC1, priceC2, ratingAvg, ratingCount, pros: string[], cons: string[], summary }] }`
   - `APPOINTMENT_PREFILL`: `{ type: "APPOINTMENT_PREFILL", title, subtitle, schoolId, schoolName, defaultCoachId, defaultCoachName, defaultSubjectType: "SUBJECT2"|"SUBJECT3", suggestedTime: "yyyy-MM-dd HH:mm:ss", hasConflict: boolean, conflictReason: string|null, candidateSlots: string[], coaches: [{ coachId, name, isBound: boolean }], defaultRemark }`
   - `SMART_DRILL_LAUNCH`: `{ type: "SMART_DRILL_LAUNCH", title, subtitle, subject: 1|4, mode: "SMART_DRILL", chapter: string|null, questionCount: number, routePath: "/app/mock-exam", buttonLabel }`
2. **`ReviewInsightVO`**（`GET /api/reviews/public/insights?targetType=SCHOOL|COACH&targetId={id}` 返回 `R<ReviewInsightVO>`；`GET /api/reviews/public/insights/batch?targetType=SCHOOL|COACH&ids=1,2` 返回 `R<Map<Long, ReviewInsightVO>>`）：
   - `{ targetType, targetId, status: "READY"|"EMPTY", reviewCount, textReviewCount, avgStars, summaryText, dimensions: [{ key, label, score: number|null, mentionCount }], pros: [{ label, count: number|null }], cons: [{ label, count: number|null }], aiGenerated: boolean, generatedAt }`
3. **`WorkspaceReviewInsightVO`**（`GET /api/reviews/insights/workspace` 与 `POST /api/reviews/insights/workspace/refresh` 返回 `R<WorkspaceReviewInsightVO>`）：
   - `{ primary: ReviewInsightVO, highlightCoaches: [{ coachId, coachName, reviewCount, avgStars, topTags: string[] }], attentionCoaches: [{ coachId, coachName, reviewCount, avgStars, topTags: string[] }], cooldownRemainingSeconds: number }`

## Review Focus

1. **`data_sources_json` 超 16KB 静默降级**：当同一条回复同时带 2 张 `ReviewTrendChart` + `APPOINTMENT_PREFILL`（20 教练）且序列化超过 `16_384` 字符时，`AiHistoryJsonCodec` 必须裁剪/舍弃 `actionCards` 并正常落库，严禁抛 `BusinessException` 导致主对话变 `persist_error`。
2. **并发冷启动写入 `biz_ai_review_insight` 防覆盖**：并发请求命中 `uk_review_insight_target` 时原子 `ON DUPLICATE KEY UPDATE` 零 `DuplicateKeyException`，且同 `source_hash` 的 `ai_generated=0` 绝不覆盖已精炼的 `ai_generated=1`。
3. **未报名学员连续点选不同驾校「一键预填报名」& 游客登录回填**：点 A 驾校后再点 B 驾校，`EnrollmentSection.vue` 必须强覆盖 `form.schoolId` 并重拉 B 校教练；游客点预填后在 `#enroll` 显示预选横幅且点「登录/注册」透传 `enrollSchoolId`。
4. **已报名学员与 B 端不误出 `SCHOOL_COMPARE`、未报名学员不误出 `APPOINTMENT_PREFILL`**：防止触发跨校咨询 403 或无效提交。
5. **口碑刷新 30 秒冷却 vs 限流与单飞锁**：30 秒冷却内返回 `200` + 当前缓存与 `cooldownRemainingSeconds > 0`（零 LLM 调用）；并发多游客访问同驾校只触发 1 次后台 LLM 精炼。

---

## Backend Track (`database/migrations/V20261227*`, `R20261227*`, `springboot/**` — Owner: `pkg2-backend-dev`)

### Task 1: Flyway `V20261227`/`R20261227` 迁移、实体、原子 Upsert Mapper 与迁移契约测试
- Create: `database/migrations/V20261227__ai_review_insight_cache.sql`, `database/migrations/R20261227__ai_review_insight_cache.sql`
- Create: `springboot/src/main/java/com/jiakao/ydt/reviewinsight/entity/BizAiReviewInsight.java`, `springboot/src/main/java/com/jiakao/ydt/reviewinsight/mapper/BizAiReviewInsightMapper.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/YdtApplication.java` (`@MapperScan` add `"com.jiakao.ydt.reviewinsight.mapper"`)
- Modify: `springboot/src/test/java/com/jiakao/ydt/database/FlywayMySqlIntegrationTest.java` (update `18`/`20261227`, `baselineVersion("20261227")` + `V20261228`, add `.target("20261225")` to v20261225 drill, add `v20261227ForwardRollbackAndReapplyDrillOnIsolatedDatabase`)
- Create Test: `springboot/src/test/java/com/jiakao/ydt/reviewinsight/ReviewInsightMigrationContractTest.java`

### Task 2: AI 口碑 5 维词典引擎、LLM 精炼器、单飞缓存服务、事件监听与 Controller
- Create: `ReviewInsightProperties.java`, `InsightTagVO.java`, `InsightDimensionVO.java`, `ReviewInsightVO.java`, `CoachInsightBriefVO.java`, `WorkspaceReviewInsightVO.java`, `ReviewLexiconAnalyzer.java`, `ReviewInsightLlmRefiner.java`, `ReviewInsightService.java`, `ReviewInsightEventListener.java`, `ReviewInsightController.java`
- Modify: `application.yml`, `AiRateLimitProperties.java`, `AiRequestGuard.java` (`checkReviewInsightRefresh`)
- Create Tests: `ReviewLexiconAnalyzerTest.java`, `ReviewInsightServiceTest.java`, `ReviewInsightControllerTest.java`

### Task 3: Action Card 确定性派生引擎（`com.jiakao.ydt.copilot`）
- Create: `CopilotActionProperties.java`, `AiActionCardVO.java`, `HomeChatActionCardDeriver.java`
- Create Test: `HomeChatActionCardDeriverTest.java` (covering `SCHOOL_COMPARE` role guard + budget/C1/C2 filter + review tags; `APPOINTMENT_PREFILL` `"SUBJECT2"`/`"SUBJECT3"` + `sys_user.status=1` + <=20 coaches + conflict/3 slots + unenrolled guard; `SMART_DRILL_LAUNCH` allowlist + guest guard; feature flag off)

### Task 4: HomeChat 侧信道、System Prompt 协同与 `data_sources_json` 持久化全链路
- Modify: `HomeChatReadRepository.java` (`ReadResult` side-channel preserving 3/4-arg ctors), `HomeChatToolExecutor.java`, `HomeChatToolContext.java`, `HomeChatAgentService.java` (keep 4-arg ctor + prompt synergy + derive cards), `AiChatResponse.java`, `AiHistoryJsonCodec.java` (keep 4-arg overload + 16KB safe drop + `readActionCards`), `AiConversationStore.java` (`PersistedExchange` keep 8/7/5/3-arg ctors), `AiConversationChatService.java` (`responseFromPersisted`), `AiMessageView.java` (keep 9/8/6-arg ctors), `AiConversationService.java`
- Create/Extend Tests: `AiHistoryJsonCodecActionCardsTest.java`, extend `HomeChatAgentServiceTest.java` / `AiConversationStoreTest.java`
- Verify: `mvn -s ../.tools/maven-settings.xml test` (0 failures, 0 errors).

---

## Frontend Track (`vue/**` — Owner: `pkg2-frontend-dev`)

### Task 5: 口碑 API 与首页对话 `actionCards` 会话/缓存链路
- Modify: `vue/src/api/biz.js`, `vue/src/features/ai/guestChatStorage.js`, `vue/src/features/ai/useAiChatSession.js`
- Extend Tests: `vue/src/api/biz.test.js`, `vue/src/features/ai/guestChatStorage.test.js`, `vue/src/features/ai/useAiChatSession.test.js`

### Task 6: 对话内 `AiActionCardList.vue` 与 `AiChatPanel.vue` / `HomeAiSection.vue` 集成
- Create: `vue/src/components/ai/AiActionCardList.vue`, `vue/src/components/ai/AiActionCardList.test.js`
- Modify: `vue/src/components/ai/AiChatPanel.vue`, `vue/src/components/home/HomeAiSection.vue`
- Extend Tests: `vue/src/components/ai/AiChatPanel.test.js`

### Task 7: 纯 SVG/CSS `ReviewInsightCard.vue` 与首页榜单/详情/预填报名闭环
- Create: `vue/src/components/review/ReviewInsightCard.vue`, `vue/src/components/review/ReviewInsightCard.test.js`
- Modify: `vue/src/views/HomePage.vue`, `vue/src/components/home/EnrollmentSection.vue`, `vue/src/components/home/SchoolDiscoverySection.vue`
- Extend Tests: `vue/src/views/HomePage.test.js`, `vue/src/components/home/EnrollmentSection.test.js`, `vue/src/components/home/SchoolDiscoverySection.test.js`

### Task 8: 工作台 `Dashboard.vue` 与 `CoachStudents.vue` 口碑洞察集成与全量构建
- Modify: `vue/src/views/Dashboard.vue`, `vue/src/views/teaching/CoachStudents.vue`
- Extend Tests: `vue/src/views/Dashboard.test.js`, `vue/src/views/teaching/CoachStudents.test.js`
- Verify: `npm.cmd test` (`vitest run`) & `npx.cmd vite build` (100% green, `vue/package.json` 0 diff).

---

## Verification Track (Owner: `pkg2-qa-reviewer` + Coordinator)

### Task 9: 整分支代码审查、MySQL 8 实库 18 版本迁移演练、全量测试打包、证据落盘与主干合并
- Whole-branch QA audit of `git diff main` across `database/`, `springboot/`, `vue/`
- Fix all P0/P1 findings with regression tests
- Run `mvn test`, `mvn package -DskipTests`, MySQL 8 `FlywayMySqlIntegrationTest` (and sync local `jiakao_yidiantong` to `V20261227`), `npm.cmd test`, `npx.cmd vite build`
- Write `docs/superpowers/evidence/2026-12-26-pkg2-ai-copilot-actions-and-review-insights-verification.md`, update `AGENTS.md` & `CODEBUDDY.md`, commit, merge `--no-ff` to `main`, tag `post-pkg2-ai-copilot-actions-review-insights`, push `origin`.
