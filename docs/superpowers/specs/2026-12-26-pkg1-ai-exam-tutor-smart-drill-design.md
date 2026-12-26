# 包 1：刷题、错题与复盘 AI 闭环详细设计（v1.1）

- **日期**：2026-12-26
- **所属总规划**：[2026-12-26-ai-ux-empowerment-roadmap.md](2026-12-26-ai-ux-empowerment-roadmap.md)
- **开发分支规划**：`feat/ai-exam-tutor-and-smart-drill`（设计分支：`docs/ai-ux-roadmap-and-pkg1-design`）
- **覆盖条目**：`#1` 单题 AI 错因定向讲题/口诀/追问、`#2` 双引擎 AI 靶向举一反三组卷 + 学员 Agent 一键开练、`#3` 交卷 10 秒即时失分归因与变体巩固
- **主要受益角色**：学员（`STUDENT`，核心高光）、游客（`GUEST`，首页试做可体验 AI 讲题与交卷归因）
- **数据库迁移**：**零 DDL（无需 Flyway 迁移，`biz_mock_exam_session.mode` 实为 `varchar(16)`，原生容纳 11 字符 `SMART_DRILL`）**
- **状态**：待负责人终审（Design Doc v1.1，已完成内部源码契约与可实施性双轮评审修订）

---

## 1. 背景与设计意图（Why）

当前学员最高频使用的理论备考链路——[MockExam.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/views/mock/MockExam.vue)、[MockExamPanel.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/components/MockExamPanel.vue)、[WrongBook.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/views/mock/WrongBook.vue)——仍停留在传统静态刷题阶段，存在三处核心体验断层：

1. **答错只能看干瘪静态解析**：[ExamFeedback.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/components/mock/ExamFeedback.vue) 与 [WrongBook.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/views/mock/WrongBook.vue) 只回显 `question.analysis`（部分题目为空或仅一句话），没有针对学员实际误选干扰项的定向纠偏、缺少速记口诀，也不能在题内追问。
2. **刷题模式机械、与学员 Agent 诊断脱节**：[MockExamSetup.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/components/mock/MockExamSetup.vue) 与 [MockExamService.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/service/MockExamService.java) 仅支持随机/顺序/实战模拟/全量错题，不支持按薄弱章节或错题语义相似变体组卷；学员 Agent v2 算出的薄弱章节和每日题量预算，跳过来后还要人工重新配置。
3. **交卷后缺乏即时复盘与闭环行动**：[ExamResult.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/components/mock/ExamResult.vue) 交卷后只列总分与冗长逐题明细，学员不能在 10 秒内看清“本次到底丢分在哪个章节、哪种题型、答题是否太赶”，也无法一键针对本场错题刷一组相似变体巩固。

包 1 的目标是将 AI **无缝嵌进刷题、错题与交卷的每一个当下瞬间**：不离开刷题心流、不增加模型配置复杂度、零破坏性变更，同时守住实战模拟防作弊与优雅降级红线。

---

## 2. 目标、非目标与反目标

### 2.1 目标（Goals）
1. **单题 AI 秒懂讲题与轻量追问（`#1`）**：在练习判题反馈区（`ExamFeedback.vue`）、交卷逐题复盘区（`ExamResult.vue`）和错题本展开区（`WrongBook.vue`）内嵌「AI 秒懂解析」折叠卡片——后端先 0-LLM 返回结构化首帧（错因对比 + RAG 交规证据 + 2–3 道同类相似题预览），同时通过 SSE 流式输出**定向纠偏、速记口诀与易混对比**，并支持在题内围绕本题继续追问最多 3 轮；首轮讲题支持按 `(questionId, normalizedWrongAnswer)` 热缓存，热门错题秒开。
2. **双引擎 AI 靶向举一反三组卷与 Agent 闭环（`#2`）**：在 `MockStartRequest` 加性扩展 `mode = "SMART_DRILL"`（兼容可选 `chapter` 与 `seedQuestionIds`），服务端 0-LLM 按 **40% 顽固/久未复习错题 + 40% 相似变体题（Milvus 优先 + 60s 熔断，不可用自动降级章节/词项相似度）+ 20% 收藏/标记/薄弱章节未练题** 智能组卷，并在答题顶栏展示 `drillPlan` 摘要条及每题的 `drillTag` / `drillReason`；打通学员 Agent v2 看板「按今日方案 AI 靶向开练」直达 `SMART_DRILL`。
3. **交卷 10 秒失分归因与变体巩固（`#3`）**：在 `ExamResult.vue` 顶部新增「本场失分归因卡片」，先呈现服务端确定性统计（章节失分纯 SVG 横向条形图、题型失分率、平均每题耗时节奏），再以 6 秒硬超时异步补充 2–3 句大白话 AI 点评；失分不为 0 时在卡片内提供 **「针对本场失分考点再来 10 题变体巩固」** 按钮原地启动 `SMART_DRILL`。
4. **游客与首页非学员角色友好体验**：首页 `ExamHub` 试做练习/模考提交后，统一以组件 `guest` 属性走 `/public` 公开路由（受可靠 IP 限流与严格 `sessionId` 防作弊门禁保护，不落库），游客及在首页试做的教练/驾校/管理员均可零报错体验 AI 讲题、交卷归因与基于本场错题的相似变体巩固。

