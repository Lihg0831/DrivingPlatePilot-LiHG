# 包 3：实操考场 AI 陪练、教练带教提效与 IM 智能副驾驶详细设计（v1.1 已终审通过）

- **日期**：2026-12-26
- **所属总路线图**：[2026-12-26-ai-ux-empowerment-roadmap.md](2026-12-26-ai-ux-empowerment-roadmap.md)（v1.1，已终审通过）
- **基线版本**：`main @ post-pkg2-ai-copilot-actions-review-insights`（Flyway 18 份 `V*.sql`，MySQL 8 本地已同步 `v20261227`）
- **规划特性分支**：`feat/ai-venue-coach-im-copilot`
- **规划锚点标签**：`post-pkg3-ai-venue-coach-im-copilot`
- **评审修订状态**：**已终审通过**（v1.0 经 `backend-reviewer` 与 `frontend-reviewer` 双视角只读审校，全部 11 项 P0 与 12 项 P1 发现均已完整吸收收敛至本 v1.1 终稿）。
- **覆盖条目**：
  - `#6A` 考场线路 AI 3 分钟避坑清单（学员 / 教练 / 驾校 / 管理员）
  - `#6B` 科三语音考官模拟灯光盲测（游客 + 学员 + 教练全端零成本体验，纯浏览器原生 Web Speech API + 静音文字双模式）
  - `#7A` 教练登记培训快捷标签一键扩写结构化评语 & 下次重点（可选勾选同步发送师生 IM）
  - `#7B` 教练学员详情抽屉 AI 带教备课卡（复用 `CoachStudentDetailCollector` 纯只读 SQL 画像）
  - `#8A` IM 驾校 / 教练「AI 帮我拟专业答复草稿」（按会话类型隔离上下文：外部咨询融合本校公开报价、包 2 纯只读口碑亮点与可选文档 RAG；校内私聊/协同群严格隔离）
  - `#8B` IM 固定业务群「AI 提炼近 50 条群重点」+ 群主一键「发送到群并设为群精华」（严守入群/退群水位线隔离、内容与权限解耦缓存、5 条精华上限与部分失败幂等重试）
- **数据库变更**：**零 DDL（0 新增迁移脚本）**。所有热点结果均采用 Redis（带 30 秒不可用熔断）或有界进程内 LRU 缓存，不新增表或改列。
- **依赖变更**：后端 `springboot/pom.xml` **零新增依赖**；前端 `vue/package.json` **零新增依赖**。

---

## 1. 架构总览与不可破坏锁定契约

### 1.1 模块划分与低耦合边界

| 维度 | 新增模块 | 既有文件改动与测试零破坏策略 |
| :--- | :--- | :--- |
| **后端 `#6A` 考场避坑** | 新包 `com.jiakao.ydt.venueai`（Controller/Service/Cache/Properties/DTO） | `ExamVenueController` 保留原 5 参构造器，按 `QuestionController` 范式用 `@Autowired` + `ObjectProvider<VenueRouteTipsCache>` 注入，仅在 `updateRoute`/`deleteRoute`/`updateVenue` 做 `try/catch` 缓存失效 |
| **后端 `#7A/#7B` 教练带教** | 新包 `com.jiakao.ydt.coachai`（Controller/Service/Properties/DTO） | `TrainingController`、`TrainingCommandService`、`CoachStudentService` **零改动**（直接复用 `CoachStudentDetailCollector`、`BizTrainingMapper`、`BizAppointmentMapper`、`SysStudentMapper`） |
| **后端 `#8A/#8B` IM 副驾驶** | `com.jiakao.ydt.chat` 下新增 `ChatAiCopilotController`、`ChatAiCopilotService`、`ChatAiCopilotProperties` 与 DTO | `ChatConversationController`、`ChatMessageController`、`ChatGroupGovernanceService`、`ChatContextSuggestionService` **零改动**；单向可选依赖 `ObjectProvider<ReviewInsightService>`（零循环依赖） |
| **后端共享护栏** | `AiRateLimitProperties` & `AiRequestGuard` 追加 3 个限流入口；新增 `DocumentRagSnippetLookup`（2.5s 硬超时 + 60s 熔断） | `SecurityConfig` **零新增 `permitAll`**；注意 `application.yml` 已配置 `server.servlet.context-path: /api`，所有新 Controller `@RequestMapping` 不重复写 `/api`（使用 `/ai/venues`、`/ai/coach`、`/chat`） |
| **前端 API 层** | 新增独立模块 `vue/src/api/copilot.js`（+ `copilot.test.js`） | ① 不污染 `biz.js` / `ai.js` 的既有 mock；② `ChatComposer.vue` / `ChatRightDrawer.vue` 在 `#8A/#8B` 点击事件内**按需动态导入 `await import('@/api/copilot')`**，防止 `ChatWorkspace.test.js` 与 `ChatFiveRoleAuditFixes.test.js` 顶层拉起 `request.js -> router/index.js` 撞车其精简 `vue-router` mock；③ `vue/src/api/chat.js` 仅向后兼容地为 `chatOpenDirect` / `chatSendMessage` 追加可选尾参 `config`（默认行为零变化），`TrainingList.vue` 仅按需调这两个 API，**不引入 `useChatStore`** |
| **前端业务组件** | `subject3LightingBank.js`、`Subject3LightingSimulatorDialog.vue`、`VenueRouteTipsDrawer.vue`、`TrainingCommentAiHelper.vue`、`StudentPrepCardPanel.vue` | 增量嵌入 `VenueList.vue`、`ExamHub.vue`、`TrainingList.vue`、`CoachStudents.vue`、`ChatComposer.vue`、`ChatRightDrawer.vue`、`ChatWorkspace.vue` |

