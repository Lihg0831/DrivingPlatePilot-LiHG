# 全五角色微观 AI 赋能四包总规划路线图（v1.0）

- **日期**：2026-12-26
- **设计分支**：`docs/ai-ux-roadmap-and-pkg1-design`
- **适用范围**：游客（`GUEST`）、学员（`STUDENT`）、教练（`COACH`）、驾校（`SCHOOL`）、管理员（`ADMIN`）全五角色 10 项微观 AI 赋能体验升级
- **推进模式**：**方式 A（1 份总路线图 + 按包逐一深设计与独立分支交付）**
- **状态**：待负责人终审（规划总纲 v1.1，已完成内部实现可行性评审；包 1 细化设计见 [2026-12-26-pkg1-ai-exam-tutor-smart-drill-design.md](2026-12-26-pkg1-ai-exam-tutor-smart-drill-design.md)）

---

## 1. 背景、总目标与核心原则（Why）

截至 `main`（含 v2.0 阶段 0–6 重构、四角色 Fact-ID 锚定 Agent v2、首页 13 工具只读问答、双集合 RAG 知识库与多角色类微信 IM），本项目已建成稳固的宏观 AI 能力底座。但从日常高频操作与演示体验看，仍有明显结构性空白：**宏观分析与开放问答强，而高频微观操作（刷题复盘、选校决策、约车/写评语、考场准备、客服回复、题库与反馈治理）几乎无 AI 嵌入；只读洞察强，而“洞察 → 行动”的最后一公里仍靠手动切页填表。**

本次四包演进的总目标是：
1. **首要高光**：优先拉满**学员端“刷题 + 错题 + 问 AI”**的高频核心体验，做到题内秒懂、举一反三、交卷即复盘、诊断即开练；
2. **全五角色均有明显亮点**：确保**游客、学员、教练、驾校、管理员**在演示与真实使用中各有 2–3 个高辨识度、可即时触发的 AI 体验亮点；
3. **严守既有工程底座与锁定契约**：不破坏已锁定契约与黄金评测集，保持每包独立分支开发、完整 TDD、零重型前端依赖与优雅降级底线。

---

## 2. 五角色亮点分布全景矩阵

| 角色 | 包 1（刷题复盘闭环） | 包 2（Action Copilot + 口碑洞察） | 包 3（考场 + 教练/IM 提效） | 包 4（治理与运营减负） |
| :--- | :--- | :--- | :--- | :--- |
| **游客 (`GUEST`)** | 首页试做模考支持 **AI 单题秒懂解析** 与 **交卷即时失分归因** | **选校横向对比卡 + 一键预填报名/带需求直连咨询**；驾校详情页展示 **AI 口碑优缺点标签** | 浏览公开考场时可试听/体验 **科三模拟灯光盲测**（可选） | — |
| **学员 (`STUDENT`)** | **单题错因定向讲题/口诀/3 轮追问**；**双引擎 AI 靶向举一反三组卷**（带题源徽章）；**Agent 报告一键开练**；**交卷 10 秒归因 + 变体巩固** | 对话中弹出 **练车预约预填确认卡** / **薄弱专题一键开练卡** | **考场线路 AI 3 分钟避坑清单**；**科三语音考官模拟灯光盲测**（Web Speech 零依赖） | — |
| **教练 (`COACH`)** | — | 查看本人评价的 **AI 口碑维度标签** | **登记培训标签一键扩写专业评语**（可同步发学员）；**学员抽屉 AI 带教备课卡**；**练车群 50 条要点总结** | — |
| **驾校 (`SCHOOL`)** | — | 工作台展示 **本校口碑多维标签与吐槽归因**（教学耐心/约车响应/车况等） | **游客咨询 AI 专业答复草稿**（结合本校公开信息与 RAG）；**协同群总结一键转群精华** | **Fact-ID 锚定周/月经营简报一键生成**（可复制/打印发群） |
| **管理员 (`ADMIN`)** | — | 全平台口碑维度聚合视角（可选） | — | **反馈收件箱 AI 情绪/紧急度分诊 + 共性工单聚类 + 官方回复草稿**；**题库 AI 一键生成解析/章节推荐/答案核验 + Milvus 向量查重**；**平台经营简报一键生成** |

---

## 3. 跨四包共享架构决策与锁定契约红线

### 3.1 统一技术决策（负责人已确认均采用方案 A）
1. **模型作用域复用（不膨胀模型配置页）**：
   - 全四包不新增 `/app/agent-model-settings` 卡片，继续复用既有 6 个作用域（`GLOBAL`、`STUDENT`、`COACH`、`SCHOOL`、`ADMIN`、`HOME_CHAT`、`RAG_EMBEDDING`）：
     - **轻量即时交互类**（单题讲题/追问、交卷点评、Action Card、IM 答复草稿与群总结、考场避坑拆解）默认通过 `HomeChatModelResolver` 复用 `HOME_CHAT > GLOBAL > dashscope.chat.*` 解析链；
     - **角色专属工作台/运营类**（教练评语扩写/备课卡、驾校口碑提炼、管理员反馈分诊/题库质检/经营简报）通过对应角色模型解析链复用 `COACH`/`SCHOOL`/`ADMIN`（回落 `GLOBAL`）；
     - **向量相似度能力**（举一反三相似题、题库查重、相似工单聚类）统一复用 `RAG_EMBEDDING` + `RagSearchService` / `RagVectorStore`。
   - 每个包均提供独立 `application.yml` 特性开关（如 `ai.exam-tutor.enabled=true`），支持一键原子关闭回退，且关闭/模型不可用时一律返回可用中文降级体验。