### 2.2 非目标（Non-Goals）
- **不做独立聊天会话持久化**：单题 AI 讲题与追问仅保留在当前前端组件会话内（最多 3 轮），不写入 `biz_ai_conversation` / `biz_ai_message`。
- **不新增模型作用域与前端重型依赖**：复用 `HomeChatModelResolver`（`HOME_CHAT > GLOBAL > dashscope.chat.*`）与 `RAG_EMBEDDING`；前端图表全部纯 SVG/CSS，`vue/package.json` 零新增依赖。
- **不改造题库数据表与历史模考表结构**：包 1 严格零 DDL；不修改 `golden/v1/` 与 `agent-graphs.yml`。
- **本期不做视觉模型图片强依赖**：对带 `imageUrl` 的题目，后端自动把题干、选项、原解析交付文本模型；不强依赖多模态视觉模型（避免纯文本 `qwen-plus` / DeepSeek 报错）。

### 2.3 反目标（Anti-Goals）
- **实战模拟零作弊后门**：在 `SIMULATION` 模式未交卷前（`ACTIVE`），严禁对试卷中任意题目调用讲题接口；**绝不留无 `sessionId` 的游客 `EXAM_RESULT` 放行后门**（防止登录学员摘掉 Bearer 头调公开口套取实战模拟答案）。
- **绝不把大模型放在组卷关键路径**：`SMART_DRILL` 全程纯服务端确定性算法 + 可选 Milvus 向量查询，绝不让 LLM 生成题号；游客变体特训强制走零成本 `CHAPTER_LEXICAL` 引擎，防匿名刷爆 Embedding API。
- **绝不阻塞交卷成绩与正常刷题**：模型不可用/超时、推理模型 400、Milvus 宕机或开关关闭时，均在预算内平滑退回高质量确定性中文兜底，绝不白屏、不抛 `406 Not Acceptable` 或 HTTP 500。
- **绝不泄露内部信息或越权访问**：登录请求严格由服务端 `SecurityUser` 校验归属；`similarQuestions` 严禁下发 `answer`/`analysis`。

---

## 3. 方案对比与已确认决策（Approaches）

| 决策维度 | 备选方案 | 选定方案与原因 |
| :--- | :--- | :--- |
| **1. 模型作用域** | **A（已选）**：复用现有 `HOME_CHAT`（讲题/归因）与 `RAG_EMBEDDING`（向量相似题），零新增配置卡<br>B：在模型配置页新增 `EXAM_TUTOR` 作用域 | **方案 A**：管理员零额外配置即可开箱使用，与项目既有 `HomeChatModelResolver` / 密钥加密体系完全一致；同时提供 `ai.exam-tutor.enabled` 独立开关。 |
| **2. 单题 AI 讲题形态** | **A（已选）**：题内折叠流式 SSE 卡片 + 最多 3 轮轻量追问 + 热缓存<br>B：同步 JSON 一次返回（无追问）<br>C：跳首页 AI 聊天框 | **方案 A**：不打断刷题与错题复盘心流，首字响应快，能追问“为什么/换个场景怎么办”，高频错题命中缓存秒出。 |
| **3. 靶向举一反三组卷** | **A（已选）**：0-LLM 双引擎（40% 错题遗忘权重 + 40% 相似变体题 Milvus/词项双轨 + 20% 收藏/薄弱强化）+ 题源徽章<br>B：调用 LLM 挑题号 | **方案 A**：毫秒级响应、零幻觉题号、Milvus 关闭也能稳定降级运行，且题源徽章让用户直观看到“为什么推这道题”。 |
| **4. 交卷失分归因** | **A（已选）**：交卷先秒出确定性章节/题型/节奏统计 + 异步补一句大白话 AI 点评（6s 硬超时兜底）<br>B：同步等 LLM 完成后再返回交卷结果 | **方案 A**：交卷响应速度与原链路完全一致（0 额外阻塞），即使 AI 不可用成绩与纯 SVG 章节失分条依然 100% 可用。 |

---

## 4. 后端详细设计

### 4.1 模块与包结构规划

在 `springboot/src/main/java/com/jiakao/ydt/` 下新建独立领域包 `com.jiakao.ydt.examai`（零侵入既有 `agent` 冻结包）：

```text
com.jiakao.ydt.examai/
├── config/
│   └── ExamAiProperties.java                # ai.exam-tutor.* 配置项与开关
├── controller/
│   └── ExamAiController.java                # 单题流式讲题、交卷 AI 归因（登录 + 公开两套清晰路由）
├── dto/
│   ├── QuestionTutorRequest.java            # 讲题/追问请求 DTO（含校验）
│   ├── QuestionTutorMetaVO.java             # 首帧 0-LLM 元数据（错因标签、RAG 证据、相似题预览、缓存命中标记）
│   ├── SimilarQuestionPreviewVO.java        # 相似变体题预览（id/title/chapter/subject/matchSource，不含答案）
│   ├── SmartDrillPlanVO.java                # SMART_DRILL 组卷方案摘要（strategyLabel/focusChapters/vectorEngineUsed/bucketCounts）
│   ├── ExamReviewRequest.java               # 交卷归因点评请求 DTO（登录传 examId；游客必传 sessionId）
│   └── ExamReviewSummaryVO.java             # 确定性统计 + AI 点评响应 DTO
├── service/
│   ├── QuestionSimilarityService.java       # 双引擎相似题检索（批量 Embedding + 60s 熔断 + 章节/Bigram Jaccard 降级）
│   ├── SmartDrillAssembler.java             # SMART_DRILL 40/40/20 靶向抽题与 drillTag/drillReason 生成
│   ├── QuestionTutorCache.java              # 热点讲题缓存抽象（Redis Hash 可选 + 本地有界 LRU TTL 兜底）
│   ├── StreamingThinkTagFilter.java         # 跨 chunk <think>...</think> 流式状态机剥离器（可复用于包 2–4）
│   ├── QuestionTutorService.java            # 单题定向讲题 & 3 轮追问 SSE 流式编排 + 确定性降级
│   └── ExamResultReviewService.java         # 交卷确定性失分归因 + 轻量 AI 点评（6s 硬超时自动兜底）
```

