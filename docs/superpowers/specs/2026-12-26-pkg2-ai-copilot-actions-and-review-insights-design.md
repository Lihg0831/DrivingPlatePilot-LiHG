# 包 2：对话 Action Copilot 预填确认卡片与 AI 口碑多维洞察详细设计（v1.1）

- **日期**：2026-12-26
- **所属总规划**：[2026-12-26-ai-ux-empowerment-roadmap.md](2026-12-26-ai-ux-empowerment-roadmap.md)（v1.1，已终审通过）
- **开发分支规划**：`feat/ai-copilot-actions-and-review-insights`（设计分支：`docs/pkg2-copilot-actions-and-review-insights-design`）
- **覆盖条目**：`#4` 首页/对话预填确认 Action Card（人在回路副驾驶）、`#5` 驾校/教练/平台评论多维语义标签与优缺点提炼（AI 口碑洞察）
- **主要受益角色**：游客（选校横向对比卡 + 意向驾校预选报名引导/在线咨询 + 驾校详情 AI 口碑标签）、学员（对话约车预填确认卡 + 薄弱专题一键开练卡）、驾校（工作台本校 5 维口碑洞察与本校教练亮点/待整改列表）、教练（本人带教口碑 5 维标签洞察）、管理员（全平台口碑维度态势）
- **数据库迁移**：`V20261227__ai_review_insight_cache.sql`（配对回滚 `R20261227__ai_review_insight_cache.sql`），仅新建缓存表 `biz_ai_review_insight`；`biz_ai_message` 与 `database/jiakao_yidiantong.sql` **零改动**
- **状态**：待负责人终审（Design Doc v1.1，已完成内部源码契约与可实施性双轮评审修订）

---

## 1. 背景与设计意图（Why）

包 1 已补齐理论刷题、错题与交卷复盘的 AI 闭环。但回到全站流量最大的两个决策场景——**首页 AI 问答工作台**与**驾校/教练口碑评价**——仍有明显体验断层：

1. **首页 AI 只说不做，行动最后一公里断层（`#4`）**：当前 [HomeChatToolCatalog.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/ai/chatagent/HomeChatToolCatalog.java) 锁定为 13 个纯只读工具。游客问完“武汉 3500 以内评分最高的 C2 驾校有哪些”或学员问完“帮我约这周六上午张教练科二”、“我交警手势老错怎么办”后，AI 只能文字指路，用户还要切页翻列表、手动重填预约/报名表。
2. **评价停留在星级数字与原始流水，决策与整改效率低（`#5`）**：目前 [SchoolDiscoverySection.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/components/home/SchoolDiscoverySection.vue) 与 [Dashboard.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/views/Dashboard.vue) 仅展示星级均值、趋势曲线和零散评价原文，游客难以快速把握真实口碑优缺点，驾校和教练也难以定位具体短板维度。

包 2 的目标是在**严守 `HomeChatToolCatalog`（13 工具）与 `BizAiMessage`（13 字段）锁定契约、绝不让 LLM 静默写库**的前提下，把首页 AI 升级为「人在回路的预填确认副驾驶」，并构建一套跨端复用的 AI 口碑多维语义洞察缓存底座，同时反哺游客选校、对话对比卡与 B 端经营整改。

---

## 2. 目标、非目标与反目标

### 2.1 目标（Goals）
1. **人在回路 Action Card（`#4`）**：在首页 AI 回复气泡底部按需挂载最多 `2` 张结构化确认卡片（与既有 `charts` 完全同轨，随 SSE `complete`/`partial`/`persisted` 下发并持久化于 `biz_ai_message.data_sources_json` JSON 信封及游客 `localStorage`）：
   - **`SCHOOL_COMPARE`（仅限游客与未报名学员的选校横向对比卡）**：展示 1–3 家真实在营驾校横向对比（城市、C1/C2 费用、评分/评价数、**联动 `#5` 的高频夸赞/槽点标签**），每家提供 **「一键预填报名」**（未报名学员滚动 `#enroll` 并强覆盖预选驾校+重拉教练；游客滚动 `#enroll` 亮出「已预选【XX驾校】，登录/注册后自动填充」提示条并透传 `enrollSchoolId` 进入登录/注册重定向链）与 **「在线咨询」**（复用既有 `handleInquireSchool({ schoolId })` 触发标准驾校咨询卡片）；
   - **`APPOINTMENT_PREFILL`（仅限已报名学员的练车预约预填确认卡）**：识别对话约车意图，服务端 100% 确定性解析科目（严格使用字符串枚举 **`"SUBJECT2"` / `"SUBJECT3"`**，对齐 `AppointmentController.ApptBody`）、同校启用教练（`sys_user.status = 1`，上限 20 人，绑定/命中教练置顶）与未来时段，实时探测 `biz_appointment` 冲突并给出 3 个无冲突候选时段；卡片内可微调后点击 **「确认预约」** 直调 `POST /api/appointments`（`AppointmentCommandService.create`），成功后锁定为绿色已确认回执（本机 `localStorage` 记忆防刷新重提，过期历史卡自动降级只读）；
   - **`SMART_DRILL_LAUNCH`（仅限已登录学员的薄弱专题一键开练卡）**：结合错题/模考工具侧信道或明确刷题意图，派生科目、经 `ChapterNameNormalizer` 白名单校验的薄弱章节与建议题量（10–20），点击直达包 1 的 `/app/mock-exam?subject=...&mode=smart-drill&chapter=...&count=...`（停在已预填的配置页供学员确认开练，零改包 1 `MockExam.vue`）。