2. **双引擎优雅降级（Milvus 与 Redis 可选 + 熔断防阻塞）**：
   - 本地开发可能未启动 Milvus 或 Redis：
     - **向量检索场景**（包 1 举一反三、包 4 题库查重）：Milvus 与 Embedding 均就绪时走真实向量余弦相似度（多查询优先单次批量 `embeddingClient.embed(List<String>)` + 应用 `ragProperties.getMinScore()` 过滤）；外层套有界线程池硬超时与 **60 秒向量不可用冷却熔断**（防止 `MilvusRagVectorStore.withReconnect` 同步重试阻塞 20 秒），不可用时自动无缝切换为**确定性章节 + 题干 N-gram/词项相似度算法**，零报错、零空白；
     - **热点缓存/频控场景**：沿用 `ChatStateStore` 与 `AiRequestGuard` 范式，Redis 可用优先走 **Redis Hash**（按业务主键 `DEL` 原子整组失效，严禁 `KEYS` 扫描），否则退回有界进程内 LRU 缓存（带 TTL 与最大容量淘汰，防内存泄漏）；客户端 IP 提取统一复用 `ChatIdentityResolver.extractClientIp`（可信私网代理白名单校验，不盲信 `X-Forwarded-For`）。
3. **双协议流式与推理模型统一守卫**：
   - 所有新增流式/短超时 LLM 调用须兼容 `DASHSCOPE_NATIVE`（显式 `withIncrementalOutput(true)`）与 `OPENAI_COMPATIBLE`，并复用 `FactGroundedAuthorOptions` 推理模型适配策略（对 `qwen3`/`deepseek-r1`/`qwq` 默认 `enable_thinking=false` + HTTP 400 无参重试 + 流式跨 chunk `<think>...</think>` 状态机剥离），避免思维链拉爆短超时或污染展示与缓存。
4. **人在回路写安全（Human-in-the-Loop）**：
   - 任何涉及业务状态写入的 AI 能力（包 2 预约/报名 Action Card、包 3 评语录入/群精华置顶、包 4 题库解析回填/反馈回复发送），**AI 仅生成结构化预填草稿或确认卡片，严禁模型静默直写业务表**；所有写入必须由用户显式点击确认，并走既有业务 Controller/CommandService 的服务端身份鉴权与参数校验。
5. **隐私与脱敏底线**：
   - 所有送入 LLM 的用户/学员/教练/反馈上下文必须先经 `RoleAgentSensitiveDataPolicy.redactModelText` 脱敏，严禁手机号、身份证号、API Key、JWT、SQL 或内部表名进入提示词、SSE 响应或服务端日志。

### 3.2 不可破坏的既有锁定契约清单

| 锁定资产 | 锁定位置 | 四包演进合规方案 |
| :--- | :--- | :--- |
| **`HomeChatToolCatalog` 固定 13 个工具** | `ReviewTrendAndHomeChatChartTest` (`hasSize(13)`) | 包 2 Action Card **不新增第 14 个工具**，从既有 13 个只读工具结果与意图信号派生结构化动作卡。 |
| **`BizAiMessage` 锁定字段集** | `AiHistorySchemaContractTest` | 包 2 Action Card 沿用 `charts` 范式，持久化在 `data_sources_json` JSON 信封内，**零 `biz_ai_message` 加列**。 |
| **侧边栏严格 4 组菜单** | `MainLayout.test.js` | 四包全部 10 项功能均**内嵌到现有页面**，不新增侧栏菜单组或顶层导航项。 |
| **冻结评测集与编排图** | `golden/v1/`、`agent-graphs.yml` | 全四包**零改动** `golden/v1/` 与 `agent-graphs.yml`；`ai.agent.graph.parallel-graph-enabled` 保持 `false`。 |
| **前端零重型依赖** | `vue/package.json` | 科三灯光语音用浏览器原生 `Web Speech API`（+ 文字盲测兜底）；失分条、口碑标签、简报视图全部用现有 Tailwind + 纯 SVG/CSS 实现。 |
| **跨端字典白名单同步** | `BusinessDashboardView.java` ↔ `dashboardFallback.js`、`DegradedReasonCodeMapper.java` ↔ `labelMaps.js` | 包 1 新增路由查询参数 `count` 等必须两端同步更新并补单测。 |

---

## 4. 四包详细切分、交付顺序与数据库迁移节奏