同时做最小加性修改于既有文件（全部保持既有构造器与序列化向后兼容）：
- [MockStartRequest.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/dto/MockStartRequest.java)：加性字段 `chapter`（最大 64 码点）、`seedQuestionIds`（最多 20 个）；`mode` 扩展支持 `SMART_DRILL`；`questionCount` 维持 `@Min(5) @Max(100)`，服务端对 `SMART_DRILL` 超过 50 时自动 clamp 到 50（空值默认 15）。
- [MockStartResponse.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/dto/MockStartResponse.java)：加性字段 `@JsonInclude(NON_NULL) private SmartDrillPlanVO drillPlan`（保留既有 3 参/4 参构造器重载）。
- [QuestionExamVO.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/dto/QuestionExamVO.java)：加性字段 `@JsonInclude(NON_NULL) private String drillTag`、`@JsonInclude(NON_NULL) private String drillReason`（非 `SMART_DRILL` 为 `null`，不破坏旧序列化与防泄题测试）。
- [MockExamController.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/controller/MockExamController.java)：
  - 新增学员只读端点 **`GET /mock-exams/chapters?subject=1|4`**（`@PreAuthorize("hasRole('STUDENT')")`），对已缓存的 `QuestionQueryService.chapters(subject)` 经 `ChapterNameNormalizer.normalize()` 去重排序返回标准章节名（保留原管理员 `GET /questions/chapters` 原始语义不动）；
  - `POST /mock-exams/public/start` 当 `mode=SMART_DRILL` 时，校验 IP 限流（复用 `ChatIdentityResolver.extractClientIp`）且要求 `seedQuestionIds` 非空。
- [MockExamService.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/service/MockExamService.java)：
  - `normalizeMode` 扩展 `"SMART_DRILL"`；
  - `start()` 拒绝 `wrongBook && SMART_DRILL`（返回 `400 EXAM_MODE_INVALID`）；游客 `userId == null && SMART_DRILL` 时校验 `seedQuestionIds` 非空（否则 `400 EXAM_FORBIDDEN`）并强制走零成本词项引擎；委托 `ObjectProvider<SmartDrillAssembler>` 抽题（保留既有构造器重载兼容单测）；
  - **`check()`（原 L249）必须同步放行 `"SMART_DRILL"`**，使靶向特训支持逐题即时判题；
  - `GuestSessionStore.purge(now)` 升级为：对已提交（`SUBMITTED`）会话按 `max(expiresAt, submittedAt.plusMinutes(30))` 清理，保障做满 44 分钟模拟考的游客交卷后仍有 30 分钟充足复盘窗口；
  - 封装防作弊与会话查验方法：`validateTutorAccess(...)`、`loadSubmittedGuestSession(String sessionId)`（供 `ExamResultReviewService` 获取全卷 `questionIdsJson`，不外泄 `guestSessionStore` 内部实现）。
- [QuestionController.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/controller/QuestionController.java)：通过 `ObjectProvider<QuestionTutorCache>` 可选注入（**严格保留既有 2 参、3 参构造器重载**，避免破坏 `QuestionControllerP1Test` / `P2AuditFixesBackendTest` / `QuestionIndexSyncLinkageTest`），在 `update(id)` 与 `delete(id)` 成功后调用 `evictByQuestionId(id)`。
- [AiRequestGuard.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/ai/AiRequestGuard.java) & [AiRateLimitProperties.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/config/AiRateLimitProperties.java)：新增 `checkExamTutor`、`checkExamReview`、`checkGuestSmartDrill` 限流方法。
- [SecurityConfig.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/config/SecurityConfig.java)：放行公开端 `POST /ai/exam-tutor/public/stream`、`POST /ai/exam-review/public`（`DispatcherType.ASYNC` 已全局 `permitAll`）。
- [BusinessDashboardView.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/agent/dashboard/BusinessDashboardView.java) & [BusinessDashboardAssembler.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/agent/dashboard/BusinessDashboardAssembler.java)：`ALLOWED_ACTION_QUERY_KEYS` 加性增加 `"count"`；学员 Agent v2 在 `wrongCount > 0` 时将第 1 个快捷动作升级为「按今日方案 AI 靶向开练」（`count = clamp(budget.dailyTotalQuestions(), 10, 30)`，`chapter = highlights.get(0).title()` 若非空），`wrongCount == 0` 保持原单按钮契约不变（**工程暂定方案，终审确认**）。

---

### 4.2 能力 1（#1）：单题 AI 错因定向讲题与轻量追问设计

#### 4.2.1 接口契约与防 406 异常出口
1. **已登录学员流式讲题/追问**：`POST /api/ai/exam-tutor/stream`（`@PreAuthorize("hasRole('STUDENT')")`，`produces = text/event-stream`）
2. **公开流式讲题/追问**：`POST /api/ai/exam-tutor/public/stream`（`permitAll`，IP 提取统一复用 `ChatIdentityResolver.extractClientIp(httpServletRequest)`，按 `guest:<clientIp>` 每分钟限流 12 次）

**重要 SSE 异常约定**：因接口声明 `produces = text/event-stream`，控制器在捕获校验/限流/防作弊的 `BusinessException` 时，**不得向外同步抛出给 `GlobalExceptionHandler`**（否则在 `Accept: text/event-stream` 下会触发 Spring MVC `406 Not Acceptable` 空体），而是统一通过 `SseEmitter` 下发单帧 `event: error`（`{"code": 400|429, "errorCode": "...", "message": "..."}`）后立即 `complete()`！

