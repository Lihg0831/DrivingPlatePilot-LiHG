# 包 2：对话 Action Copilot 与 AI 口碑维度洞察验收证据报告

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-26 |
| 对应设计规格 | 总路线图 `docs/superpowers/specs/2026-12-26-ai-ux-empowerment-roadmap.md`（v1.1）；包 2 详细设计 `docs/superpowers/specs/2026-12-26-pkg2-ai-copilot-actions-and-review-insights-design.md`（v1.1，覆盖 `AC-P2-01`–`AC-P2-08`） |
| 对应实施计划 | `docs/superpowers/plans/2026-12-26-pkg2-ai-copilot-actions-and-review-insights.md`（Tasks 1–9） |
| 开发分支 | `feat/ai-copilot-actions-and-review-insights`（基于 `main @ d751aff` 切出，`--no-ff` 合并回 `main` 并打锚点标签 `post-pkg2-ai-copilot-actions-review-insights`） |
| 数据库迁移 | 新增 1 份加性迁移 `database/migrations/V20261227__ai_review_insight_cache.sql` 与配对回滚脚本 `database/migrations/R20261227__ai_review_insight_cache.sql`（新建 `biz_ai_review_insight` 表，`utf8mb4_unicode_ci`，唯一索引 `uk_review_insight_target(target_type, target_id)`；零修改既有表结构；Flyway 迁移链由 17 份扩展至 **18 份**） |
| 依赖变更 | 后端 `springboot/pom.xml` **零新增依赖**；前端 `vue/package.json` **零新增依赖** |
| **最终验收结论** | **PASS（`AC-P2-01`–`AC-P2-08` 全 8 项验收通过，经独立只读审查 `qa-reviewer` 捕获并闭环修复 2 项 P0 与 5 项 P1 问题；后端全量单测 1733 tests 0F/0E/18 外部环境跳过；MySQL 8.0 隔离库 `V20261227`/`R20261227` 正反向演练与 18 版本全链 13/13 零漂移，本地 `jiakao_yidiantong` 已同步至 `v20261227`；JAR 打包含 18 `V*.sql` / 0 `R*.sql`；前端全量 100 文件 / 1244 tests + Vite 4868 模块生产构建全绿；全部锁定契约 0 diff）** |

> 说明：本报告中 Maven 命令按 `docs/refactor-specs/README.md` 通用字面格式书写；本机执行遵循 README §七的本地 Maven settings 约定，未将该本地配置写入任何源码、脚本或 CI 文件。

---

## 1. AC-P2-01 ~ AC-P2-08 逐条验收核对