2. **AI 口碑多维语义标签与优缺点提炼（`#5`）**：
   - 加性迁移 `V20261227__ai_review_insight_cache.sql`（配对回滚 `R20261227__ai_review_insight_cache.sql`）新建 `biz_ai_review_insight` 缓存表；同步在 [YdtApplication.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/YdtApplication.java) `@MapperScan` 注册 `com.jiakao.ydt.reviewinsight.mapper`；
   - 构建「**确定性 5 维词典统计底座（0 LLM 永可用）+ 异步轻量 LLM 语义精炼（单飞锁、SHA-256 指纹、原子 `ON DUPLICATE KEY UPDATE`、8s 硬超时 0 重试）**」双层引擎，覆盖 `教学耐心`、`约车响应`、`场地车况`、`收费透明`、`拿证效率` 5 维；
   - 监听既有 `CoachReviewSubmittedEvent`（`@TransactionalEventListener(AFTER_COMMIT, fallbackExecution = true)` 有界异步线程）在评价提交后自动增量刷新对应驾校、教练及平台维度缓存；
   - 全端展示：首页驾校详情弹窗（完整 5 维洞察卡）与驾校榜单（最多 2 枚紧凑夸赞 `<span>` 标签，均由 `HomePage.vue` 拉取经 props 传入纯展示组件 `SchoolDiscoverySection.vue`）；工作台 `Dashboard.vue`（`SCHOOL`/`ADMIN` 评价趋势卡下方）与 `CoachStudents.vue`（`COACH` 可折叠「我的教学口碑 AI 洞察」卡）。

### 2.2 非目标（Non-Goals）
- **不新增 `HomeChatToolCatalog` 第 14 个工具，不改动 `BizAiMessage`（13 字段）、`OpenAiChatService`、`database/jiakao_yidiantong.sql`、`golden/v1/`、`agent-graphs.yml`、`vue/package.json`**。
- **不赋予 LLM 自主写库权限**：所有业务写入均须用户显式点击确认并走既有业务 Controller + 事务锁。
- **不跨包改造 IM `guest-inquiry` 接口**：`SCHOOL_COMPARE`「在线咨询」直接复用现有 `handleInquireSchool({ schoolId })` 发送 `CARD_SCHOOL_INQUIRY`；不新增 `biz_ai_message` 确认回执写回接口。
- **不新增模型作用域卡片**：口碑 LLM 精炼复用 `AgentModelResolver`（`SCHOOL` / `ADMIN`）+ `AgentModelClientCache(8s)`，解析异常时回落 `HomeChatModelResolver(8s)`，再失败回落确定性词典底座。

### 2.3 反目标（Anti-Goals）
- **Action Card 严禁出现 LLM 编造 ID 或超限打崩主对话持久化**：卡片全部字段由 Java 确定性查库装配；`AiHistoryJsonCodec.writeDataSourcesMetadata` 超 `16_384` 字符时优先裁剪或丢弃 `actionCards`，**绝不抛异常导致 `appendExchange` 变 `persist_error`**。
- **绝不泄露真实评价人 PII**：送入 LLM 的评价样本均经 `RoleAgentSensitiveDataPolicy.redactModelText` 脱敏，严禁学生姓名、手机号、身份证号进入提示词或缓存表。
- **绝不因批量榜单/工作台教练列表引发 N 路并发 LLM 风暴**：公开批量查与工作台教练口碑子列表一律**只读缓存 + 确定性内存词典**，不触发批量 LLM；单目标 LLM 精炼带单飞防击穿锁与有界守护池。
- **绝不破坏既有 7 份前端测试与 Flyway 迁移集成测试**（详见 §5.4 与 §6.2 精确保护守卫）。

---

## 3. 方案对比与已确认决策（Approaches）