### 1.2 锁定契约保护核对
- `HomeChatToolCatalog`（13 工具）、`BizAiMessage`（13 字段）、`OpenAiChatService`、`agent-graphs.yml`、`golden/v1/`、`database/`、`vue/package.json`、`MainLayout` 4 组菜单：**全部 0 改动**。
- **人在回路写安全（Human-in-the-Loop）**：
  - `#7A` AI 仅把扩写评语填入表单 `form.content`（`<= 480` UTF-16 字符），由教练审阅编辑后手动点击「保存」；同步发送学员 IM 必须由教练显式勾选独立复选框（默认不勾选，且不放入 `form` 载荷），仅在 `trainingCreate` 成功后执行；
  - `#8A` AI 答复草稿仅展示在 `role="region"` 预览条中，点击「填入输入框」填充 `ChatComposer`，绝不自动发送；
  - `#8B` 群聊总结由群主审阅后显式点击「发送到群并设为群精华」，经既有 `chatSendMessage` + `chatToggleEssence` 鉴权落库。

---

## 2. 共享底座：模型解析、文档 RAG 熔断与脱敏限流

### 2.1 模型解析链与双协议推理模型守卫（对齐 `ReviewInsightLlmRefiner` 实证实现）
- **轻量实时类（`#6A` 考场避坑、`#8A` IM 答复草稿、`#8B` 群聊总结）**：
  - 经 `HomeChatModelResolver.resolveChatModel(timeout)`（`HOME_CHAT > GLOBAL > dashscope.chat.*`）；
- **教练带教专属类（`#7A` 培训评语扩写、`#7B` 学员带教备课卡）**：
  - 优先经 `AgentModelResolver.resolve(roleCode)`（`#7B` 固定 `COACH`；`#7A` 按登录角色 `COACH`/`SCHOOL`/`ADMIN`）+ `AgentModelClientCache.getOrCreate(config, timeout)`（**所有 Properties 超时硬钳制在 `[1000, 10000]ms`**，确保 `DefaultAgentChatModelFactory` 自动 `maxAttempts(1)` 0 重试），失败显式回落 `HomeChatModelResolver`，再失败无缝回落确定性中文模板引擎；
- **全链路防击穿与选项适配**：
  - 所有 `resolveChatModel` / `resolve` 调用必须包裹 `try/catch (RuntimeException)`，防止未配置 API Key 时抛 `400` 击穿确定性降级；
  - 严格对齐 `ReviewInsightLlmRefiner` 与 `FactGroundedAuthorOptions` 真实行为：对 `OPENAI_COMPATIBLE` 显式计算 `dashScopeCompat = baseUrl 含 dashscope.aliyuncs.com` 并调用 `buildStructuredOptions(provider, modelName, dashScopeCompat, maxTokens, temperature)`（对 `qwen3` 等关闭 thinking，对 `deepseek-r1`/`qwq`/`o1`/`o3` 纯推理模型保持无约束并留足 `maxTokens`）；若上游返 HTTP 400 参数不支持（`isUnsupportedOptionsBadRequest`），自动以 `buildPlainFallbackOptions` 无参重试一次；
  - **全部 5 个接口的 LLM 输出回传前**统一经过 `StreamingThinkTagFilter.stripAll` + `RoleAgentSensitiveDataPolicy.redactModelText` + `readableTableNames` 清洗。

### 2.2 文档 RAG 有界熔断辅助组件（`DocumentRagSnippetLookup`）
供 `#6A` 与 `#8A` 共享复用：
- 调用前先判断 `aiRagProperties.isEnabled() && ragSearchService != null`，未启用时 0 分配直接返回空列表（不误触 60s 熔断）；
- 查询词先经 `RoleAgentSensitiveDataPolicy.redactModelText` 脱敏并截断至 `<= 200` 字符（杜绝聊天原文中手机号/身份证号发往外部 Embedding API）；
- 在 60 秒熔断窗口内直接 0ms 返回空；否则通过有界守护线程池（`core=2, max=4, queue=16, AbortPolicy`、`@PreDestroy` 关闭）调用 `ragSearchService.search(new RagSearchRequest(safeQuery, subject, 2, "DOCUMENT", null))`（`MilvusDocumentVectorStore` 原生支持 `subject=null/0..4` 且 `2/3` 自动包含通用文档 `0`）；
- 硬超时 `2500ms`：超时或异常立即 `future.cancel(true)`、捕获 `InterruptedException` 时恢复中断位并触发 60 秒熔断，返回最多 2 条、每条 `<= 260` 字符的脱敏摘要与文档来源标题。