| AC 编号 | 验收目标与交付摘要 | 核心实现与测试证据 | 结论 |
|---|---|---|---|
| **AC-P2-01** | **加性迁移与零漂移**：`V20261227__ai_review_insight_cache.sql` 新建 `biz_ai_review_insight`（`utf8mb4_unicode_ci`）及配对 `R20261227` 回滚脚本；`YdtApplication` `@MapperScan` 装配 `com.jiakao.ydt.reviewinsight.mapper`；MySQL 8.0 隔离库正反向演练与 18 版本全链零漂移。 | `V20261227` / `R20261227`、`YdtApplication`、`ReviewInsightMigrationContractTest`（4/4）、`FlywayBaselineSchemaContractTest`（4/4）、`FlywayMySqlIntegrationTest`（5/5） | **PASS** |
| **AC-P2-02** | **选校对比卡（`SCHOOL_COMPARE`）**：仅对 `GUEST` 与未报名 `STUDENT` 在查询驾校时派生（支持预算/C1/C2 确定性过滤并附加脱敏口碑标签）；未报名学员点击「一键预填报名」强覆盖 `form.schoolId` 并重载教练且支持多次切换；游客点击预填滚至 `#enroll` 展示预选提示条并在登录/注册链透传 `enrollSchoolId`；「在线咨询」复用 `handleInquireSchool`。 | `HomeChatActionCardDeriver`、`HomeChatReadRepository`、`AiActionCardList.vue`、`HomePage.vue`、`EnrollmentSection.vue`、`HomeChatActionCardDeriverTest`、`AiActionCardList.test.js`、`HomePage.test.js`、`EnrollmentSection.test.js` | **PASS** |
| **AC-P2-03** | **预约预填确认卡（`APPOINTMENT_PREFILL`）**：仅对已报名 `STUDENT` 派生，且排除“一般提前多久”类规则咨询问句；`defaultSubjectType` 为 `"SUBJECT2"`/`"SUBJECT3"`，同校启用教练（`sys_user.status=1`）上限 20，实时冲突探测并给出 3 个空闲候选时段（支持句级“下午 X 点”归一）；点「确认预约」调 `POST /api/appointments` 成功转为绿色回执并按 `(userId, messageId)` 持久化（登出/切号严格隔离），历史过期卡自动只读。 | `HomeChatActionCardDeriver`、`AiActionCardList.vue`、`HomeChatActionCardDeriverTest`、`AiActionCardList.test.js` | **PASS** |
| **AC-P2-04** | **薄弱专题开练卡（`SMART_DRILL_LAUNCH`）**：仅对已登录 `STUDENT` 在薄弱专题意图命中时派生，章节经 `ChapterNameNormalizer` 白名单校验；点击冒泡至 `HomePage.vue` 跳 `/app/mock-exam?subject=...&mode=smart-drill&chapter=...&count=...`，无缝衔接包 1 预填闭环（零改动 `MockExam.vue`）。 | `HomeChatActionCardDeriver`、`AiActionCardList.vue`、`HomePage.vue`、`HomeChatActionCardDeriverTest`、`AiActionCardList.test.js`、`HomePage.test.js` | **PASS** |
| **AC-P2-05** | **零破坏持久化契约**：`actionCards` 随既有 `biz_ai_message.data_sources_json` JSON 对象信封落库（超 16KB 优雅舍弃卡片不抛错、兼容扁平数组历史行），幂等恢复与游客 `localStorage`（计入 64KB 预算、空数组省略属性保护既有快照测试）完整保留；`HomeChatToolCatalog` 13 工具、`BizAiMessage` 13 字段、`OpenAiChatService` 零改动。 | `AiHistoryJsonCodec`、`AiConversationStore`、`AiConversationChatService`、`AiConversationService`、`AiHistoryJsonCodecActionCardsTest`、`AiConversation*Test`、`guestChatStorage.test.js`、`useAiChatSession.test.js` | **PASS** |
| **AC-P2-06** | **口碑 5 维底座与异步单飞精炼**：`ReviewLexiconAnalyzer` 确定性输出 5 维得分（无提及 `score=null` 不造假）与 `InsightTagVO`；`textReviewCount >= 2` 时按 `AgentModelResolver` → `HomeChatModelResolver` → 确定性底座三级回退单飞精炼（`<=8s`、`0` 重试、`AbortPolicy` 防单飞锁死）；`ON DUPLICATE KEY UPDATE` 列顺序防 `ai_generated=0` 覆盖同哈希 `1`；`CoachReviewSubmittedEvent` 事务提交后自动异步刷新。 | `ReviewLexiconAnalyzer`、`ReviewInsightLlmRefiner`、`ReviewInsightService`、`ReviewInsightEventListener`、`BizAiReviewInsightMapper`、`ReviewLexiconAnalyzerTest`、`ReviewInsightServiceTest` | **PASS** |
| **AC-P2-07** | **全端展示与严格权限隔离**：首页驾校榜单/详情分别接入 `GET /reviews/public/insights/batch`（纯缓存+词典 0 LLM）与 `GET /reviews/public/insights`（`SchoolDiscoverySection.vue` 保持纯展示零 API 导入，仅 `<span>` 渲染紧凑标签）；`SCHOOL` 在 `Dashboard.vue` 仅见本校主洞察与互斥 Top 5 亮点/待整改教练（0 批量 LLM）、`COACH` 在 `CoachStudents.vue` 仅见本人口碑、`ADMIN` 见全平台口碑；手动刷新受 30s 原子冷却（返回 HTTP `200` + 缓存 + `cooldownRemainingSeconds`）与 `AiRequestGuard.checkReviewInsightRefresh`（3 次/分钟）双保护；纯 SVG/CSS `ReviewInsightCard.vue` 零复用禁止组件与重型图表库。 | `ReviewInsightController`、`AiRequestGuard`、`ReviewInsightCard.vue`、`HomePage.vue`、`SchoolDiscoverySection.vue`、`Dashboard.vue`、`CoachStudents.vue`、`ReviewInsightControllerTest`、`ReviewInsightCard.test.js`、`Dashboard.test.js`、`CoachStudents.test.js`、`SchoolDiscoverySection.test.js` | **PASS** |
| **AC-P2-08** | **开关降级与全量门禁**：`ai.copilot.actions.enabled=false`、`ai.review-insight.enabled=false`、`ai.review-insight.llm-enabled=false` 均优雅降级；后端全量测试、打包、MySQL 8 实库迁移与前端全量测试、生产构建 100% 全绿，全部锁定契约 0 diff。 | 见 §2 全量实测记录 | **PASS** |

---

## 2. 最终全量验证实测（2026-12-26）

### 2.1 锁定资产零改动核验

| 验证项 | 字面命令 | 退出码 | 实测结果 |
|---|---|---:|---|
| 锁定契约 0 diff 核验 | `git diff main --stat -- vue/package.json springboot/src/main/resources/agent-graphs.yml springboot/src/main/java/com/jiakao/ydt/entity/BizAiMessage.java springboot/src/main/java/com/jiakao/ydt/ai/chatagent/HomeChatToolCatalog.java springboot/src/main/java/com/jiakao/ydt/service/OpenAiChatService.java database/jiakao_yidiantong.sql` | `0` | **空输出（0 行改动）**，确认前端零新增依赖、13 工具、`BizAiMessage` 13 字段、`OpenAiChatService`、`agent-graphs.yml` 与基线主脚本全部未动 |

### 2.2 后端与前端构建及全量回归门禁

