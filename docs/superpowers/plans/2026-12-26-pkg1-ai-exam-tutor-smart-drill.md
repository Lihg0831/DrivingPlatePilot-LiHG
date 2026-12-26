# 包 1：刷题、错题与复盘 AI 闭环实施计划

> **For agentic workers:** Follow strict TDD (failing test first -> minimal implementation -> green test). Backend (`springboot/**`) and Frontend (`vue/**`) tracks have strictly disjoint file ownership and run in parallel against the locked interfaces below.

**Goal:** 在刷题、错题本与交卷复盘全链路落地单题 AI 错因定向讲题/口诀/3 轮追问、双引擎 AI 靶向举一反三组卷（含学员 Agent 一键开练闭环）以及交卷 10 秒失分归因与变体巩固。

**Architecture:** 后端新建独立包 `com.jiakao.ydt.examai` 复用现有 `HomeChatModelResolver`（`HOME_CHAT`）、`RagSearchService`/`EmbeddingClient`/`RagVectorStore`（带批量向量化与 60s 熔断降级词项相似度）、`AiRequestGuard` 与 `ChatIdentityResolver.extractClientIp`；在 `MockExamService` 加性扩展 `SMART_DRILL` 模式（`biz_mock_exam_session.mode` 实为 `varchar(16)`，零 DDL）；前端在既有模考与错题组件中无侵入嵌入流式讲题折叠卡片与纯 SVG 归因卡片。

**Tech Stack:** Spring Boot 3.5.16, Spring AI 1.1.2, Spring AI Alibaba 1.1.2.4, MyBatis-Plus, Vue 3.5, Tailwind v4, Vitest, JUnit 5 / Mockito / MockMvc.

**Spec:** `docs/superpowers/specs/2026-12-26-pkg1-ai-exam-tutor-smart-drill-design.md` (v1.1, Approved)

## Global Constraints

- 零数据库 DDL 迁移；不改动 `golden/v1/`、`agent-graphs.yml`、`BizAiMessage`、`HomeChatToolCatalog`（13 工具）、`MainLayout` 4 组菜单、`vue/package.json`（零新增重型依赖）。
- 既有构造器与单元测试零破坏：`QuestionController` 保留 2 参/3 参构造器重载；`MockStartResponse` 保留 3 参/4 参构造器；`ExamFeedback.vue` 保持 `.retry-button` 为首个 `<button>`；`ExamResult.vue` 保持 `.result-actions button[0]/[1]` 为 `restart`/`close` 且 `ExamResultAiReviewCard` 在无 Pinia / 未传 `reviewEnabled` 时静默不发请求；`MockExamSetup.vue` 保持 `RANDOM`/`SEQUENTIAL` 预设 `[10, 20, 50]` 且非 `SMART_DRILL` 不 emit `chapter`。
- 本机 Maven 命令：`cd springboot; mvn -s ../.tools/maven-settings.xml ...`（不得写入代码或脚本）。
- 安全底线：实战模拟 `ACTIVE` 严禁 AI 讲题（零无 `sessionId` 公开后门）；`similarQuestions` 严禁含 `answer`/`analysis`；SSE 校验异常统一通过 `event: error` 输出防 `406 Not Acceptable`。

## Review Focus