### 2.3 配置项与限流（`application.yml` & `AiRequestGuard`）
```yaml
ai:
  venue-tips:
    enabled: ${AI_VENUE_TIPS_ENABLED:true}
    llm-enabled: ${AI_VENUE_TIPS_LLM_ENABLED:true}
    llm-timeout-ms: 8000
    rag-timeout-ms: 2500
    cache-ttl-seconds: 21600
    max-cache-entries: 500
    refresh-cooldown-seconds: 30
  coach-copilot:
    enabled: ${AI_COACH_COPILOT_ENABLED:true}
    llm-enabled: ${AI_COACH_COPILOT_LLM_ENABLED:true}
    llm-timeout-ms: 8000
    prep-cache-ttl-seconds: 300
    max-prep-cache-entries: 300
    refresh-cooldown-seconds: 30
  chat-copilot:
    enabled: ${AI_CHAT_COPILOT_ENABLED:true}
    llm-enabled: ${AI_CHAT_COPILOT_LLM_ENABLED:true}
    reply-draft-timeout-ms: 8000
    group-summary-timeout-ms: 10000
    rag-timeout-ms: 2500
    group-summary-cache-ttl-seconds: 60
    summary-refresh-cooldown-seconds: 20
    max-summary-cache-entries: 300
    max-summary-messages: 50
  rate-limit:
    venue-tips-requests-per-window: 15
    coach-copilot-requests-per-window: 20
    chat-copilot-requests-per-window: 20
```
> 所有 Properties 对 `llmTimeoutMs` / `replyDraftTimeoutMs` / `groupSummaryTimeoutMs` 强制提供 `bounded*Ms()` 钳制在 `[1000, 10000]ms`；所有内存冷却 `ConcurrentHashMap` 在条目 `> 2000` 时自动清理过期键（对齐 `AiRequestGuard`）。

---

## 3. 模块 `#6`：实操考场 AI 陪练（后端避坑清单 + 前端语音模拟灯光）

### 3.1 `#6A` 考场线路 AI 3 分钟避坑清单
- **接口**：`POST /api/ai/venues/routes/{routeId}/tips`（Controller `@RequestMapping("/ai/venues")`，`@PreAuthorize("isAuthenticated()")`）
- **请求体**（可选）：`{ "forceRefresh": false }`；限流 `AiRequestGuard.checkVenueTips(user)`（15 次/分钟）。
- **响应 DTO（`VenueRouteTipsVO`）**：
  ```json
  {
    "routeId": 12,
    "venueId": 7,
    "venueName": "东城考场",
    "routeName": "科三 1 号线（学府路环线）",
    "subjectHint": "SUBJECT3",
    "summary": "该线路包含学校区域、连续变更车道与长距离直线行驶，核心失分集中在未提前减速观察与转向灯不足 3 秒。",
    "pitfalls": [
      {
        "title": "学校区域与人行横道未点刹减速",
        "severity": "HIGH",
        "actionTip": "看到蓝底学校标志前 30 米松油门轻点刹车，车速压至 30km/h 以下并左右摆头观察。",
        "deductionHint": "未按规定减速或观察，直接扣 100 分"
      }
    ],
    "preExamChecklist": ["上车逆时针绕车一周并确认车门关闭", "调座椅后视镜、系安全带、核对灯光归零与空挡"],
    "ragEvidence": ["科目三道路驾驶考试扣分标准（162号令）"],
    "source": "LLM",
    "cached": false,
    "cooldownRemainingSeconds": 0,
    "generatedAt": "2026-12-26 18:30:00"
  }
  ```
- **安全与缓存设计（已闭环 Redis 熔断与单飞防泄漏）**：
  1. **严禁 PII 注入**：仅使用 `venue.name`、`venue.region`、`venue.address`、`route.routeName`、`route.routeDesc` 与 `hasRoutePath`，**严禁注入 `BizExamVenue.phone`**；
  2. **先查 DB 确认线路存在再上单飞锁**（不存在直接 `404`），防非法 ID 污染锁表；
  3. **确定性底座**：识别 `SUBJECT2` / `SUBJECT3` / `GENERAL` 并按 162 号令规则词典生成 3–5 条精准 `pitfalls` 与 `preExamChecklist`；
  4. **Redis 熔断 + 独立键 TTL 缓存（`VenueRouteTipsCache`）**：
     - 复用 `ChatStateStore` 同款 **30 秒 `redisTemporarilyUnavailable` 熔断器**，本地无 Redis 时首次探测失败后 30 秒内直接走进程内有界 LRU（上限 500、TTL 6h），彻底避免每次阻塞 3 秒；
     - Redis 可用时使用独立键 `ydt:ai:venue-tips:v1:{routeId}` + `opsForValue().set(key, json, ttl)` 与单键 `DEL`（兼容 Redis < 7.4，无孤儿 field 堆积）；
     - 校验 `contentHash = sha256(venueName + "|" + routeName + "|" + routeDesc + "|" + hasRoutePath)` 一致且未过期即 0 LLM 秒返 `cached=true`；
  5. **防泄漏单飞合并**：`ConcurrentHashMap<Long, CompletableFuture<VenueRouteTipsVO>>`；发起线程在 `try/finally` 内无条件 `complete` 并 `remove(routeId, future)`（严禁 `DiscardPolicy`）；跟随线程有界等待 `future.get(timeoutMs + 1000, MILLISECONDS)`，超时即直接返回确定性底座；
  6. **强制刷新与失效**：`forceRefresh=true` 受 `(userId, routeId)` 30s 原子冷却保护（冷却中返回缓存 + `cooldownRemainingSeconds`）；`ExamVenueController.updateRoute`/`deleteRoute`/`updateVenue` 用 `try/catch` 调用缓存失效，绝不因缓存异常影响 CRUD。