| 决策维度 | 备选方案 | 选定方案与原因 |
| :--- | :--- | :--- |
| **1. Action Card 数据来源** | **A（已选）：服务端确定性派生（工具侧信道 `ReadResult` + 轻量意图匹配，0 额外 LLM）**<br>B：主对话 LLM 直接输出卡片 JSON | **方案 A**：保持 13 工具锁定、零延迟、零假 `schoolId`/`coachId`/假价格；同步在 `HomeChatAgentService.buildSystemPrompt` 告知模型系统会自动挂载确认卡，避免文字拒答与卡片打架。 |
| **2. Action Card 持久化** | **A（已选）：复用 `biz_ai_message.data_sources_json` 信封 `{"labels":[],"charts":[],"actionCards":[]}`**<br>B：在 `biz_ai_message` 加列 | **方案 A**：严守 `AiHistorySchemaContractTest` 13 字段锁定契约，旧行与空卡片维持平铺数组向后兼容，超 16KB 优雅降级舍弃卡片保主回复。 |
| **3. 口碑缓存与并发写入** | **A（已选）：新建 `biz_ai_review_insight` 表 + 原子 `INSERT ... ON DUPLICATE KEY UPDATE` + 确定性底座秒返 + 单飞异步 LLM 精炼**<br>B：每次打开实时调 LLM | **方案 A**：冷启动零等待、无 `DuplicateKeyException`、同 `source_hash` 保护 `ai_generated=1` 不被 `0` 覆盖，评价不变时 0 Token。 |
| **4. 预约冲突与刷新防重** | **A（已选）：预填按与 `AppointmentCommandService` 同口径查精确冲突（并附 ±2h 提示）+ 3 个空闲备选时段 + 本机 `localStorage` 记录已确认回执 + 过期卡只读**<br>B：新增后端回写接口持久化卡片已提交态 | **方案 A**：零新增写接口、提交仍受后端 `FOR UPDATE` 强锁保护，同时避免刷新页面后重复误点过期卡。 |

---

## 4. 数据库加性迁移设计（#5 `V20261227` / `R20261227`）

### 4.1 正向脚本：`database/migrations/V20261227__ai_review_insight_cache.sql`

```sql
CREATE TABLE IF NOT EXISTS `biz_ai_review_insight` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `target_type` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT 'SCHOOL / COACH / PLATFORM',
  `target_id` bigint NOT NULL COMMENT '驾校ID / 教练ID / PLATFORM固定为0',
  `review_count` int NOT NULL DEFAULT 0 COMMENT '参与聚合的有效评价总数',
  `text_review_count` int NOT NULL DEFAULT 0 COMMENT '含有效文字正文的评价数',
  `avg_stars` decimal(3,2) NOT NULL DEFAULT 0.00 COMMENT '对应维度平均星级(0.00-5.00)',
  `last_review_id` bigint NULL DEFAULT NULL COMMENT '统计截止最新评价ID',
  `source_hash` char(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT 'SHA-256评价样本指纹，用于增量脏判断',
  `summary_text` varchar(300) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT '' COMMENT '脱敏一句话口碑总结',
  `dimensions_json` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '5维语义评分JSON数组',
  `pros_json` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '高频夸赞标签JSON数组(InsightTagVO)',
  `cons_json` text CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL COMMENT '待改善槽点标签JSON数组(InsightTagVO)',
  `ai_generated` tinyint NOT NULL DEFAULT 0 COMMENT '1=LLM语义精炼, 0=确定性词典规则兜底',
  `model_name` varchar(64) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NULL DEFAULT NULL COMMENT '最近一次精炼所用模型名(仅排障)',
  `generated_at` datetime NOT NULL COMMENT '本次洞察生成时间',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`) USING BTREE,
  UNIQUE INDEX `uk_review_insight_target`(`target_type` ASC, `target_id` ASC) USING BTREE,
  INDEX `idx_review_insight_updated`(`update_time` DESC) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = 'AI口碑多维语义标签与优缺点洞察缓存' ROW_FORMAT = DYNAMIC;
```

### 4.2 配对回滚脚本：`database/migrations/R20261227__ai_review_insight_cache.sql`
```sql
DROP TABLE IF EXISTS `biz_ai_review_insight`;
```

### 4.3 迁移集成测试同步清单（真实源码核验）
- **严禁改动** `database/jiakao_yidiantong.sql`（锁定 16 张基线表）；`springboot/pom.xml` 已自动打包 `V*.sql` 排除 `R*.sql`。
- 同步更新 [FlywayMySqlIntegrationTest.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/test/java/com/jiakao/ydt/database/FlywayMySqlIntegrationTest.java)：
  1. `L68-69`：`migrationsExecuted >= 18`、`targetSchemaVersion == "20261227"`；
  2. `L145-163`：升级为 `baselineVersion("20261227")` + `V20261228__simulated_followup.sql`；
  3. `L200`：为 `v20261225ForwardRollbackAndReapplyDrillOnIsolatedDatabase` 的 `latestFlyway` 显式补 `.target("20261225")`；
  4. 新增 `v20261227ForwardRollbackAndReapplyDrillOnIsolatedDatabase` 在隔离库完成 `V20261227` 正向/回滚/重跑零漂移演练 + 新增 `ReviewInsightMigrationContractTest`。

---

## 5. 后端详细设计

### 5.1 包结构与既有文件加性修改清单

新建两个轻量独立包（零膨胀既有巨型类）：
```text
com.jiakao.ydt.copilot/
├── config/CopilotActionProperties.java      # ai.copilot.actions.enabled=true
├── dto/AiActionCardVO.java                  # SCHOOL_COMPARE / APPOINTMENT_PREFILL / SMART_DRILL_LAUNCH
└── service/HomeChatActionCardDeriver.java   # 独立 @Service，自主注入 Mapper/Service，确定性派生 <=2 卡（0 LLM）