1. **推理模型流式输出跨 chunk `<think>...</think>` 截断**：当 `<think>` 或 `</think>` 标签被拆在两个 chunk 边界（如 `"<thi"` + `"nk>推理</th"` + `"ink>正文"`）时，`StreamingThinkTagFilter` 必须正确剥离且不把残余标签泄入前端或热缓存。
2. **非学员角色（`COACH`/`SCHOOL`/`ADMIN`）在首页 `ExamHub` 试刷**：组件 `guest=true` 但 `store.token` 仍存在，前端必须按 `props.guest` 走 `/public` 且跳过 `Authorization` 头，防止误打 `STUDENT` 端点拿 403。
3. **本地未启 Milvus / 未配模型 Key / 关闭 `ai.exam-tutor.enabled`**：首次超时/报错后 60s 熔断生效，单题讲题与交卷归因均不阻塞、不 500、返回高质量确定性中文结果。
4. **`<KeepAlive>` 下从 Agent 或错题本携新参数重进 `/app/mock-exam`**：已有 `RESULT` 自动重置进入新配置/自动开练，已有 `ACTIVE` 走 `requestAbandon()` 确认；启动 `SMART_DRILL` 强制清零 `wrongBook:false, boundaryMode:null` 防错题本串台。
5. **游客做满 44 分钟模拟考交卷后复盘**：`GuestSessionStore` 对 `SUBMITTED` 会话保留至 `max(expiresAt, submittedAt + 30m)`，交卷后 25 分钟内点 AI 讲题与交卷归因均稳定成功。

---

## Backend Track (`springboot/**` — Owner: `backend-dev`)

### Task 1: 配置属性、限流守卫、流式 `<think>` 剥离器与 Redis Hash / 本地 LRU 热点缓存

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/examai/config/ExamAiProperties.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/examai/service/StreamingThinkTagFilter.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/examai/service/QuestionTutorCache.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/config/AiRateLimitProperties.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/ai/AiRequestGuard.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/controller/QuestionController.java`
- Modify: `springboot/src/main/resources/application.yml`
- Test: `springboot/src/test/java/com/jiakao/ydt/examai/service/StreamingThinkTagFilterTest.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/examai/service/QuestionTutorCacheTest.java`

**Interfaces:**
- Produces:
  - `ExamAiProperties` (`@ConfigurationProperties(prefix = "ai.exam-tutor")`: `enabled=true`, `maxFollowUpTurns=3`, `streamTimeoutMs=45000`, `reviewTimeoutMs=6000`, `metaRagTimeoutMs=1500`, `similarVectorTimeoutMs=2500`, `vectorCircuitCooldownSeconds=60`, `cacheEnabled=true`, `cacheMaxEntries=1000`, `cacheTtlHours=24`)
  - `StreamingThinkTagFilter`: `String accept(String chunk)`, `String flush()`
  - `QuestionTutorCache`: `Optional<String> get(Long questionId, String normalizedAnswer)`, `void put(Long questionId, String normalizedAnswer, String markdown)`, `void evictByQuestionId(Long questionId)` (Redis Hash `tutor:v1:q:{questionId}` -> field `normalizedAnswerOrNONE` TTL 24h; local bounded LRU max 1000 TTL 24h fallback when `StringRedisTemplate` absent/unavailable)
  - `AiRequestGuard`: `checkExamTutor(SecurityUser user, String clientIp)`, `checkExamReview(SecurityUser user, String clientIp)`, `checkGuestSmartDrill(String clientIp)`

- [ ] **Step 1**: Write failing tests in `StreamingThinkTagFilterTest` (split `<think>`/`</think>` across chunk boundaries, normal text passthrough, unclosed `<think>`) and `QuestionTutorCacheTest` (put/get hit, `evictByQuestionId` removes all answer branches for that question, TTL expiry, LRU cap eviction, and `QuestionController.update/delete` triggers `evictByQuestionId` while 2-arg/3-arg constructors keep compiling).
- [ ] **Step 2**: Implement `ExamAiProperties`, `StreamingThinkTagFilter`, `QuestionTutorCache`, `AiRateLimitProperties`/`AiRequestGuard` additions, `application.yml` defaults, and `QuestionController` optional `ObjectProvider<QuestionTutorCache>` injection (preserving existing 2-arg and 3-arg constructors!).
- [ ] **Step 3**: Run `mvn -s ../.tools/maven-settings.xml test -Dtest=StreamingThinkTagFilterTest,QuestionTutorCacheTest,QuestionControllerP1Test,QuestionIndexSyncLinkageTest` -> PASS.

---

### Task 2: 双引擎相似题检索（批量 Embedding + 60s 熔断 + 词项降级）与 `SMART_DRILL` 靶向组卷 + 学员章节接口

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/examai/dto/SimilarQuestionPreviewVO.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/examai/dto/SmartDrillPlanVO.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/examai/service/QuestionSimilarityService.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/examai/service/SmartDrillAssembler.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/dto/MockStartRequest.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/dto/MockStartResponse.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/dto/QuestionExamVO.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/service/MockExamService.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/controller/MockExamController.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/examai/service/QuestionSimilarityServiceTest.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/examai/service/SmartDrillAssemblerTest.java`