**请求体 `QuestionTutorRequest`**：
```json
{
  "questionId": 1024,
  "sourceContext": "PRACTICE_FEEDBACK",   // 枚举: PRACTICE_FEEDBACK | EXAM_RESULT | WRONG_BOOK
  "sessionId": "opaque-token",            // PRACTICE_FEEDBACK 与游客 EXAM_RESULT 必填
  "examId": 88,                           // 登录态 EXAM_RESULT 优先传 examId（或传 SUBMITTED sessionId）
  "userAnswer": "C",                      // 学员实际作答（错题本可为空 ""，表示通用深讲）
  "followUpQuestion": null,               // 首轮为 null；追问时 <= 200 码点
  "history": [                            // 追问上下文，最多 6 条（3 轮），每条 <= 800 码点
    { "role": "assistant", "content": "..." }
  ],
  "refresh": false                        // 为 true 时跳过首轮热缓存强制重生成
}
```

#### 4.2.2 零漏洞防作弊与权限校验（核心红线）
所有校验均在 `MockExamService.validateTutorAccess(...)` 内部完成：
- **登录态全局模拟考红线**：检查当前 `userId` 是否存在 `status = 'ACTIVE' AND mode = 'SIMULATION' AND expires_at > now`（复用 `biz_mock_exam_session.idx_user_status(user_id, status)`，通过 `LambdaQueryWrapper` 直查，无需新 SQL）且 `question_ids_json` 包含 `questionId`；**一旦命中，无论 `sourceContext` 为何，一律拦截返回 `EXAM_TUTOR_FORBIDDEN_DURING_SIMULATION`**（提示“实战模拟交卷前暂不支持 AI 讲题，交卷后可一键复盘”）。
- **`PRACTICE_FEEDBACK`**（登录与游客通用）：**强制要求有效 `sessionId`**，校验归属（登录验 `userId`，游客查 `GuestSessionStore`）、包含 `questionId`、状态为 `ACTIVE` 且 `mode != "SIMULATION"`。
- **`EXAM_RESULT`**：
  - **登录学员**：传 `examId` 校验 `biz_mock_exam.user_id == currentUser.id` 且 `detail_json` 包含 `questionId`；或传 `sessionId` 校验归属、`status == 'SUBMITTED'` 且含 `questionId`；
  - **公开/游客**：**取消无 `sessionId` 放行后门！必须提供有效 `sessionId`**，在 `GuestSessionStore` 中校验 `status == 'SUBMITTED'` 且包含 `questionId`（交卷后保留至少 30 分钟，彻底杜绝摘掉 JWT 绕过实战模拟防作弊，且绝不跨游客误杀）。此外若 `/public/stream` 请求恰好附带有效 `STUDENT` JWT，仍叠加校验该学员无活跃 `SIMULATION` 含此题。
- **`WRONG_BOOK`**：仅限登录学员，校验题目存在且通过上述“登录态全局模拟考红线”检查。

#### 4.2.3 SSE 事件帧协议与双协议流式守卫
沿用 `AiChatController` 的有界流式线程池、15 秒心跳与 `SseEmitter(60_000L)` 生命周期管理：
1. **`event: meta`**（0-LLM 骨架首帧：缓存命中或词项降级路径 `< 150ms`；向量冷查受 `1500ms` 硬预算约束）：
   ```json
   {
     "questionId": 1024,
     "subject": 1,
     "chapter": "道路交通安全违法行为及处罚",
     "correctAnswer": "B",
     "userAnswer": "C",
     "isCorrect": false,
     "cacheHit": false,
     "ragEvidence": [
       { "title": "道路交通安全违法行为记分管理办法（162号令）", "snippet": "...", "sourceType": "DOCUMENT" }
     ],
     "similarQuestions": [
       { "id": 1088, "title": "驾驶机动车在城市快速路上违法占用应急车道...", "chapter": "道路交通安全违法行为及处罚", "subject": 1, "matchSource": "VECTOR" }
     ],
     "remainingFollowUps": 3
   }
   ```
   > 强制约束：`similarQuestions` 严禁包含 `answer` 与 `analysis`；单题 `meta` 在向量可用时仅做 **1 次 `embedQuery`**，并行查文档集合（`ragEvidence` Top-2）与题库集合（`similarQuestions` Top-3），统一应用 `ragProperties.getMinScore()` 过滤；游客调用 `meta` 相似题走零成本 `CHAPTER_LEXICAL`（可选跳过匿名 Embedding）。
2. **`event: delta`**（增量文本块）：`{"content": "..."}`
3. **`event: done`**（终帧）：`{"cached": false, "degraded": false, "remainingFollowUps": 3}`
4. **`event: error`**（仅参数/限流/防作弊触发）：`{"code": 400, "errorCode": "EXAM_TUTOR_FORBIDDEN_DURING_SIMULATION", "message": "..."}`

**双协议流式调用 4 条必守铁律**（复用 `HomeChatModelResolver` + `FactGroundedAuthorOptions` 经验）：
1. **固定规范 Duration**：讲题流固定 `Duration.ofSeconds(45)`、交卷归因固定 `Duration.ofSeconds(6)`，防止 `AgentModelClientCache` 按不同毫秒碎片化；
2. **DashScope 增量输出**：`DASHSCOPE_NATIVE` 流式必须显式设 `DashScopeChatOptions.builder().withIncrementalOutput(true)`，防止全量重复拼接；
3. **推理模型适配与 `<think>` 剥离**：复用 `FactGroundedAuthorOptions` 推理模型识别（`qwen3`/`deepseek-r1`/`qwq`）默认附 `enable_thinking=false`（若遇 HTTP 400 自动剥离扩展参数重试 1 次），同时输出流统一经过 `StreamingThinkTagFilter` 跨 chunk 状态机剥离任何 `<think>...</think>`，严防思维链写入前端与热缓存；
4. **流式总耗时硬控制**：参照 `HomeChatAgentService.consumeStreamRound`，用 `CountDownLatch.await(45s) + Disposable.dispose()` 硬控总超时；捕获 `HomeChatModelResolver` 抛出的 `BusinessException(400)`（如未配置模型）及上游异常，无缝落入确定性中文兜底。