- **前端嵌入（[VenueList.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/views/exam/VenueList.vue) + `VenueRouteTipsDrawer.vue`）**：
  - 线路卡片「高德路线」旁新增「✨ AI 避坑清单」按钮（`data-testid="open-route-tips-${r.id}"`，即使 `!hasRoutePath(r)` 仍可点击分析线路描述）；
  - `VenueList.vue` 的 `onDeactivated()`（`<KeepAlive>` 切页）必须关闭 `routeTipsOpen` 与 `lightingSimOpen`。

### 3.2 `#6B` 科三语音考官模拟灯光盲测（纯前端零依赖）
- **核心题库与状态机（`vue/src/features/exam/subject3LightingBank.js`）**：
  - 162 号令全考点指令库（远光灯 / 近光灯 / 远近光灯交替 / 示廓灯 + 危险报警闪光灯 / 关闭所有灯光），支持「全真随机盲测（固定开场“请开启前照灯” + 4 题随机均衡指令 + 收尾关灯）」与「12 题全考点专项强化」；
  - **Web Speech 死锁防护**：`SPEAKING -> WAITING_ANSWER` 除监听 `utterance.onend/onerror` 外，挂载兜底定时器 `clamp(text.length * 220, 1800, 4500)` ms 自动进入 5 秒倒计时；学员看到题干即可随时提前作答（作答立即 `speechSynthesis?.cancel?.()` 并清除兜底与倒计时）；双检 `window.speechSynthesis` 与 `window.SpeechSynthesisUtterance` 并 `try/catch`；支持一键切换「语音播报 / 静音文字盲测」。
- **弹窗实现与双端样式/层级隔离（`Subject3LightingSimulatorDialog.vue`）**：
  - 使用自定义 `<Teleport to="body">` + `v-if="open"`（关闭即彻底移出 DOM，零撞车 `ExamHub.test.js` / `HomePage.test.js` 的 `querySelector('[role="dialog"]')` 断言）；
  - 根节点携带 **`data-ws-portal=""`**（自动同时适配首页浅色与工作台浅/暗双主题！）与 **`z-index: 1000`**（对齐 `ExamHub` `.focused-exam`，稳定压过首页 `GuestInquiryWidget` 的 `z-65`）；
  - 内建 `Escape`/Tab 焦点陷阱、opener 焦点恢复、安全 `body.overflow` 锁保存/还原（不覆盖外层已有锁），并在 `watch(() => props.open)` 变 `false` 及 `onBeforeUnmount` 统一执行 `stopAndCleanup()`；
  - 移动端适配 `max-w-[92vw] max-h-[90dvh] overflow-y-auto`、灯光操作按键 `grid-cols-2 sm:grid-cols-3`（`min-h-[44px]`）、`aria-live="polite"` 仅播报题干与判分结果（不对倒计时刷屏）、遵守 `prefers-reduced-motion: reduce`。
- **双端入口**：
  1. [VenueList.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/views/exam/VenueList.vue) 顶栏操作区：全登录角色可见「🔊 科三模拟灯光盲测」按钮（`data-testid="open-lighting-sim-btn"`）；
  2. [ExamHub.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/components/home/ExamHub.vue) 底部（`.exam-grid` 之外、仍在 `examContentRef` 之内，**纯用 scoped CSS + `--hp-*` 钴蓝浅色变量**，不使用依赖 `.ws-root` 的 `bg-card`/`border-border`）：新增预热横条卡片（`data-testid="open-home-lighting-sim"`），且 `openPractice` / `openSimulation` 入口先置 `lightingSimOpen.value = false` 防止双弹窗叠层。

---

## 4. 模块 `#7`：教练带教提效（培训评语扩写 + 学员抽屉备课卡）