**Interfaces:**
- Produces:
  - `QuestionSimilarityService.findSimilar(Integer subject, List<BizQuestion> seeds, Set<Long> excludeIds, int limit, boolean allowVector, long timeoutMs)` -> `List<SimilarMatch>` (`BizQuestion question`, `double score`, `String matchSource` = `"VECTOR"` | `"CHAPTER_LEXICAL"`, `Long seedQuestionId`); `SimilarQuestionPreviewVO(Long id, String title, String chapter, Integer subject, String matchSource)` (NO `answer`, NO `analysis`).
  - `SmartDrillAssembler.assemble(Long userId, MockStartRequest req, List<BizQuestion> subjectPool, boolean allowVector)` -> `SmartDrillSelection(List<QuestionExamVO> items, SmartDrillPlanVO plan)`
  - `MockExamController`: `GET /mock-exams/chapters?subject=1|4` (`@PreAuthorize("hasRole('STUDENT')")`), normalized deduplicated sorted chapters; `POST /mock-exams/public/start` checks IP rate-limit + non-empty `seedQuestionIds` for `SMART_DRILL`.
  - `MockExamService`:
    - `start()` supports `mode="SMART_DRILL"`, rejects `wrongBook && SMART_DRILL` (`400 EXAM_MODE_INVALID`), rejects guest `SMART_DRILL` without `seedQuestionIds` (`400 EXAM_FORBIDDEN`), clamps `questionCount > 50` to `50` (default `15`), persists `mode="SMART_DRILL"` in `biz_mock_exam_session` and sets `drillPlan` on `MockStartResponse`.
    - `check()` allows `"SMART_DRILL"` alongside `"RANDOM"` and `"SEQUENTIAL"`.
    - `GuestSessionStore.purge(now)` retains `SUBMITTED` sessions until `max(expiresAt, submittedAt.plusMinutes(30))`.
    - `validateTutorAccess(SecurityUser user, String sourceContext, String sessionId, Long examId, Long questionId)` and `loadSubmittedGuestSession(String sessionId)` for Tasks 3 & 4.

- [ ] **Step 1**: Write failing tests in `QuestionSimilarityServiceTest` (batch `embed(List<String>)` single call + `minScore` filter, timeout/error triggers 60s circuit breaker falling back to `CHAPTER_LEXICAL`, `allowVector=false` skips embedding) and `SmartDrillAssemblerTest` (40/40/20 weighting, `seedQuestionIds` 60/40 mode, zero-wrong-book cold start, `chapter` filter, `drillTag`/`drillReason` populated, `MockExamService.check()` allows `SMART_DRILL`, `wrongBook && SMART_DRILL` rejected, guest `SUBMITTED` retained 30m).
- [ ] **Step 2**: Implement DTOs, `QuestionSimilarityService`, `SmartDrillAssembler`, and additive updates to `MockExamService` & `MockExamController` (preserving existing constructor overloads on `MockExamService` and `MockStartResponse`).
- [ ] **Step 3**: Run `mvn -s ../.tools/maven-settings.xml test -Dtest=QuestionSimilarityServiceTest,SmartDrillAssemblerTest,MockExamSessionTest,MockExamControllerContractTest` -> PASS.

---