#### 4.2.4 提示词、Redis Hash 热缓存与确定性降级
- **首轮 Prompt（输出严格 <= 550 字）**：带入科目、题型、题干、完整选项 A–D、正确答案、**学员误选选项全文**、原解析与 RAG Top-2 证据，要求严格输出 3 节通俗中文 Markdown：`**错因纠偏**`（作对/未选时为 `**核心考点**`）、`**速记口诀**`（<= 36 字）、`**易混对比**`（1–2 条）。
- **追问轮 Prompt（最多 3 轮）**：仅带入本题摘要 + `history`（<= 6 条）+ 经 `RoleAgentSensitiveDataPolicy.redactModelText` 过滤的 `followUpQuestion`，限制 150 字内直接作答且禁止跑题。
- **热点缓存（`QuestionTutorCache`）**：
  - 仅缓存首轮且 `!degraded && !refresh` 的干净正文（已剥离 `<think>`）；
  - **Redis 可用时采用 Redis Hash**：Key = `tutor:v1:q:{questionId}`，Field = `normalizedAnswerOrNONE`，Key 级 TTL `24h`；`evictByQuestionId(questionId)` 直接执行一次原子 `DEL tutor:v1:q:{questionId}` 清除该题全部分支缓存（严禁 `KEYS` 扫描）；
  - **本地兜底**：有界 LRU（上限 `1000` 条，TTL `24h`）并维护按 `questionId` 的分组清理；
  - 失效挂点：[QuestionController.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/controller/QuestionController.java) `update(id)` 与 `delete(id)` 成功后触发 `evictByQuestionId(id)`。
- **确定性降级兜底**：模型不可用/超时或 `ai.exam-tutor.enabled=false` 时，由服务端组装「正确答案 + 选项对照 + 数据库原解析 + RAG 法规条文 + 章节复习提示」，以 `delta` + `done(degraded=true)` 平滑结束，非管理员界面无恐慌提示。

---

### 4.3 能力 2（#2）：双引擎 AI 靶向举一反三组卷（`SMART_DRILL`）与 Agent 闭环

#### 4.3.1 双引擎相似题检索（`QuestionSimilarityService`）
- **Bean 注入**：通过 `ObjectProvider<EmbeddingClient>`、`ObjectProvider<RagVectorStore>`、`ObjectProvider<RagSearchService>` 注入（附直接构造器重载便单测），完美兼容 `ai.rag.enabled=false`。
- **防阻塞熔断与批量向量化**：
  - 维护轻量 **60 秒向量不可用冷却熔断窗口**（`AtomicLong circuitOpenUntilEpochMs`）：一旦 Milvus/Embedding 报错或超时，立即熔断 60 秒直走引擎 2，彻底避免本地未启 Milvus 时反复触发 `MilvusRagVectorStore.withReconnect` 20 秒同步重连阻塞；
  - 多题种子（最多 5 题）统一调用 **`embeddingClient.embed(List<String>)` 1 次批量请求**（`DashScopeEmbeddingClient` 原生支持），杜绝 5 次串行 RTT；
  - 全部向量搜索包在有界守护池 + `future.get(similarVectorTimeoutMs)`（默认 `2500ms`，单题 `meta` 为 `1500ms`），并应用 `ragProperties.getMinScore()` 阈值过滤。
- **引擎 2（确定性章节 + Bigram Jaccard 自动降级）**：
  - 同归一化章节（`ChapterNameNormalizer.normalize`）`+0.45` + 同题型 `+0.10` + 剥离驾考停用词后的中文 Bigram Jaccard `× 0.45`，标注 `matchSource = "CHAPTER_LEXICAL"`。

#### 4.3.2 `SMART_DRILL` 40 / 40 / 20 配比与参数边界（`SmartDrillAssembler`）
- **参数边界**：
  - `questionCount`：默认 `15`，有效范围 `5..50`（传入 `> 50` 服务端静默 clamp 至 `50`，`< 5` 沿用 `@Min(5)` 拒绝；不足题池数则取实际可用数）；
  - `wrongBook = true && mode = SMART_DRILL`：明确返回 `400 EXAM_MODE_INVALID`（互斥）；
  - 游客公开态 `mode = SMART_DRILL`：必须传非空 `seedQuestionIds`（否则 `400 EXAM_FORBIDDEN`），走 IP 限流且固定使用零成本 `CHAPTER_LEXICAL` 引擎。