### 包 1：刷题、错题与复盘 AI 闭环（优先启动）
- **独立分支**：`feat/ai-exam-tutor-and-smart-drill`
- **锚点标签**：`post-pkg1-ai-exam-tutor-smart-drill`
- **核心条目**：`#1` 单题 AI 错因讲题/口诀/追问、`#2` 双引擎 AI 靶向举一反三组卷 + 学员 Agent 一键开练、`#3` 交卷 10 秒失分归因卡 + 变体巩固。
- **数据库迁移**：**无（0 DDL）**。`biz_mock_exam_session.mode` 实为 `varchar(16)`，原生容纳 `SMART_DRILL`（11 字符）；热点讲题缓存采用有界内存/可选 Redis 缓存。
- **详细设计**：见 [2026-12-26-pkg1-ai-exam-tutor-smart-drill-design.md](2026-12-26-pkg1-ai-exam-tutor-smart-drill-design.md)。

### 包 2：对话 Action Copilot 与 AI 口碑维度洞察（包 1 合并后展开深设计）
- **独立分支**：`feat/ai-copilot-actions-and-review-insights`
- **锚点标签**：`post-pkg2-ai-copilot-actions-review-insights`
- **核心条目**：
  - `#4` 首页/对话预填确认 Action Card（游客选校横向对比卡 + 一键预填报名/直连驾校咨询；学员预约练车预填确认卡；薄弱考点一键开练卡——复用包 1 `SMART_DRILL` 入口！）；
  - `#5` 驾校/教练评论多维语义标签与高频优缺点提炼（异步事件触发 + 按评价版本增量刷新，同时赋能首页驾校详情选校决策与工作台 `Dashboard.vue` 口碑改进）。
- **规划数据库迁移**：`V20261227__ai_review_insight_cache.sql` + `R20261227__ai_review_insight_cache.sql`（新建 `biz_ai_review_insight` 缓存表；`biz_ai_message` 零改列）。

### 包 3：实操考场 AI 陪练、教练带教提效与 IM 智能副驾驶（包 2 合并后展开深设计）
- **独立分支**：`feat/ai-venue-coach-im-copilot`
- **锚点标签**：`post-pkg3-ai-venue-coach-im-copilot`
- **核心条目**：
  - `#6` 考场线路 AI 3 分钟避坑清单（结合路线描述与通用文档 RAG）+ 科三语音考官模拟灯光盲测（原生 Web Speech API 播报 + 静音文字双模式 + 即时判分纠偏）；
  - `#7` 教练登记培训页（`TrainingList.vue`）快捷失误标签一键生成结构化课堂评语 & 下次重点（可勾选同步发送至师生 IM）+ 学员抽屉（`CoachStudents.vue`）AI 带教备课卡；
  - `#8` 类微信 IM（`ChatWorkspace.vue`）驾校/教练端「AI 帮我拟专业答复草稿」（结合公开信息与文档 RAG）+ 群聊右侧抽屉「AI 提炼近 50 条群重点」（群主可一键将总结条目标记为群精华）。
- **规划数据库迁移**：默认 **0 DDL**（如群总结需轻量缓存再在包 3 深设计时评估加性缓存表）。

### 包 4：平台反馈智能分诊、题库 AI 质检与经营简报（包 3 合并后展开深设计）
- **独立分支**：`feat/ai-admin-governance-ops-copilot`
- **锚点标签**：`post-pkg4-ai-admin-governance-ops-copilot`
- **核心条目**：
  - `#9` 平台反馈收件箱（`PlatformFeedbackView.vue`）AI 情绪与真实紧急度分诊、相似反馈共性聚类提醒、结合 `contextSnapshotJson` 与知识库一键生成官方回复草稿；
  - `#10` 题库管理（`QuestionList.vue`）新增/编辑弹窗 AI 一键生成规范解析/推荐标准章节/反向核验答案 + 题库一键体检（Milvus 向量相似题查重 / 缺失解析批量补全待审工作流）+ 报表导出页（`ReportExport.vue`）Fact-ID 锚定周/月经营简报一键生成（可复制 Markdown / 浏览器打印导出）。
- **规划数据库迁移**：`V20261228__feedback_ai_triage_metadata.sql` + `R20261228__feedback_ai_triage_metadata.sql`（在 `biz_platform_feedback` 加性追加可空 AI 分诊列，历史反馈保持 `NULL` 兼容）。

---

## 5. 统一交付与验收纪律（每包强制收尾清单）

每完成一个包，均严格执行以下收尾动作后方进入下一包深设计：
1. **TDD 与全量门禁**：后端 `mvn test` + 打包 + （若有迁移）MySQL 8 隔离库正反向演练零漂移；前端 `vitest run` + `vite build` 全绿；
2. **真机/多端走查**：按受影响角色逐一实测闭环与降级分支（模型不可用、Milvus 关闭、游客未登录、越权拦截）；
3. **强制交接更新**：在 `docs/superpowers/evidence/` 落盘该包验收证据，同步更新 `AGENTS.md` 与 `CODEBUDDY.md`，以 `--no-ff` 合并回 `main`、打锚点标签并推送 `origin`。