### Task 3: 单题 AI 错因定向讲题与 3 轮轻量追问 SSE 服务（`QuestionTutorService`）

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/examai/dto/QuestionTutorRequest.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/examai/dto/QuestionTutorMetaVO.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/examai/service/QuestionTutorService.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/examai/service/QuestionTutorServiceTest.java`

**Interfaces:**
- Consumes: `HomeChatModelResolver`, `QuestionQueryService`, `MockExamService.validateTutorAccess`, `QuestionSimilarityService`, `QuestionTutorCache`, `StreamingThinkTagFilter`, `ObjectProvider<RagSearchService>`, `ExamAiProperties`.
- Produces:
  - `QuestionTutorService.streamTutor(SecurityUser user, boolean publicEndpoint, QuestionTutorRequest req, Consumer<SseFrame> sink, AtomicBoolean cancelled)` where `SseFrame(String event, Object data)` emits `meta` -> `delta`... -> `done` (or `error` if validation/anti-cheat fails).

- [ ] **Step 1**: Write failing tests in `QuestionTutorServiceTest`:
  - First round emits `meta` (with RAG evidence + answer-free `similarQuestions`) then `delta` chunks (with `DASHSCOPE_NATIVE` `incrementalOutput=true` and `<think>` stripped) then `done(cached=false, degraded=false)` and writes to cache;
  - Cache hit skips LLM completely and emits `meta(cacheHit=true)` + `delta` + `done(cached=true)`;
  - Follow-up turn (<= 3) works and `> 3` returns business error;
  - Anti-cheat blocks active `SIMULATION` question with `EXAM_TUTOR_FORBIDDEN_DURING_SIMULATION` (even on public endpoint with STUDENT JWT, and guest `EXAM_RESULT` requires valid `SUBMITTED` `sessionId`);
  - Disabled flag / model 400 / timeout / missing key gracefully emits deterministic Chinese fallback `delta` + `done(degraded=true)`.
- [ ] **Step 2**: Implement `QuestionTutorRequest`, `QuestionTutorMetaVO`, `QuestionTutorService` (using `Duration.ofSeconds(45)`, `enable_thinking=false` + 400 fallback + `CountDownLatch.await + sub.dispose()`, 1500ms bounded `meta` RAG/similarity lookup, PII redaction via `RoleAgentSensitiveDataPolicy.redactModelText`).
- [ ] **Step 3**: Run `mvn -s ../.tools/maven-settings.xml test -Dtest=QuestionTutorServiceTest` -> PASS.

---

### Task 4: 交卷 10 秒失分归因服务（`ExamResultReviewService`）与 `ExamAiController` + `SecurityConfig`

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/examai/dto/ExamReviewRequest.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/examai/dto/ExamReviewSummaryVO.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/examai/service/ExamResultReviewService.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/examai/controller/ExamAiController.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/config/SecurityConfig.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/examai/service/ExamResultReviewServiceTest.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/examai/controller/ExamAiControllerTest.java`

**Interfaces:**
- Produces HTTP APIs:
  - `POST /ai/exam-tutor/stream` (`@PreAuthorize("hasRole('STUDENT')")`, `produces = text/event-stream`)
  - `POST /ai/exam-tutor/public/stream` (`permitAll`, `produces = text/event-stream`, IP rate limit via `ChatIdentityResolver.extractClientIp`)
  - `POST /ai/exam-review` (`@PreAuthorize("hasRole('STUDENT')")`, returns `R<ExamReviewSummaryVO>`)
  - `POST /ai/exam-review/public` (`permitAll`, returns `R<ExamReviewSummaryVO>`, IP rate limit)
  - Note: SSE endpoints catch `BusinessException` before emitting and send single `event: error` frame (`{code, errorCode, message}`) + `complete()` to prevent HTTP `406 Not Acceptable`.