com.jiakao.ydt.reviewinsight/
├── config/ReviewInsightProperties.java      # ai.review-insight.*（llmTimeoutMs 上限钳制 <=10000 保 0 重试）
├── controller/ReviewInsightController.java  # 公开单条/批量 + 工作台查询/手动刷新
├── dto/
│   ├── InsightTagVO.java                    # { label: String, count: Integer|null } 统一标签模型
│   ├── InsightDimensionVO.java              # { key, label, score: Double|null, mentionCount: int }
│   ├── ReviewInsightVO.java                 # 单目标洞察 VO（status: READY|EMPTY）
│   ├── CoachInsightBriefVO.java             # 驾校端教练亮点/待整改简要项
│   └── WorkspaceReviewInsightVO.java        # { primary, highlightCoaches, attentionCoaches, cooldownRemainingSeconds }
├── entity/BizAiReviewInsight.java
├── mapper/BizAiReviewInsightMapper.java     # 含原子 upsertInsight（ON DUPLICATE KEY UPDATE，同 hash 防 0 覆盖 1）
├── event/ReviewInsightEventListener.java    # @TransactionalEventListener(AFTER_COMMIT, fallbackExecution = true)
└── service/
    ├── ReviewLexiconAnalyzer.java           # 0-LLM 5 维词典统计与脱敏正负标签引擎
    ├── ReviewInsightLlmRefiner.java         # AgentModelResolver + AgentModelClientCache(8s) -> HomeChatModelResolver 兜底
    └── ReviewInsightService.java            # SHA-256 指纹、单飞防击穿锁、有界守护池、查询与冷却刷新
```

**既有文件最小加性改动（全部保留既有构造器重载兼容既有单测）**：
- [YdtApplication.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/YdtApplication.java#L14)：`@MapperScan` 追加 `"com.jiakao.ydt.reviewinsight.mapper"`。
- [HomeChatReadRepository.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/ai/chatagent/HomeChatReadRepository.java#L1219)：仅在内部 `ReadResult` 加性增加可选侧信道字段 `List<SchoolPublicCardVO> queriedSchools` 与 `WeakDrillHint weakDrillHint`（保留既有 3 参/4 参构造器，**不动 24 参 `HomeChatReadRepository` 构造器**）；`HomeChatToolExecutor.executeBatch` 将其写入 `HomeChatToolContext`。
- [HomeChatToolContext.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/ai/chatagent/HomeChatToolContext.java)：加性增加 `actionCards`（上限 2）、`queriedSchools` 与 `weakDrillHint`。
- [HomeChatAgentService.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/ai/chatagent/HomeChatAgentService.java)：保留既有 4 参构造器 + 新增 `@Autowired` 5 参（`ObjectProvider<HomeChatActionCardDeriver>`）；`buildSystemPrompt` 追加 1 条简洁协同说明（告知模型在选校对比、预约练车、薄弱专题开练场景下系统会自动在下方挂载可交互确认卡片，请直接给予友好引导、切勿说“无法预约”或臆测冲突）；`buildResponse` 调用 `actionCardDeriver.derive(...)` 写入 `AiChatResponse.actionCards`。
- [AiChatResponse.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/dto/AiChatResponse.java)：加性增加 `private List<AiActionCardVO> actionCards = List.of();`。
- [AiHistoryJsonCodec.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/ai/history/AiHistoryJsonCodec.java)：保留原 4 参 `writeDataSourcesAndCharts`；新增 5 参 `writeDataSourcesMetadata(labels, charts, actionCards, maxChars, label)`（空图表且空卡片维持平铺数组；超 `maxChars=16_384` 时优雅降级舍弃 `actionCards` 不抛异常）与 `readActionCards(String json)`。
- [AiConversationStore.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/ai/history/AiConversationStore.java) & [AiConversationChatService.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/ai/history/AiConversationChatService.java) & [AiMessageView.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/dto/aihistory/AiMessageView.java) & [AiConversationService.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/ai/history/AiConversationService.java)：全链路补齐 `actionCards` 透传与幂等恢复（`PersistedExchange` 保留 8/7/5/3 参重载，`AiMessageView` 保留 9/8/6 参重载，`responseFromPersisted` 透传 `actionCards`）。
- [AiRateLimitProperties.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/config/AiRateLimitProperties.java) & [AiRequestGuard.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/ai/AiRequestGuard.java)：新增 `reviewInsightRefreshRequestsPerWindow = 3` 与 `checkReviewInsightRefresh(SecurityUser user)`。

---

### 5.2 能力 1（#4）：Action Card 统一契约与派生细则

#### 5.2.1 `AiActionCardVO` 精确 JSON 契约
```json
// 1. SCHOOL_COMPARE（仅 GUEST 与未报名 STUDENT）
{
  "type": "SCHOOL_COMPARE",
  "title": "为你整理了 3 家在营驾校横向对比",
  "subtitle": "可直接预选报名驾校，或发起在线咨询了解班型详情",
  "schools": [
    {
      "schoolId": 1,
      "name": "光谷星辰驾校",
      "city": "武汉",
      "priceC1": 3280,
      "priceC2": 3580,
      "ratingAvg": 4.85,
      "ratingCount": 18,
      "pros": ["教学耐心", "约车响应快"],
      "cons": ["周末练车排队"],
      "summary": "教练讲解细致、约车响应快，适合稳步拿证。"
    }
  ]
}