### 4.1 `#7A` 教练登记培训快捷标签一键扩写评语（+ 可选同步师生 IM）
- **接口**：`POST /api/ai/coach/training-comment/expand`（Controller `@RequestMapping("/ai/coach")`，`@PreAuthorize("hasAnyRole('COACH','SCHOOL','ADMIN')")`）
- **限流**：`AiRequestGuard.checkCoachCopilot(user)`（20 次/分钟）。
- **请求 DTO（`TrainingCommentExpandRequest`）与强校验**：
  - `studentId`（可选，传入时严审归属：`COACH` 须同时满足 `st.schoolId != null && Objects.equals(st.schoolId, coach.schoolId) && Objects.equals(st.coachId, coach.id)`，`SCHOOL` 须 `Objects.equals(st.schoolId, u.schoolId)`，越权返回 `403`）；
  - `subjectType`（必填，仅 `SUBJECT2`/`SUBJECT3`）、`score`（可选，校验 `0..100`）、`durationHours`（可选，校验 `(0, 12.0]`）、`tone`（白名单 `BALANCED`/`ENCOURAGING`/`STRICT`，默认 `BALANCED`）；
  - `tags`（最多 8 个、每个 `<= 24` 字，**逐条过 `redactModelText`**）、`rawNotes`（`<= 200` 字，过 `redactModelText`）。
- **响应 DTO（`TrainingCommentExpandVO`）**：
  - `content`：严格按 **UTF-16 `String.length() <= 480`** 安全截断（不切半个代理对，确保永远满足 `TrainingCommandService` `> 512` 限制）；
  - `nextFocus`：`List<String>`（最多 3 条）；
  - `imMessageDraft`：`<= 400` code points 的温馨自然口吻课堂反馈消息；
  - `source`：`LLM` | `FALLBACK`。
- **前端嵌入（[TrainingList.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/views/teaching/TrainingList.vue) + `TrainingCommentAiHelper.vue`）**：
  - 嵌入在「登记培训」弹窗 `培训内容` 上方；使用独立 `aria-label="实操快捷标签"` 且不引入 `WsStatusBadge`；切换 `subjectType` 时清理不匹配科目的已选标签；关弹窗 / `onDeactivated` 递增 `expandRequestId` 防迟到覆盖；
  - `form.content` `<Textarea>` 增补 `maxlength="512"`、`rows="3"` 与实时字数计数（`{{ (form.content || '').length }} / 512`）；
  - **可选同步发送学员 IM**：独立状态 `syncImToStudent`（默认 `false`）与 `aiImDraft` 均置于 `form` 之外（绝不污染 `trainingCreate(payload)`），仅 `store.isCoach && selectedStudent?.userId` 时展示复选框；点保存时先快照 `shouldSyncIm`、`targetUserId`、`imContent`，`await trainingCreate(payload)` 成功后调用 `chatOpenDirect(targetUserId, { silentError: true })` + `chatSendMessage(conv.id, { clientMsgId, msgType: 'TEXT', content: imContent }, { silentError: true })`，合并为单条 `ElMessage.success` 或 `ElMessage.warning`（IM 失败绝不回滚已保存培训记录）。

### 4.2 `#7B` 教练学员抽屉 AI 带教备课卡
- **接口**：`POST /api/ai/coach/students/{studentId}/prep-card`（`@PreAuthorize("hasRole('COACH')")`）
- **服务端强隔离**：核验当前教练档案存在，且 `st.schoolId != null && Objects.equals(st.schoolId, coach.schoolId) && Objects.equals(st.coachId, coach.id)`（非本人学员 403，不存在 404）。
- **响应 DTO（`StudentPrepCardVO` 完整契约）**：
  ```json
  {
    "studentId": 4,
    "studentName": "张学员",
    "learningStage": 2,
    "learningStageLabel": "科目二",
    "readinessLevel": "ATTENTION",
    "readinessLabel": "需重点纠偏",
    "headline": "近两周未实车训练且上次科二评分偏低，本节优先巩固倒库与半坡起步。",
    "metrics": {
      "subject1AvgScore": 91.5,
      "subject1WrongCount": 14,
      "subject4AvgScore": null,
      "subject4WrongCount": 0,
      "recent14dTrainingCount": 1,
      "recent14dTrainingHours": "2.0",
      "latestTrainingScore": 76,
      "latestTrainingDate": "2026-12-10",
      "upcomingAppointmentCount": 1,
      "daysSinceLastActivity": 16,
      "worstRepeatSubject": "SUBJECT2",
      "worstRepeatFails": 1
    },
    "recommendedSubject": "SUBJECT2",
    "recommendedMinutes": 90,
    "todayFocus": ["倒车入库右后视镜点位与慢控离合", "坡道定点停车防熄火"],
    "cautionPoints": ["已 16 天未练车，先做 10 分钟基础离合热身再进库"],
    "drillSequence": ["10分钟：离合半联动慢车速热身", "40分钟：左右倒库连续修正练习", "30分钟：坡道定点起步专项", "10分钟：模拟考路线完整串练"],
    "coachScript": "张同学好久没摸车了，今天别急，咱们先用 10 分钟找回半联动脚感，再把上次扣分的倒库点位和半坡起步稳稳拿下。",
    "source": "LLM",
    "cached": false,
    "cooldownRemainingSeconds": 0,
    "generatedAt": "2026-12-26 18:35:00"
  }
  ```