- **场景 A（带 `seedQuestionIds`，最多 20 题 — 交卷巩固/错题举一反三）**：60% 同类相似变体（`drillTag="相似变体"`）+ 40% 原种子复测（`drillTag="失分重练"`），不足部分从种子章节补齐（`drillTag="章节巩固"`）。
- **场景 B（学员画像/章节靶向特训）**：
  - 可选 `chapter` 经 `ChapterNameNormalizer` 优先筛目标章节；
  - **桶 1（40% 顽固/遗忘错题）**：按 $\min(\text{wrongTimes}, 10) \times 3.0 + \min(\text{daysSince}, 30) \times 0.4$ 降序挑题（`drillTag="高频错题"`/`"错题回顾"`，`drillReason="曾错 X 次 · 距上次 Y 天"`）；
  - **桶 2（40% 举一反三相似变体）**：以桶 1 Top-5 错题为种子经 `QuestionSimilarityService` 召回非错题同类变体（`drillTag="相似变体"`，`drillReason="关联薄弱点举一反三"`）；
  - **桶 3（20% 收藏标记/薄弱章节强化）**：优先取 `biz_question_action` 标记/收藏题（`drillTag="标记重点"`），不足从前 2 薄弱章节补未练题（`drillTag="薄弱章节"`）；
  - **零错题新学员冷启动**：均匀抽取高频核心章节摸底题（`drillTag="摸底精选"`），绝不报错；
  - 交替穿插编排后写入 `biz_mock_exam_session(mode = "SMART_DRILL")`，并返回 `MockStartResponse.drillPlan`。

#### 4.3.3 学员 Agent v2 看板联动（工程暂定方案，终审可调）
- `BusinessDashboardView.ALLOWED_ACTION_QUERY_KEYS` 与 `dashboardFallback.js` 同步加性增加 `"count"`。
- `BusinessDashboardAssembler.assembleStudentV2`：
  - `count = clamp(budget.dailyTotalQuestions(), 10, 30)`；`focusChapter = highlights.isEmpty() ? null : highlights.get(0).title()`；
  - **有错题时（`wrongCount > 0`）**：第 1 快捷动作升级为 **「按今日方案 AI 靶向开练」**（`path="/app/mock-exam"`, `query={subject, mode:"smart-drill", count, (focusChapter?)}`），并同步更新 `StudentDashboardV2AndWrongBookChapterTest:241-246`（原各薄弱章节卡片仍保留直达 `/app/wrong-book?chapter=...`）；
  - **0 错题时（`wrongCount == 0`）**：保持原单按钮「开始全真模拟」不变（保护既有 L290 断言）。

---

### 4.4 能力 3（#3）：交卷 10 秒即时失分归因与变体巩固（`ExamResultReview`）

#### 4.4.1 接口契约（登录与游客 100% 同口径防伪造）
1. **登录学员交卷归因**：`POST /api/ai/exam-review`（`@PreAuthorize("hasRole('STUDENT')")`）
2. **公开/游客交卷归因**：`POST /api/ai/exam-review/public`（`permitAll`，IP 频控每分钟 15 次）

**请求体 `ExamReviewRequest`**：
```json
{
  "examId": 88,                  // 登录态必传（服务端校验 biz_mock_exam.user_id == currentUser.id）
  "sessionId": "opaque-token",   // 游客态必传（服务端校验 GuestSessionStore 中状态为 SUBMITTED 并取全卷 questionIdsJson）
  "durationSec": 420,            // 游客态传用时
  "wrongQuestionIds": [102, 205] // 游客态传本场错题 ID（服务端校验必须为该 session 全卷子集）
}
```
> **同口径防伪造保障**：登录态从 `biz_mock_exam.detail_json` 解析全部 `questionId` 与对错，游客态从已提交 `GuestSessionStore` 解析全卷 `questionIdsJson` 与子集 `wrongQuestionIds`；两端统一经 `QuestionQueryService.mapByIds(allIds)` 一次批量反查真实归一化 `chapter` 与 `qType`，从而 100% 精确计算每个章节的 `totalInExam`、`wrongCount`、`wrongRate` 与 `qTypeBreakdown`，完全不可伪造。

- **0-LLM 全对快路径 + 6s 软超时兜底**：`wrongCount == 0` 直接 0 LLM 返回满分鼓励卡；有错题时调 `HomeChatModelResolver.resolveChatModel(Duration.ofSeconds(6))`（`enable_thinking=false` + `<think>` 剥离 + 0 重试），6s 超时或异常即无缝返回基于真实数据的确定性中文归因点评（`aiDegraded = true`），并附带 `recommendedDrill`（`questionCount = 10`、`seedQuestionIds = 本场错题 ID`）。

---

## 5. 前端详细设计与兼容性守卫

### 5.1 新增与修改清单