// 2. APPOINTMENT_PREFILL（仅已报名 STUDENT，subjectType 严格对齐 AppointmentController.ApptBody）
{
  "type": "APPOINTMENT_PREFILL",
  "title": "练车预约确认卡",
  "subtitle": "核对教练、科目与时间后点击确认，直接写入系统预约",
  "schoolId": 1,
  "schoolName": "光谷星辰驾校",
  "defaultCoachId": 3,
  "defaultCoachName": "张教练",
  "defaultSubjectType": "SUBJECT2",
  "suggestedTime": "2026-12-27 09:00:00",
  "hasConflict": false,
  "conflictReason": null,
  "candidateSlots": ["2026-12-27 09:00:00", "2026-12-27 14:00:00", "2026-12-28 09:00:00"],
  "coaches": [
    { "coachId": 3, "name": "张教练", "isBound": true },
    { "coachId": 4, "name": "李教练", "isBound": false }
  ],
  "defaultRemark": "首页 AI 助手快捷预约"
}

// 3. SMART_DRILL_LAUNCH（仅已登录 STUDENT，联动包 1）
{
  "type": "SMART_DRILL_LAUNCH",
  "title": "交通信号与标志 · AI 靶向特训",
  "subtitle": "已定位你的薄弱考点，跳转预填 15 题举一反三特训",
  "subject": 1,
  "mode": "SMART_DRILL",
  "chapter": "交通信号与标志",
  "questionCount": 15,
  "routePath": "/app/mock-exam",
  "buttonLabel": "去开启 AI 靶向特训"
}
```

#### 5.2.2 派生精确规则（`HomeChatActionCardDeriver`）
1. **`SCHOOL_COMPARE`**：
   - 严格限定角色：`GUEST` 或已登录 `STUDENT` 且 `sys_student.school_id == null`（**严禁对已报名学员或 B 端派生**，避免跨校 403 或无效报名按钮）；
   - 基于 `toolCtx.queriedSchools()`，若用户消息包含明确预算上限（如 `3500以内`/`不超过4000`）或班型关键词（`C1`/`C2`），优先按预算与班型确定性过滤后取前 3 家（无命中则回退前 3 家）；批量附挂 `ReviewInsightService.getPublicBatch("SCHOOL", ids)` 缓存中的 `pros`/`cons`（投影 `label` 字符串，最多 2 条）与脱敏 `summary`（截断 <= 60 字）。
2. **`APPOINTMENT_PREFILL`**：
   - 严格限定：`STUDENT` 且 `sys_student.school_id != null`；
   - 命中约车意图正则且排除纯查单问法；
   - 科目：`科三/科目三/路考` → `"SUBJECT3"`，`科二/科目二/倒库/坡道` → `"SUBJECT2"`，否则 `learningStage == 3 ? "SUBJECT3" : "SUBJECT2"`；
   - 教练：查询本校启用教练（关联 `sys_user.status = 1`，**最多返回 20 名，绑定教练/姓名命中教练置顶**）；
   - 时间与冲突：解析相对日期 + 时段（保证严格 `isAfter(now)`，标准格式 `yyyy-MM-dd HH:mm:ss`）；查 `biz_appointment` 未来 7 天内 `BOOKED`/`CHECKED_IN` 记录，按与 `AppointmentCommandService` 一致的精确时刻判冲突（若同日 2 小时内有相邻预约则在 `conflictReason` 给友好提示“仅供参考，以提交校验为准”），并输出 3 个无冲突候选整点。
3. **`SMART_DRILL_LAUNCH`**：
   - 严格限定：已登录 `STUDENT`；
   - 由 `toolCtx.weakDrillHint()`（来自 `get_my_wrong_book`/`get_my_mock_exam_stats` 侧信道）或本轮明确理论刷题意图触发；
   - `chapter` 经 `QuestionQueryService.chapters(subject)` + `ChapterNameNormalizer` 白名单校验，未命中则为 `null`（综合靶向）；`questionCount` 限幅 `10..20`（默认 `15`）。

---

### 5.3 能力 2（#5）：AI 口碑洞察统一模型、刷新与权限细则

#### 5.3.1 统一响应契约（消除所有类型歧义）
- **`InsightTagVO`**：`{ "label": "教学耐心", "count": 8 }`（确定性底座带真实次数；LLM 精炼态对匹配到词典的标签保留真实 `count`，新归因标签 `count = null`；前端仅在 `count != null` 时渲染计数）。
- **`InsightDimensionVO`**：`{ "key": "PATIENCE", "label": "教学耐心", "score": 4.8, "mentionCount": 9 }`（5 维固定键：`PATIENCE` / `BOOKING` / `FACILITY` / `PRICING` / `EFFICIENCY`；无提及维度 `mentionCount = 0`、`score = null`，严禁造假）。
- **`ReviewInsightVO`**：
  ```json
  {
    "targetType": "SCHOOL",
    "targetId": 1,
    "status": "READY",           // READY | EMPTY
    "reviewCount": 18,
    "textReviewCount": 14,
    "avgStars": 4.85,
    "summaryText": "学员普遍认可教练教学耐心与约车响应速度，仅少数反馈周末练车略需排队。",
    "dimensions": [ ... ],       // 固定 5 项
    "pros": [ { "label": "教学耐心", "count": 9 } ],
    "cons": [ { "label": "周末排队久", "count": 2 } ],
    "aiGenerated": true,
    "generatedAt": "2026-12-26 18:00:00"
  }
  ```
- **`WorkspaceReviewInsightVO`**：
  ```json
  {
    "primary": { ... },                  // ReviewInsightVO（SCHOOL=本校, COACH=本人, ADMIN=全平台 targetId=0）
    "highlightCoaches": [                // 仅 SCHOOL 角色非空：本校启用且 reviewCount>0、avgStars>=4.0 且 cons 为空的 Top 5（星级降序）
      { "coachId": 3, "coachName": "张教练", "reviewCount": 10, "avgStars": 4.90, "topTags": ["教学耐心", "一把过"] }
    ],
    "attentionCoaches": [                // 仅 SCHOOL 角色非空：本校启用且 reviewCount>0、avgStars<4.0 或存在 cons 的 Top 5（星级升序，与亮点严格互斥）
      { "coachId": 5, "coachName": "王教练", "reviewCount": 4, "avgStars": 3.50, "topTags": ["约车难", "脾气急"] }
    ],
    "cooldownRemainingSeconds": 0        // 手动刷新处于 30s 冷却期内返回 >0（HTTP 200 返回当前缓存，不调 LLM）
  }
  ```
  > 教练子列表一律**只读缓存 + 确定性内存词典计算**，绝不触发 N 路并发 LLM！`PLATFORM(0)` 口碑聚合与 `ReviewTrendService` 保持一致（覆盖全平台有效评价）；公开查 `COACH` 须校验 `sys_user.status = 1 AND sys_school.status = 1`。

#### 5.3.2 真实模型解析链与原子 Upsert
- `ReviewInsightLlmRefiner` 注入 `ObjectProvider<AgentModelResolver>`、`ObjectProvider<AgentModelClientCache>`、`ObjectProvider<HomeChatModelResolver>`：
  1. `SCHOOL`/`COACH` 先调 `agentModelResolver.resolve("SCHOOL")`，`PLATFORM` 调 `agentModelResolver.resolve("ADMIN")`，经 `agentModelClientCache.getOrCreate(config, Duration.ofMillis(clampedTimeout))`（超时上限钳制 `<= 10_000ms` 触发 `DefaultAgentChatModelFactory` 自动 `maxAttempts(1)` 0 重试）；
  2. 若解析抛异常（如未配角色模型 Key），显式 `catch` 回落 `homeChatModelResolver.resolveChatModel(Duration.ofMillis(clampedTimeout))`；
  3. 结合 `FactGroundedAuthorOptions`（JSON Mode + `enable_thinking=false` + HTTP 400 无参重试）与 `StreamingThinkTagFilter.stripAll`；
  4. 任一步骤异常/超时均安静返回 `Optional.empty()`，保留确定性词典底座（`ai_generated = 0`）。
- 写库统一通过 `BizAiReviewInsightMapper.upsertInsight(...)` 执行 MySQL `INSERT ... ON DUPLICATE KEY UPDATE`，并用 `IF(VALUES(source_hash) = source_hash AND ai_generated = 1 AND VALUES(ai_generated) = 0, ...)` 防止冷启动并发把已完成 LLM 精炼行降级覆盖为 `0`。

#### 5.3.3 公开与工作台接口清单（`ReviewInsightController`）
1. `GET /api/reviews/public/insights?targetType=SCHOOL|COACH&targetId={id}`（`permitAll`，自动受 `SecurityConfig` `GET /reviews/public/**` 放行）
2. `GET /api/reviews/public/insights/batch?targetType=SCHOOL|COACH&ids=1,2,3`（`permitAll`，最多 20 个 ID，**纯缓存 + 确定性词典，不触发 LLM**）
3. `GET /api/reviews/insights/workspace`（`@PreAuthorize("hasAnyRole('SCHOOL','COACH','ADMIN')")`，服务端身份定范围，返回 `WorkspaceReviewInsightVO`）
4. `POST /api/reviews/insights/workspace/refresh`（`@PreAuthorize("hasAnyRole('SCHOOL','COACH','ADMIN')")`：`AiRequestGuard.checkReviewInsightRefresh` 每分钟 3 次防刷；30 秒冷却期内返回 `200` + 当前缓存与 `cooldownRemainingSeconds`；过冷却期同步精炼 `primary` 主对象（<=8s）返回 `WorkspaceReviewInsightVO`）

---

## 6. 前端详细设计与既有测试全保护守卫

### 6.1 新增与修改文件清单

| 文件 | 变更 | 职责与实现要点 |
| :--- | :--- | :--- |
| `vue/src/api/biz.js` | 修改 | 新增 `publicReviewInsight(targetType, targetId)`、`publicReviewInsightsBatch(targetType, ids)`、`workspaceReviewInsight()`、`refreshWorkspaceReviewInsight()`（全部放 `biz.js` 避免污染 `AiChatPanel.test.js` 的 `vi.mock('@/api/ai')`；公开路径 `/reviews/public/` 已在 `STRICTLY_PUBLIC_PREFIXES`）。 |
| `vue/src/components/ai/AiActionCardList.vue` | **新增** | 渲染气泡内 Action Card（上限 2 张），**严禁直接调 `useRouter()`**（向上 emit 事件）：<br>- `SCHOOL_COMPARE`：1–3 列对比卡 + 口碑夸赞/槽点标签 + 「一键预填报名」与「在线咨询」按钮；<br>- `APPOINTMENT_PREFILL`：同校教练下拉、`"SUBJECT2"`/`"SUBJECT3"` 切换、冲突提示与 3 个空闲时段芯片、时间微调 + 「确认预约」（点击调 `appointmentCreate`，成功后锁为绿色已预约回执并按 `(userId, messageId)` 写入 `localStorage`）；历史过期卡（`suggestedTime < now`）自动只读；<br>- `SMART_DRILL_LAUNCH`：薄弱考点卡片 + 「去开启 AI 靶向特训」按钮。 |
| `vue/src/components/review/ReviewInsightCard.vue` | **新增** | 通用纯 SVG/CSS 口碑洞察卡（支持 `full` / `compact` 模式与浅色/暗色主题）：展示一句话总结、5 维横向条形图（`score == null` 显“暂无提及”）、绿/琥珀优缺点胶囊及可选「重新提炼口碑」按钮（含 30s 冷却提示）。**严禁复用 `WsStatCard`、`WsEmptyState`、`WsStatusBadge`、ECharts，严禁使用精确按钮文案 `'刷新'` 或 `'重试'`**。 |
| `vue/src/features/ai/useAiChatSession.js` & `guestChatStorage.js` | 修改 | `normalizeActionCards` 白名单清洗（上限 2）；**仅当 `actionCards?.length > 0` 时才在消息对象上挂载 `actionCards` 属性**（保护 `useAiChatSession.test.js` 与 `guestChatStorage.test.js` 精确 `toEqual`）；`complete`/`partial`/`persisted` 与历史加载均透传 `actionCards`；`guestChatStorage.rowBudgetSize` 计入 `JSON.stringify(row.actionCards).length`。 |
| `vue/src/components/ai/AiChatPanel.vue` & `vue/src/components/home/HomeAiSection.vue` | 修改 | 在气泡 `ReviewTrendChart` 下方挂接 `AiActionCardList`，透出 `@prefill-enroll`、`@inquire-school`、`@start-smart-drill` 经 `HomeAiSection` 冒泡至 `HomePage.vue`。 |
| `vue/src/views/HomePage.vue` & `vue/src/components/home/EnrollmentSection.vue` & `vue/src/components/home/SchoolDiscoverySection.vue` | 修改 | 1. `HomePage.vue` 新增 `selectedEnrollSchoolId` + `enrollPrefillSeq` 与 `route.query.enrollSchoolId` 合并；未报名学员点击预填强覆盖 `EnrollmentSection` 的 `form.schoolId` 并重载教练；游客点击预填滚至 `#enroll` 展示「已预选【XX驾校】，登录/注册后自动填充」提示条，并在 `goLogin`/`goRegister` 透传 `?scroll=enroll&enrollSchoolId={id}`；<br>2. `HomePage.vue` 在榜单加载后批量拉取 `publicReviewInsightsBatch('SCHOOL', ids)`（加 `typeof === 'function'` 防护），打开驾校详情时异步拉取 `publicReviewInsight('SCHOOL', id)`，作为 props 传入**保持零 API 导入的纯展示组件 `SchoolDiscoverySection.vue`**；榜单卡片仅用 `<span>` 渲染最多 2 枚紧凑夸赞标签；<br>3. `HomePage.vue` 响应 `@start-smart-drill` 跳 `/app/mock-exam?subject=...&mode=smart-drill&chapter=...&count=...`。 |
| `vue/src/views/Dashboard.vue` | 修改 | 在「学员评价趋势」卡片下方增加 `ReviewInsightCard(mode="full", refreshable)` 及驾校端本校教练亮点/待整改列表；调用 `workspaceReviewInsight` 前加 `typeof === 'function'` 防护并同步补齐 `Dashboard.test.js` mock。 |
| `vue/src/views/teaching/CoachStudents.vue` | 修改 | 在统计卡下方增加可折叠轻卡片「我的教学口碑 AI 洞察」（复用 `ReviewInsightCard`，默认加载摘要，零复用 `WsStatCard`/`WsEmptyState`/`WsStatusBadge`）；调用前加 `typeof === 'function'` 防护并补齐 `CoachStudents.test.js` mock。 |

### 6.2 配置项与限流规格（`application.yml`）
```yaml
ai:
  copilot:
    actions:
      enabled: ${AI_COPILOT_ACTIONS_ENABLED:true}
  review-insight:
    enabled: ${AI_REVIEW_INSIGHT_ENABLED:true}
    llm-enabled: ${AI_REVIEW_INSIGHT_LLM_ENABLED:true}
    min-text-reviews-for-llm: 2
    llm-timeout-ms: 8000
    max-sample-reviews: 30
    refresh-cooldown-seconds: 30
  rate-limit:
    review-insight-refresh-requests-per-window: 3
```

---

## 7. 验收标准（AC）与验证矩阵

| AC 编号 | 验收要求 | 验证层级 |
| :--- | :--- | :--- |
| **AC-P2-01** | `V20261227__ai_review_insight_cache.sql` 与 `R20261227__ai_review_insight_cache.sql` 在真实 MySQL 8 隔离库正反向演练零漂移，`FlywayMySqlIntegrationTest` 18 版本全链通过，`YdtApplication` `@MapperScan` 正常装配。 | MySQL 8 实库迁移 + 契约测试 |
| **AC-P2-02** | **选校对比卡**：仅对 `GUEST` 与未报名 `STUDENT` 在查询驾校时派生 `SCHOOL_COMPARE`（支持预算/C1/C2 确定性过滤 + 口碑标签）；未报名学员点「一键预填报名」可多次切换并重载教练；游客点预填滚至 `#enroll` 展示预选提示并透传登录/注册重定向；点「在线咨询」复用既有咨询流。 | 后端单测 + 前端 Vitest |
| **AC-P2-03** | **预约预填确认卡**：仅对已报名 `STUDENT` 派生 `APPOINTMENT_PREFILL`（`defaultSubjectType` 为 `"SUBJECT2"`/`"SUBJECT3"`，同校启用教练 `sys_user.status=1` 上限 20，实时冲突探测 + 3 空闲候选时段）；点「确认预约」调 `POST /api/appointments` 成功转绿色回执并本机持久化，历史过期卡只读。 | 后端单测 + 前端 Vitest |
| **AC-P2-04** | **薄弱专题开练卡**：仅对已登录 `STUDENT` 派生 `SMART_DRILL_LAUNCH`（章节经 `ChapterNameNormalizer` 白名单校验），点击跳 `/app/mock-exam?subject=...&mode=smart-drill&chapter=...&count=...` 与包 1 预填闭环无缝衔接。 | 后端单测 + 前端 Vitest |
| **AC-P2-05** | **零破坏持久化契约**：`actionCards` 随 `data_sources_json` 信封落库、幂等恢复与游客 `localStorage` 恢复（超 16KB 优雅降级舍弃卡片不抛错）；`HomeChatToolCatalog` 13 工具、`BizAiMessage` 13 字段、`OpenAiChatService` 零改动、`AiHistorySchemaContractTest` 与 `ReviewTrendAndHomeChatChartTest` 全绿。 | 后端编解码/契约单测 + 前端存储/会话测试 |
| **AC-P2-06** | **口碑 5 维底座与异步精炼**：`ReviewLexiconAnalyzer` 精确统计 5 维与 `InsightTagVO`（无提及 `score=null` 不造假）；`textReviewCount >= 2` 时经 `AgentModelResolver` + `AgentModelClientCache(<=10s 0重试)` 单飞精炼（失败回落 `HomeChatModelResolver` 再回落确定性底座）；原子 `ON DUPLICATE KEY UPDATE` 防并发冲突与降级覆盖；`CoachReviewSubmittedEvent` 提交后自动刷新。 | 后端单测 + 事件/并发测试 |
| **AC-P2-07** | **全端展示与严格权限隔离**：首页驾校详情/榜单展示公开洞察（纯展示 `SchoolDiscoverySection` 零 API 导入）；`SCHOOL` 在 `Dashboard.vue` 仅见本校主洞察与互斥的本校教练亮点/待整改 Top 5（零批量 LLM）、`COACH` 在 `CoachStudents.vue` 仅见本人口碑、`ADMIN` 见全平台口碑；手动刷新受 30s 冷却（200 返回缓存）+ 每分钟 3 次限流保护。 | 后端安全/Controller 测试 + 前端页面测试 |
| **AC-P2-08** | 开关关闭优雅降级；后端全量 `mvn test` + `mvn package` + MySQL 8 实库迁移 + 前端全量 `vitest run` + `vite build` 100% 全绿，全部锁定契约 0 破坏。 | 全量回归门禁 |