- **数据取证与缓存指纹**：
  - 复用 `CoachStudentDetailCollector.collectSingleStudent(coach.schoolId, coach.id, u.id, studentId, 90, now)` + 追加查询带 `school_id = coach.schoolId` 条件的最近 5 条 `BizTraining` 与最近 3 条待练 `BizAppointment`（`status IN ('BOOKED','CHECKED_IN') AND appointment_time >= now`）；
  - 计算 `factFingerprint` 纳入画像核心指标、最近 5 条培训 ID/评语哈希与最近 3 条待练预约 ID/时间；
  - 进程内 LRU 缓存键为 `coachId + ":" + studentId`（值内存 `factFingerprint + expiresAt + payload`，上限 300、TTL 5 分钟）：指纹变化即重新生成，指纹未变命中秒返；`forceRefresh=true` 受按 `(coachId, studentId)` 30s 原子冷却保护（冷却期返回当前缓存 + `cooldownRemainingSeconds`）。
- **前端嵌入（[CoachStudents.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/views/teaching/CoachStudents.vue) + `StudentPrepCardPanel.vue`）**：
  - 置于 `<Sheet>` 内（`v-if="current.studentId != null"`，不引入 `WsStatCard`/`WsEmptyState`/`WsStatusBadge`，按钮文案用「生成备课卡 / 重新生成」，不撞车既有「刷新」按钮）；
  - 按需点击触发，切学员 / 关抽屉递增 `requestSeq` 防串态，按 `studentId` 独立维护冷却截止时间戳 Map；传入 `:learning-stage="current.learningStage"`，教练在抽屉保存新阶段后自动提示并清旧缓存态；「一键复制话术」判空 `navigator.clipboard?.writeText` 并降级提示。

---

## 5. 模块 `#8`：IM 智能副驾驶（专业答复草稿 + 群聊 50 条总结转精华）

### 5.1 `#8A` 驾校 / 教练「AI 帮我拟专业答复草稿」
- **接口**：`POST /api/chat/conversations/{id}/ai/reply-draft`（Controller `@RequestMapping("/chat")`，`@PreAuthorize("hasAnyRole('SCHOOL','COACH')")`）
- **身份与强权限校验**：
  - 控制器严格使用 `identityResolver.fromSecurityUser(SecurityUtils.requireUser())`（禁用 guest fallback）；
  - `conversationService.requireParticipant(actor, id)`，且校验 `STATUS_ACTIVE && MEMBERSHIP_ACTIVE`（只读/归档返 `403`）；
  - `replyToMsgId` 若传入：跨会话或不可见（`!messageService.isMessageVisibleToParticipant(msg, self)`）明确返 `403`；仅并发刚撤回可容错忽略。
- **限流**：`AiRequestGuard.checkChatCopilot(user)`（20 次/分钟）。
- **严格按会话与对方角色隔离事实上下文（已全部核对真实实体字段）**：
  - 查对方活跃参与者角色 `peerRole`：
    1. **校内协同模式**（`SCHOOL_COACH_GROUP` 或 `DIRECT` 且双方均为 `SCHOOL`/`COACH`）：严禁对外招生报价/客服欢迎话术，按内部工作协作拟稿；
    2. **`SCHOOL` 对外咨询/学员模式**（`GUEST_INQUIRY` 或对方为 `STUDENT`）：以 `actor.schoolId()` 加载本校 `SysSchool`（仅 `name/shortName/city/address/workHours/priceC1/priceC2`，禁注 `contactPhone/contactEmail/licenseNo`）+ 经 `ObjectProvider<ReviewInsightService>` 调用 **`getPublicBatch("SCHOOL", List.of(schoolId))`**（真实纯读缓存 0 写库 0 LLM，带 `try/catch`）提取前 2 个夸赞标签 + 可选 `DocumentRagSnippetLookup`（query 先脱敏）；
    3. **`COACH` 对学员/练车群模式**：加载本人 `SysCoach` 的 `specialty` 与脱敏 `intro`；1v1 且对方为本人**已绑定学员**（`st.schoolId == coach.schoolId && st.coachId == coach.id`）时注入阶段摘要，查待练预约强制带 `school_id = coach.schoolId AND coach_id = coach.id`（同校非绑定仅约车学员不越权注入额外学情，仅附本教练待练预约）+ 可选脱敏 `DocumentRagSnippetLookup`。
  - 对话历史取 `(self.joinedAtMsgId, maxVisibleInclusive]` 最近 10 条未撤回非系统消息（不读 `replySnapshotJson`，全量脱敏）；
  - 生成草稿 `draftText` 钳制 `<= 500` code points，并复用 `ChatContextSuggestionService` 的自称呼与校内协同群禁出对外营销话术过滤校验（不合格回退确定性模板）。