| 文件 | 变更 | 关键实现与既有测试保护细节 |
| :--- | :--- | :--- |
| `vue/src/features/ai/sseClient.js` & `vue/src/api/request.js` & `vue/src/api/ai.js` | 修改 | 1. `consumeSse` 入口增加 `Content-Type: application/json` 信封错误检测（防止 `401/403` HTTP 200 JSON 被吞成流未完成）；<br>2. `streamExamQuestionTutor` 显式传 `{ terminalEvents: ['done'] }`；<br>3. 严格按参数 `guest` 分流 `/public` 与登录路由，`guest=true` 时不附 Bearer；将 `/ai/exam-tutor/public/`、`/ai/exam-review/public` 加入 `STRICTLY_PUBLIC_PREFIXES`，确保非学员角色在首页 `ExamHub` 零 403。 |
| `vue/src/api/biz.js` | 修改 | 新增 `mockExamChapters(subject)` 调用 `GET /mock-exams/chapters`。 |
| `vue/src/components/mock/QuestionAiTutorDrawer.vue` | **新增** | 单题 AI 讲题折叠卡片：复用 `safeMarkdown.js`、消费 `var(--exam-*)` 语义令牌兼容双主题、展示错因标签/RAG 折叠芯片/2–3 道同类相似题预览芯片/3 轮追问框 + 停止/重试按钮；**在 `PRACTICE_FEEDBACK` 答题中仅展示相似题预览芯片、隐藏开练跳转按钮（不打断答题心流）**，在 `EXAM_RESULT` 与 `WRONG_BOOK` 透出 `@practice-similar` 事件由外层容器分流；切题/卸载/`onDeactivated` 立即 `AbortController.abort()`。 |
| `vue/src/components/mock/ExamResultAiReviewCard.vue` | **新增** | 交卷 10 秒失分归因卡：消费 `var(--exam-*)` 令牌、纯 SVG 横向章节失分条形图、题型/节奏胶囊、AI 大白话复盘与 **卡片内**「针对本场失分考点再来 10 题变体巩固」CTA；严格守卫 `reviewEnabled` 开关、无 `subject`/无活跃 Pinia 时静默跳过网络请求（**零破坏 `ExamResult.test.js` 与 `P2AuditFixesFrontend.test.js`**）。 |
| `vue/src/components/mock/ExamFeedback.vue` | 修改 | **保持 `.retry-button` 为首个 `<button>`**（保护 `ExamFeedback.test.js:34`），在其后新增 `✨ AI 秒懂解析` 按钮（仅 `allowTutor !== false` 时展示）并内嵌 `QuestionAiTutorDrawer`。 |
| `vue/src/components/mock/ExamWorkspace.vue` & `ExamQuestion.vue` | 修改 | 1. `ExamWorkspace.modeLabel` 新增 `SMART_DRILL: 'AI 靶向特训'`，顶部新增 `drillPlan` 轻摘要条；<br>2. 完整透传 `guest`、`sessionId`、`allowTutor = state.startedMode !== 'SIMULATION'` 至 `ExamQuestion` → `ExamFeedback`；<br>3. `ExamQuestion` 在题干上方渲染 `question.drillTag` 轻徽章 + `drillReason`。 |
| `vue/src/components/mock/MockExamSetup.vue` | 修改 | 新增 `:guest` 与 `:chapters` prop；仅 `!guest && !localWrongBook` 时在模式组渲染第 4 项 `el-radio-button value="SMART_DRILL"`（「AI 靶向特训」）；切到 `SMART_DRILL` 时默认题量 `15`、`:max="50"`、预设 `[10, 15, 20, 30]` 并展示可选“聚焦章节”下拉；**保持 `RANDOM`/`SEQUENTIAL` 预设为 `[10, 20, 50]`、`.setup-form` 单列 grid、非 `SMART_DRILL` 不 emit `chapter` 字段**（保护 `MockExamSetup.test.js`）。 |
| `vue/src/components/mock/ExamResult.vue` | 修改 | 顶部挂接 `ExamResultAiReviewCard`（位于 `.result-actions` 之外，保护 `[0]/[1]` 按钮下标断言）；每道错题卡片内嵌 `✨ AI 秒懂解析` 折叠入口（`sourceContext="EXAM_RESULT"`）；新增 `@start-targeted-drill` 向上冒泡。 |
| `vue/src/components/MockExamPanel.vue` & `vue/src/features/mock/useMockExamSession.js` & `vue/src/components/home/ExamHub.vue` | 修改 | 1. 三处 `MODES`/`normalizeMode` 全部扩展 `'SMART_DRILL'`；<br>2. `useMockExamSession.start` 仅在 `chapter`/`seedQuestionIds` 非空时条件展开请求字段（保护 `useMockExamSession.test.js` & `ExamHub.integration.test.js` 精确 `.toEqual`），保存 `state.drillPlan`，且启动 `SMART_DRILL` 时强制 `wrongBook: false, boundaryMode: null` 防串台；<br>3. `MockExamPanel` 透传 `guest`/`sessionId`/`subject`/`identityKey`/`reviewEnabled` 至 `ExamWorkspace` 与 `ExamResult`，响应 `@start-targeted-drill` 与 `@practice-similar` 原地重启 `SMART_DRILL` 并通知 `ExamHub` 动态刷新弹窗标题（移除一次性 `panelStarted` 标题锁死）。 |
| `vue/src/views/mock/MockExam.vue` | 修改 | 仅在 `route.path === '/app/mock-exam'` 解析 `mode=smart-drill`、`chapter`、`count`、`seedIds`、`autoStart=1`：无 `seedIds`（Agent 入口）预填 SETUP；带 `seedIds` + `autoStart=1`（错题本入口）经 `panelRef` 自动启动 `SMART_DRILL` 并 `router.replace` 清理一次性参数；`<KeepAlive>` 再次激活遇新 query 时：`RESULT` 态自动重置，`ACTIVE` 态走 `requestAbandon()` 确认弹窗。 |
| `vue/src/views/mock/WrongBook.vue` | 修改 | 展开区“解析”卡片底部新增 **`✨ AI 秒懂解析`**（内嵌 `QuestionAiTutorDrawer`，`sourceContext="WRONG_BOOK"`）与 **`🎯 举一反三练 10 题`**（跳 `/app/mock-exam?subject=X&mode=smart-drill&seedIds=QID&count=10&autoStart=1`）。 |
| `vue/src/components/ai/dashboard/dashboardFallback.js` | 修改 | `ALLOWED_ACTION_QUERY_KEYS` 同步增加 `'count'`。 |

---

## 6. 配置项与限流规格

在 `springboot/src/main/resources/application.yml` 加性新增（均带安全默认值）：