- [ ] **Step 1**: Write failing tests in `ExamResultReviewServiceTest` (logged-in `examId` ownership & full chapter/qType breakdown, guest `sessionId` `SUBMITTED` validation & unforgeable `totalInExam`/`wrongRate`, perfect score 0 LLM, 6s timeout / model error deterministic fallback with `aiDegraded=true`, `recommendedDrill` payload) and `ExamAiControllerTest` (SSE `meta`/`delta`/`done`, validation error emitted as SSE `event: error` instead of 406, public rate limit & security rules).
- [ ] **Step 2**: Implement `ExamReviewRequest`, `ExamReviewSummaryVO`, `ExamResultReviewService`, `ExamAiController`, and update `SecurityConfig` (`permitAll` on `/ai/exam-tutor/public/stream` and `/ai/exam-review/public`).
- [ ] **Step 3**: Run `mvn -s ../.tools/maven-settings.xml test -Dtest=ExamResultReviewServiceTest,ExamAiControllerTest,SecurityConfig*Test` -> PASS.

---

### Task 5: 学员 Agent v2 看板「按今日方案 AI 靶向开练」联动

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/dashboard/BusinessDashboardView.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/dashboard/BusinessDashboardAssembler.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/agent/StudentDashboardV2AndWrongBookChapterTest.java`

**Interfaces:**
- Produces:
  - `BusinessDashboardView.ALLOWED_ACTION_QUERY_KEYS` adds `"count"`.
  - `BusinessDashboardAssembler.assembleStudentV2`: when `wrongCount > 0`, first `quickAction` is `ActionRoute("/app/mock-exam", {subject, mode:"smart-drill", count: clamp(budget.dailyTotalQuestions(), 10, 30), [chapter: highlights.get(0).title() if non-blank]}, "按今日方案 AI 靶向开练")`; when `wrongCount == 0`, keeps single `"开始全真模拟"` button unchanged.

- [ ] **Step 1**: Update `StudentDashboardV2AndWrongBookChapterTest` assertions for the upgraded `smart-drill` quickAction (and add test verifying `count` allowlist and `wrongCount == 0` unchanged).
- [ ] **Step 2**: Implement changes in `BusinessDashboardView` and `BusinessDashboardAssembler`.
- [ ] **Step 3**: Run `mvn -s ../.tools/maven-settings.xml test -Dtest=StudentDashboardV2AndWrongBookChapterTest,BusinessDashboardAssemblerTest` -> PASS, then run full backend `mvn -s ../.tools/maven-settings.xml test`.

---

## Frontend Track (`vue/**` — Owner: `frontend-dev`)

### Task 6: 前端 API 层、SSE 容错加固与 `dashboardFallback.js` 白名单同步

**Files:**
- Modify: `vue/src/features/ai/sseClient.js`
- Modify: `vue/src/api/request.js`
- Modify: `vue/src/api/ai.js`
- Modify: `vue/src/api/biz.js`
- Modify: `vue/src/components/ai/dashboard/dashboardFallback.js`
- Test: `vue/src/features/ai/sseClient.test.js` (create or extend existing)
- Test: `vue/src/components/ai/dashboard/dashboardFallback.test.js` (extend existing)

**Interfaces:**
- Consumes: Backend APIs from Tasks 2, 3, 4.
- Produces:
  - `consumeSse`: detects `Content-Type: application/json` response on HTTP 200 and throws envelope `body.message` (with `body.code`) instead of hanging/failing as incomplete SSE.
  - `streamExamQuestionTutor(payload, { guest, onEvent, signal })`: routes to `/api/ai/exam-tutor/public/stream` when `guest` is true (NO `Authorization` header!), `/api/ai/exam-tutor/stream` when `guest` is false (with Bearer); passes `{ terminalEvents: ['done'] }` to `consumeSse`.
  - `fetchExamResultReview(payload, { guest, signal })`: routes to `/ai/exam-review/public` (`skipAuth: true`) when `guest` is true, `/ai/exam-review` when false.
  - `request.js`: adds `/ai/exam-tutor/public/` and `/ai/exam-review/public` to `STRICTLY_PUBLIC_PREFIXES`.
  - `mockExamChapters(subject)`: calls `GET /mock-exams/chapters` with `{ params: { subject } }`.
  - `dashboardFallback.js`: `ALLOWED_ACTION_QUERY_KEYS` adds `'count'`.

- [ ] **Step 1**: Write failing tests verifying JSON-envelope detection in `consumeSse`, `guest=true` strips Bearer even when `store.token` exists, `terminalEvents: ['done']`, and `count` preserved by `normalizeActionRoute`.
- [ ] **Step 2**: Implement changes in `sseClient.js`, `request.js`, `ai.js`, `biz.js`, `dashboardFallback.js`.
- [ ] **Step 3**: Run targeted Vitest specs -> PASS.

---

### Task 7: 单题 AI 讲题折叠卡片组件（`QuestionAiTutorDrawer.vue`）

**Files:**
- Create: `vue/src/components/mock/QuestionAiTutorDrawer.vue`
- Test: `vue/src/components/mock/QuestionAiTutorDrawer.test.js`

**Interfaces:**
- Props: `question` (Object), `userAnswer` (String|Array), `sourceContext` (`'PRACTICE_FEEDBACK' | 'EXAM_RESULT' | 'WRONG_BOOK'`), `sessionId` (String), `examId` (Number|null), `guest` (Boolean), `identityKey` (String|Number), `open` (Boolean).
- Emits: `update:open`, `practice-similar` (payload: `{ subject, seedQuestionIds: [question.id], questionCount: 10 }`).
- Behavior:
  - Auto-streams on first open; renders `meta` (cache badge, RAG evidence collapsible chips, 2–3 `similarQuestions` preview chips), streamed Markdown via `safeMarkdown.js`, stop/regenerate controls, and <= 3 follow-up turns input.
  - `sourceContext === 'PRACTICE_FEEDBACK'` hides the "练这些相似题" button (preview chips only); `EXAM_RESULT` & `WRONG_BOOK` emit `practice-similar`.
  - Consumes `var(--exam-*)` tokens (works cleanly in light `ExamHub` modal & dark `.ws-root`).
  - Aborts active `AbortController` immediately on `question.id` change, `identityKey` change, close, `onDeactivated`, or `onBeforeUnmount`.

- [ ] **Step 1**: Write failing tests in `QuestionAiTutorDrawer.test.js` (SSE `meta`+`delta`+`done` rendering, 3-turn follow-up cap, abort on question change / unmount, `PRACTICE_FEEDBACK` hides jump CTA while `EXAM_RESULT`/`WRONG_BOOK` emits `practice-similar`, SSE `error` display).
- [ ] **Step 2**: Implement `QuestionAiTutorDrawer.vue`.
- [ ] **Step 3**: Run `npx vitest run src/components/mock/QuestionAiTutorDrawer.test.js` -> PASS.

---

### Task 8: 交卷 10 秒失分归因卡组件（`ExamResultAiReviewCard.vue`）

**Files:**
- Create: `vue/src/components/mock/ExamResultAiReviewCard.vue`
- Test: `vue/src/components/mock/ExamResultAiReviewCard.test.js`

**Interfaces:**
- Props: `result` (Object), `sessionId` (String), `subject` (Number|null), `guest` (Boolean), `identityKey` (String|Number), `reviewEnabled` (Boolean, default `false` so legacy standalone `ExamResult.test.js` without Pinia/mocks never fires unexpected API calls!).
- Emits: `start-targeted-drill` (payload: `{ subject, mode: 'SMART_DRILL', questionCount: 10, seedQuestionIds, focusChapters }`).
- Behavior:
  - When `reviewEnabled` is true and (`result?.id` or (`guest && sessionId`)), calls `fetchExamResultReview` with `AbortController`; renders skeleton -> pure SVG horizontal chapter wrong-count bar chart + qType/pace pills + AI summary text + inside-card CTA button (when `wrongCount > 0`); degrades gracefully on network error without breaking result page; consumes `var(--exam-*)` tokens.

- [ ] **Step 1**: Write failing tests in `ExamResultAiReviewCard.test.js` (reviewEnabled=false skips API, logged-in `examId` & guest `sessionId` fetch paths, pure SVG bars rendered, perfect score hides drill CTA, wrongCount > 0 emits `start-targeted-drill`, network failure falls back gracefully).
- [ ] **Step 2**: Implement `ExamResultAiReviewCard.vue`.
- [ ] **Step 3**: Run `npx vitest run src/components/mock/ExamResultAiReviewCard.test.js` -> PASS.

---

### Task 9: 模考会话核心、答题反馈、交卷复盘与首页 `ExamHub` 闭环改造

**Files:**
- Modify: `vue/src/features/mock/useMockExamSession.js`
- Modify: `vue/src/components/mock/MockExamSetup.vue`
- Modify: `vue/src/components/mock/ExamWorkspace.vue`
- Modify: `vue/src/components/mock/ExamQuestion.vue`
- Modify: `vue/src/components/mock/ExamFeedback.vue`
- Modify: `vue/src/components/mock/ExamResult.vue`
- Modify: `vue/src/components/MockExamPanel.vue`
- Modify: `vue/src/components/home/ExamHub.vue`
- Test: Extend `vue/src/components/mock/ExamFeedback.test.js`, `ExamResult.test.js`, `MockExamSetup.test.js`, `MockExamPanel.test.js`, `useMockExamSession.test.js`, `ExamHub.integration.test.js`.

**Interfaces & Compatibility Guardrails:**
- `useMockExamSession.js`: `MODES` adds `'SMART_DRILL'`; stores `state.drillPlan`; conditionally includes `chapter` / `seedQuestionIds` ONLY when non-empty (preserves exact `.toEqual` tests); forces `wrongBook = false, boundaryMode = null` when `mode === 'SMART_DRILL'`.
- `MockExamSetup.vue`: adds `:guest` (default `false`) and `:chapters` (default `[]`) props; shows `AI 靶向特训` (`value="SMART_DRILL"`) ONLY when `!guest && !localWrongBook`; sets count `15`, `:max="50"`, presets `[10, 15, 20, 30]` and optional chapter select ONLY in `SMART_DRILL` (`RANDOM`/`SEQUENTIAL` presets remain `[10, 20, 50]`); never emits empty `chapter`; preserves single-column `.setup-form`.
- `ExamFeedback.vue`: keeps `.retry-button` as the FIRST `<button>`, places `✨ AI 秒懂解析` AFTER it (only when `allowTutor !== false`), and mounts `QuestionAiTutorDrawer`.
- `ExamWorkspace.vue` & `ExamQuestion.vue`: adds `SMART_DRILL: 'AI 靶向特训'` to `modeLabel`, renders `drillPlan` banner, passes `guest`, `sessionId`, `allowTutor = state.startedMode !== 'SIMULATION'`, `identityKey`; renders `question.drillTag` + `question.drillReason` badge above title.
- `ExamResult.vue`: passes `reviewEnabled`, `guest`, `sessionId`, `subject`, `identityKey` to `ExamResultAiReviewCard` (outside `.result-actions`!) and adds per-wrong-question `✨ AI 秒懂解析` toggle (`sourceContext="EXAM_RESULT"`); forwards `@start-targeted-drill` & `@practice-similar`.
- `MockExamPanel.vue`: passes `guest`, `sessionId`, `subject`, `identityKey`, `reviewEnabled: true` to `ExamWorkspace`/`ExamResult`; handles `@start-targeted-drill` and `@practice-similar` by directly calling `session.start({ subject, mode: 'SMART_DRILL', seedQuestionIds, questionCount: 10, wrongBook: false, boundaryMode: null })` and emitting `mode-change` so `ExamHub.vue` updates its dialog title dynamically.
- `ExamHub.vue`: extends `normalizeMode` for `'SMART_DRILL'`, updates `dialogTitle` to `${subjectName} AI 靶向巩固` when active mode switches to `'SMART_DRILL'`.

- [ ] **Step 1**: Write/extend failing frontend unit tests covering `SMART_DRILL` setup & start payload, `ExamFeedback` tutor toggle after retry button, `ExamWorkspace` simulation hides tutor, `ExamResult` review card + per-wrong tutor + in-place targeted drill, and `ExamHub` dynamic title update.
- [ ] **Step 2**: Implement changes across all 8 files while verifying zero breakage of existing assertions.
- [ ] **Step 3**: Run Vitest on all `mock/` and `ExamHub` tests -> PASS.

---

### Task 10: 工作台 `/app/mock-exam` 路由联动（Agent + 错题本）与 `WrongBook.vue` AI 讲题/举一反三

**Files:**
- Modify: `vue/src/views/mock/MockExam.vue`
- Modify: `vue/src/views/mock/WrongBook.vue`
- Test: `vue/src/views/mock/MockExam.test.js`
- Test: `vue/src/views/mock/WrongBook.test.js`

**Interfaces:**
- `MockExam.vue`: when `route.path === '/app/mock-exam'`, parses `mode=smart-drill`, `chapter`, `count`, `seedIds` (comma-separated numeric IDs), `autoStart=1`:
  - Without `seedIds` (Agent jump): pre-fills `MockExamSetup` (`mode: 'SMART_DRILL'`, `chapter`, `questionCount`);
  - With `seedIds` + `autoStart=1` (WrongBook jump): triggers `panelRef.startTargetedDrill(...)` and calls `router.replace` to clear one-shot `seedIds`/`autoStart` params;
  - On `<KeepAlive>` re-activation with new query: auto-resets if panel is in `RESULT`, prompts `panelRef.requestAbandon()` if `ACTIVE`.
  - Lazy-loads student chapters via `mockExamChapters(subject)` and passes to `MockExamPanel` -> `MockExamSetup`.
- `WrongBook.vue`: inside expanded detail card, adds **`✨ AI 秒懂解析`** (mounts `QuestionAiTutorDrawer` with `sourceContext="WRONG_BOOK"`, `guest=false`, `identityKey`) and **`🎯 举一反三练 10 题`** (pushes `/app/mock-exam?subject=X&mode=smart-drill&seedIds=QID&count=10&autoStart=1`).

- [ ] **Step 1**: Write failing tests in `MockExam.test.js` (Agent `smart-drill` query prefill, `seedIds` + `autoStart=1` launch & query cleanup, `<KeepAlive>` isolation) and `WrongBook.test.js` (AI tutor toggle + `举一反三练 10 题` route jump).
- [ ] **Step 2**: Implement changes in `MockExam.vue` and `WrongBook.vue`.
- [ ] **Step 3**: Run full frontend `npm test` and `npx vite build` -> PASS.

---

## Verification Track (Owner: `qa-reviewer` + Coordinator)

### Task 11: 整分支代码审查、全量回归门禁、证据落盘与主干合并

- [ ] **Step 1**: Fresh `qa-reviewer` reviews full `git diff main` against every AC (`AC-P1-01`–`AC-P1-12`), Global Constraints, and Review Focus items; coordinator fixes any real issues found.
- [ ] **Step 2**: Run full verification commands:
  - Backend: `mvn -s ../.tools/maven-settings.xml test` & `mvn -s ../.tools/maven-settings.xml package -DskipTests`
  - Frontend: `npm test` & `npx vite build`
  - Locked-contract checks: `git diff main -- vue/package.json springboot/src/main/resources/agent-graphs.yml` (0 diff), `HomeChatToolCatalog` (13 tools), `BizAiMessage` (0 diff).
- [ ] **Step 3**: Write `docs/superpowers/evidence/2026-12-26-pkg1-ai-exam-tutor-smart-drill-verification.md`, update `AGENTS.md` and `CODEBUDDY.md`, commit, merge `--no-ff` into `main`, tag `post-pkg1-ai-exam-tutor-smart-drill`, and report full evidence to user.