| 验证项 | 工作目录与字面命令 | 退出码 | 实测结果 |
|---|---|---:|---|
| 后端全量单测 | `springboot/`：`mvn test` | `0` | **Tests run: 1733, Failures: 0, Errors: 0, Skipped: 18**（`01:19 min`；新增 33 项包 2 用例全部通过，18 项跳过为既有受控 MySQL / 真实模型 Key 外部环境门禁） |
| 后端生产打包与 JAR 核验 | `springboot/`：`mvn package -DskipTests` + `jar tf target/jiakao-ydt-server-1.0.0.jar \| Select-String db/migration` | `0` | **BUILD SUCCESS**；JAR 内精确包含 **18 份 `V*.sql`**（`V20260101` 至 `V20261227`）与 **0 份 `R*.sql`** |
| 前端全量单测 | `vue/`：`npm run test`（`vitest run`） | `0` | **Test Files 100 passed (100) \| Tests 1244 passed (1244)**（0 失败 / 0 跳过；新增 `AiActionCardList.test.js`、`ReviewInsightCard.test.js` 及多页联动用例，含 `MainLayout.test.js` 4 组菜单契约全绿） |
| 前端生产构建 | `vue/`：`npm run build`（`vite build`） | `0` | **✓ 4868 modules transformed, built in 12.03s**（零错误） |

### 2.3 真实 MySQL 8.0 迁移演练与零漂移校验

| 验证项 | 执行内容 / 字面命令 | 退出码 | 实测结果 |
|---|---|---:|---|
| 本地开发库 Flyway 迁移 | 使用 Flyway 11.7.2 将本地 `jiakao_yidiantong` 从 `v20261225` 增量迁移至 `v20261227` | `0` | `FLYWAY_LOCAL_SUCCESS=true EXECUTED=1 TARGET=20261227`（`00:00.076s`） |
| MySQL 8.0 隔离库正反向演练 + 18 版本全链零漂移校验 | `RUN_MYSQL_FLYWAY_TESTS=true` 下执行 `springboot/`：`mvn test -Dtest=FlywayBaselineSchemaContractTest,ReviewInsightMigrationContractTest,FlywayMySqlIntegrationTest` | `0` | **Tests run: 13, Failures: 0, Errors: 0, Skipped: 0**（`19.347 s`；覆盖：① 隔离库 `v20261225` → `V20261227`（`biz_ai_review_insight` 校验 `utf8mb4_unicode_ci`）→ `R20261227` 回滚零漂移 → 重放 `V20261227`；② 空库 18 版本全链迁移至 `v20261227` 与本地 `jiakao_yidiantong` 表/列/索引零漂移；③ 存量库基线 `20261227` 增量升级模拟 `V20261228`；④ `v20261225` 历史演练与校验和篡改/坏 SQL fail-fast） |

---

## 3. 独立整分支代码审查（`qa-reviewer`）与收口修复记录

在最终全量回归前由独立只读审查者完成全量 `git diff main` 审查，捕获并全部闭环修复 2 项 P0 与 5 项 P1 问题（均已补充对应回归单测并全绿）：

1. **[P0 已修复]** `ReviewInsightService` 异步精炼线程池原使用 `DiscardPolicy()`，队列满时静默丢弃任务导致 `inFlightTargets` 单飞锁永久泄漏；已改为 `AbortPolicy()` 并在 `catch (RejectedExecutionException)` 中立即释放单飞锁，新增 `rejectedAsyncSubmissionReleasesSingleFlightLockSoLaterCallsCanStillRefine` 回归单测。
2. **[P0 已修复]** `AiActionCardList.vue` `hydrateConfirmedFromStorage()` 在登出或切换账号时沿用内存 `confirmedMap` 并向新账号命名空间串写已预约回执；已升级 watcher 显式比对 `(prevUserId, prevMessageId)` 与 `(nextUserId, nextMessageId)`，仅对同用户 `temporary-*` 消息升级做迁移，其余切号/登出一律重置内存状态并新增跨账号隔离单测。
3. **[P1 已修复]** `HomeChatActionCardDeriver` 对学员默认咨询句「预约练车一般提前多久？」误触发 `APPOINTMENT_PREFILL`；已排除规则/提前多久类咨询问句（除非同时包含明确约车动词）并补单测。
4. **[P1 已修复]** `ReviewInsightService` 30 秒冷却原采用非原子检查+写入；已收敛为 `lastManualRefreshByKey.compute(...)` 原子冷却门控。
5. **[P1 已修复]** `Dashboard.vue` 与 `CoachStudents.vue` 并发请求存在旧 `GET` 覆写新 `POST /refresh` 风险；已引入单调递增 `insightLoadEpoch` / `latestInsightLoadId` 并在刷新路径递增防护。
6. **[P1 已修复]** `EnrollmentSection.vue` 游客预选误触 `loadCoaches` 且 `HomePage.vue` `logout()` 未清理 `selectedEnrollSchoolId`；已限定仅 `STUDENT` 态重载教练并在 `logout()` 清空预选态。
7. **[P1 已修复]** `HomeChatActionCardDeriver` 对「帮我约明天下午张教练3点练车」类句式因“下午”与“3点”不紧邻导致被钳位到 `07:00`；已补充句级下午回退（`1..7` 点 `+12` → `15:00:00`）并补单测。