- **前端嵌入（[ChatComposer.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/components/chat/ChatComposer.vue) + [ChatWorkspace.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/components/chat/ChatWorkspace.vue)）**：
  - 传入 `:conversation-id="activeConv.id"` 与 `:is-guest="isGuestMode"`，并 `defineExpose({ setDraft })`；
  - 仅 `!readOnly && !isGuest && (userRole === 'SCHOOL' || userRole === 'COACH')` 在工具栏显示「✨ AI 拟答复」按钮（`data-testid="composer-ai-draft-btn"`）；
  - 点击后动态 `await import('@/api/copilot')` 调用 `chatAiReplyDraft`，预览条使用 **`role="region" aria-label="AI 拟答复草稿"`**（严禁用 `role="dialog"` 保护既有表情弹窗测试），支持语气切换（`专业热情`/`简洁高效`/`温和安抚`）、展示 `referencedFacts`、「填入输入框」（绝不自动发）；切换 `conversationId` 或变 `readOnly` 立即关闭预览条并丢弃过期响应。

### 5.2 `#8B` 固定业务群「AI 提炼近 50 条群重点」+ 群主一键转群精华
- **接口**：`POST /api/chat/conversations/{id}/ai/group-summary`（`@PreAuthorize("isAuthenticated()")`）
- **权限、顺序与水位线强防线**：
  1. 严格使用 `identityResolver.fromSecurityUser(SecurityUtils.requireUser())`；
  2. **先 `requireParticipant(actor, id)` 再校验 `ChatConstants.isGroupType(conv.getConvType())`**（防会话类型枚举探测；单聊返 `400`）；
  3. **退群水位线严格对齐 `ChatMessageService.java:324-326`**：
     - `minExclusive = self.getJoinedAtMsgId() == null ? 0L : self.getJoinedAtMsgId()`；
     - 若 `MEMBERSHIP_READ_ONLY_LEFT.equals(self.getMembershipStatus())`，**强制** `maxVisibleInclusive = self.getLeftAtMsgId() == null ? 0L : self.getLeftAtMsgId()`（永不 fail-open）；否则若 `self.getLeftAtMsgId() != null` 亦取其为上限；
     - 仅取 `id > minExclusive && (maxVisibleInclusive == null || id <= maxVisibleInclusive)`、`recalled = 0`、`msgType != MSG_SYSTEM_TIP` 的最近 `limit`（钳制 `[10, 50]`，默认 50）条消息，且**严禁把 `replySnapshotJson` 送入 Prompt**；
  4. 可见有效消息 `< 3` 条时 0 LLM 直接返回 `status = "INSUFFICIENT_MESSAGES"`；
  5. **内容与权限解耦的 60 秒缓存 + 单飞合并 + 20 秒刷新冷却**：
     - 缓存键为 `convId + ":" + sha256(orderedVisibleMsgIds)`（精确反映撤回/乱序，不同水位天然隔离）；
     - **缓存对象仅保存纯内容字段**（`headline`/`keyPoints`/`actionItems`/`unresolvedQuestions`/`essenceDraft`/`analyzedCount`/`timeRange`/`source`），`essenceDraft` 钳制 `<= 800` code points；
     - 每次请求**实时计算并返回** `canPinEssence`（`OWNER && MEMBERSHIP_ACTIVE && STATUS_ACTIVE`）、`currentPinnedCount`（`READ_ONLY_LEFT` 按 `id <= leftAtMsgId` 统计）、`maxPinnedCount = 5`、`cached`、`cooldownRemainingSeconds`；
     - `forceRefresh=true` 受 `(userId, convId)` 20 秒原子冷却保护；同 `convId:msgIdsHash` 使用单飞合并防大群并发击穿。
- **前端嵌入（[ChatRightDrawer.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/components/chat/ChatRightDrawer.vue) + [ChatWorkspace.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/components/chat/ChatWorkspace.vue)）**：
  - `ChatWorkspace.vue` 群聊顶栏（适配 `min-h-14 flex-wrap py-1.5` 防窄屏挤压）新增「✨ 群总结」按钮（`v-if="isGroup"`），点击打开右侧抽屉并切到 `summary` Tab；
  - `ChatRightDrawer.vue` 宽度调整为 `w-[320px] max-w-[88vw] xl:w-[310px]`、完整适配 `dark:` 样式，新增 props `:read-only="isReadOnly"` 与 `:pinned-essence-count="chatStore.activeEssences.length"`，监听 `watch([() => props.open, () => props.initialTab])` 确保每次以 `open === true` 打开都正确切回目标 Tab；
  - **退群/只读成员（`readOnly === true`）**：可查看自己退群前水位线内的群总结，但隐藏「填入输入框」与「发送到群并设为群精华」；
  - **群主一键转精华的状态一致性闭环**：
    - 使用实时 `pinnedEssenceCount`（而非缓存 `summary.currentPinnedCount`）判断是否已达 `maxPinnedCount`（5 条），满 5 条时提示先取消旧精华并提供「仅发送到群」；
    - 点击「发送到群并设为群精华」时加 `publishing` 互斥锁并锁定 `targetConvId = activeConv.value.id`：Step 1 调 `chatStore.sendMessage` 成功后记录 `lastPublishedMsgId`；若 Step 2 `chatStore.toggleEssence(lastPublishedMsgId)` 失败（如并发满 5 条），显示明确提示并将按钮切换为「重试设为群精华」（**仅重跑 Step 2，绝不重复发群消息**！）。