```yaml
ai:
  exam-tutor:
    enabled: ${AI_EXAM_TUTOR_ENABLED:true}
    max-follow-up-turns: 3
    stream-timeout-ms: 45000
    review-timeout-ms: 6000
    meta-rag-timeout-ms: 1500
    similar-vector-timeout-ms: 2500
    vector-circuit-cooldown-seconds: 60
    cache-enabled: true
    cache-max-entries: 1000
    cache-ttl-hours: 24
  rate-limit:
    exam-tutor-requests-per-window: 20
    guest-exam-tutor-requests-per-window: 12
    exam-review-requests-per-window: 15
    guest-smart-drill-requests-per-window: 10
```

---

## 7. 验收标准（AC）与 TDD 测试矩阵

| AC 编号 | 验收要求 | 验证层级 |
| :--- | :--- | :--- |
| **AC-P1-01** | 登录学员在练习判题后、交卷复盘页及错题本展开区点击「AI 秒懂解析」，SSE 先发 `meta`（含 RAG 证据与不含答案的相似题预览）再流式输出含「错因纠偏 / 速记口诀 / 易混对比」的中文解析；`DASHSCOPE_NATIVE` 开启增量输出且跨 chunk 剥离 `<think>` 块。 | 后端单测 + MockMvc SSE + 前端 Vitest |
| **AC-P1-02** | 单题讲题支持最多 3 轮轻量追问，超过 3 轮服务端以 SSE `event: error` 返回明确提示、前端置灰输入框；输入超长或含敏感模式时正确拦截或脱敏。 | 后端单测 + 前端 Vitest |
| **AC-P1-03** | **实战模拟零后门防作弊**：`SIMULATION` 会话处于 `ACTIVE` 时，登录与公开接口均拦截试卷中任意题目的讲题请求（返回 SSE `event: error` + `EXAM_TUTOR_FORBIDDEN_DURING_SIMULATION`，绝不抛 406），且公开 `EXAM_RESULT` 强制要求有效已提交 `sessionId`；交卷后 30 分钟内游客可稳定复盘。 | 后端安全单测 + 前端 Vitest |
| **AC-P1-04** | 首轮讲题命中 `(questionId, normalizedUserAnswer)` 缓存（Redis Hash 或本地 LRU）时零 LLM 调用直接秒返 `meta(cacheHit=true)`；`QuestionController.update/delete` 后该题全部误选分支缓存原子失效，且保留既有 2/3 参构造器兼容。 | 后端缓存联动单测 |
| **AC-P1-05** | 游客与首页非学员角色在 `ExamHub` 试做练习判题及交卷后，严格按 `guest` 属性走 `/public` 接口（不附 Bearer，不碰 `STUDENT` 403），受 `ChatIdentityResolver.extractClientIp` 频控且不写库。 | 后端安全/限流单测 + 前端 Vitest |
| **AC-P1-06** | `POST /mock-exams/start` 支持 `mode=SMART_DRILL`（含可选 `chapter`/`seedQuestionIds`，与 `wrongBook` 互斥），按 40/40/20 返回带 `drillTag`/`drillReason` 的题目与 `drillPlan`；`MockExamService.check()` 正常放行 `SMART_DRILL`；新增 `GET /mock-exams/chapters` 返回归一化标准章节；零 DDL 落库。 | 后端 `SmartDrillAssemblerTest` + `MockExamSessionTest` |
| **AC-P1-07** | **双引擎熔断与优雅降级**：Milvus 可用时批量 1 次 Embedding 召回 `VECTOR` 并走 `minScore` 过滤；不可用/超时时触发 60s 冷却熔断无缝降级 `CHAPTER_LEXICAL`；游客 `SMART_DRILL` 强制零成本 `CHAPTER_LEXICAL`；零错题新学员返回高频摸底题。 | 后端双模式与熔断单测 |
| **AC-P1-08** | 学员端 Agent v2 在 `wrongCount > 0` 时第 1 快捷动作升级为「按今日方案 AI 靶向开练」（`count=clamp(budget.dailyTotalQuestions(), 10, 30)`），跳转 `/app/mock-exam` 自动预填 `AI 靶向特训`；`BusinessDashboardView` 与 `dashboardFallback.js` 白名单一致。 | 后端契约单测 + 前端 Vitest |
| **AC-P1-09** | 交卷归因登录态凭 `examId`、游客态凭已提交 `sessionId`，服务端统一反查真实章节与题型同口径输出 `totalInExam`/`wrongRate`/`qTypeBreakdown`；顶部纯 SVG 展示并异步加载 6s 硬超时 AI 点评；全对 0 LLM；超时/异常平滑兜底。 | 后端 `ExamResultReviewServiceTest` + 前端 Vitest |
| **AC-P1-10** | 交卷归因卡点击「再来 10 题变体巩固」在 `MockExamPanel` 原地重启 `SMART_DRILL`（并同步更新 `ExamHub` 弹窗标题）；错题本点击「举一反三练 10 题」跳 `/app/mock-exam?...&autoStart=1` 自动开练并清理一次性参数；`<KeepAlive>` 冲突处理正确。 | 前端集成测试 |
| **AC-P1-11** | 切题、关闭抽屉或 `<KeepAlive>` 切页立即 `abort` 在途流；`ai.exam-tutor.enabled=false` 时讲题与归因优雅回落确定性中文兜底。 | 前端竞态单测 + 后端开关单测 |
| **AC-P1-12** | 既有全量锁定契约与回归 100% 全绿：`HomeChatToolCatalog` 13 工具、`BizAiMessage` 零改动、`MainLayout` 4 组菜单、`golden/v1` 零改动、`vue/package.json` 零新增依赖、既有 `ExamFeedback.test.js`/`ExamResult.test.js`/`MockExamSetup.test.js`/`useMockExamSession.test.js`/`QuestionControllerP1Test` 全绿，全量 `mvn test` + `vitest run` + `vite build` 全绿。 | 全量回归验证 |