---

## 6. 验收标准（`AC-P3-01` – `AC-P3-08`）

| AC 编号 | 验收要求 | 验证层级 |
| :--- | :--- | :--- |
| **AC-P3-01** | **考场线路 AI 避坑清单**：`POST /api/ai/venues/routes/{routeId}/tips` 结合线路描述与可选文档 RAG（2.5s 超时 + 60s 熔断，禁注 `venue.phone`）输出避坑清单；同 `contentHash` 命中 Redis（带 30s 不可用熔断 + 独立键 TTL）/ LRU 热缓存 0 LLM 秒返；单飞锁在异常/超时后无泄漏；更新/删除线路或更新考场后安全失效缓存。 | 后端单测 + `VenueList`/`VenueRouteTipsDrawer` 前端 Vitest |
| **AC-P3-02** | **科三语音考官模拟灯光盲测**：纯前端零依赖实现 162 号令 5 题全真盲测 + 12 题专项强化 + 5 秒倒计时 + 语音/静音文字双模式 + `onend` 死锁兜底定时器；自定义 `Teleport(data-ws-portal="", z-1000)` 压过游客浮窗且与 `ExamHub` 弹窗互斥；`<KeepAlive>` 切页/关闭立即停止语音与定时器。 | `subject3LightingBank.test.js` + `Subject3LightingSimulatorDialog.test.js` + `VenueList`/`ExamHub` 测试 |
| **AC-P3-03** | **培训快捷标签 AI 扩写评语与可选 IM 同步**：`POST /api/ai/coach/training-comment/expand` 严格校验跨校/本人学员归属（越权 403）、逐条脱敏标签与备注、`content <= 480` UTF-16 字符；`TrainingList.vue` 弹窗可一键填评语（`maxlength="512"` + 计数），独立状态勾选“同步发学员 IM”先快照再静默发送并合并提示，IM 失败不影响已保存培训记录。 | 后端单测 + `TrainingCommentAiHelper.test.js` + `TrainingList.test.js` |
| **AC-P3-04** | **教练学员抽屉 AI 带教备课卡**：`POST /api/ai/coach/students/{studentId}/prep-card` 严格限定 `COACH` 且校验同校+本人学员（越权 403）；确定性指标复用 `CoachStudentDetailCollector` + 同校限定近 5 培训/3 预约；指纹驱动 5 分钟 LRU 缓存（key=`coachId:studentId`）+ 30 秒原子冷却；`CoachStudents.vue` 抽屉按需生成、切学员/改阶段防串态。 | 后端单测 + `StudentPrepCardPanel.test.js` + `CoachStudents.test.js` |
| **AC-P3-05** | **IM 驾校/教练专业答复草稿**：`POST /api/chat/conversations/{id}/ai/reply-draft` 禁用 guest fallback，严格限定 `SCHOOL`/`COACH` 活跃成员；校内私聊/协同群禁出对外报价；对外咨询用 `getPublicBatch` 纯读口碑缓存 + 仅合法公开字段 + 脱敏文档 RAG；`ChatComposer.vue` 动态导入 `copilot.js`、用 `role="region"` 展示预览条并仅支持填入输入框。 | 后端单测 + `ChatWorkspace`/`ChatComposer` Vitest |
| **AC-P3-06** | **IM 群聊近 50 条 AI 总结与群主转精华**：`POST /api/chat/conversations/{id}/ai/group-summary` 先验成员再验群类型，严格对齐 `READ_ONLY_LEFT` 水位线（绝不 fail-open、不读 `replySnapshotJson`）；按消息 ID 哈希隔离纯内容缓存且实时重算 `canPinEssence`/`currentPinnedCount`；`ChatRightDrawer.vue` 使用实时精华数、支持只读隐藏与 Step 2 失败仅重试设精华防重复发群。 | 后端单测 + `ChatWorkspace`/`ChatRightDrawer` Vitest |
| **AC-P3-07** | **零破坏与优雅降级**：全部开关关闭、未配置模型 Key（resolve 抛 400）、Milvus/Redis 均不可用时全部返回可用中文降级结果；全部既有前后端测试零破坏（零修改既有构造器，动态导入保护既有 `vue-router` mock）。 | 后端降级测试 + 全量测试 |
| **AC-P3-08** | **全量回归与锁定资产 0 diff**：零新增数据库迁移（JAR 精确保持 18 份 `V*.sql` / 0 份 `R*.sql`）；后端全量 `mvn test` + `mvn package`、前端全量 `vitest run` + `vite build` 100% 全绿；全部锁定资产（`vue/package.json`、`HomeChatToolCatalog`、`BizAiMessage`、`OpenAiChatService`、`agent-graphs.yml`、`database/`）0 diff。 | 全量回归门禁 |
