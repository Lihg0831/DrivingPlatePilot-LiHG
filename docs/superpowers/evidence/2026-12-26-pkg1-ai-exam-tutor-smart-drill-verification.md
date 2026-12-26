# 包 1：刷题、错题与复盘 AI 闭环验收证据报告

- **日期**：2026-12-26
- **特性分支**：`feat/ai-exam-tutor-and-smart-drill`
- **设计规格**：
  - 四包总路线图：[2026-12-26-ai-ux-empowerment-roadmap.md](../specs/2026-12-26-ai-ux-empowerment-roadmap.md)（v1.1，已终审通过）
  - 包 1 详细设计：[2026-12-26-pkg1-ai-exam-tutor-smart-drill-design.md](../specs/2026-12-26-pkg1-ai-exam-tutor-smart-drill-design.md)（v1.1，已终审通过）
- **实施计划**：[2026-12-26-pkg1-ai-exam-tutor-smart-drill.md](../plans/2026-12-26-pkg1-ai-exam-tutor-smart-drill.md)
- **目标锚点标签**：`post-pkg1-ai-exam-tutor-smart-drill`
- **数据库迁移**：**零 DDL（0 新增迁移脚本；`biz_mock_exam_session.mode` 实为 `varchar(16)`，原生容纳 `SMART_DRILL`）**

---

## 1. 验收结论摘要

| 验证维度 | 真实命令 | 退出码 | 结果摘要 |
| :--- | :--- | :---: | :--- |
| **后端全量测试** | `cd springboot; mvn -s ../.tools/maven-settings.xml test` | `0` | **Tests run: 1700, Failures: 0, Errors: 0, Skipped: 17**（新增 31 个包 1 用例，17 项均为既有外部环境门禁跳过） |
| **后端生产打包** | `cd springboot; mvn -s ../.tools/maven-settings.xml package -DskipTests` | `0` | `jiakao-ydt-server-1.0.0.jar` 构建成功，内含 17 份既有 `V*.sql`（0 新增迁移） |
| **前端全量测试** | `cd vue; npm.cmd test`（`vitest run`） | `0` | **98 passed (98) / 1217 passed (1217)**，0 失败 0 跳过（新增 4 文件、40 个用例） |
| **前端生产构建** | `cd vue; npx.cmd vite build` | `0` | **4863 modules transformed**，13.04s 产物构建成功 |
| **锁定契约零 diff 检查** | `git diff main --stat -- vue/package.json springboot/src/main/resources/agent-graphs.yml springboot/src/main/java/com/jiakao/ydt/entity/BizAiMessage.java springboot/src/main/java/com/jiakao/ydt/ai/chatagent/HomeChatToolCatalog.java database/` | `0` | 输出为空（**全部 5 项锁定资产 0 diff**） |

---

## 2. AC-P1-01 ~ AC-P1-12 逐条验收核对

| AC 编号 | 验收项 | 验证证据与对应测试 | 结论 |
| :--- | :--- | :--- | :---: |
| **AC-P1-01** | 登录学员在练习判题、交卷复盘与错题本触发单题流式 AI 讲题（先发 `meta` 含 RAG 证据与无答案相似题，再流式输出错因纠偏/口诀/易混对比，`DASHSCOPE_NATIVE` 增量输出 + `<think>` 剥离） | `QuestionTutorServiceTest`、`StreamingThinkTagFilterTest`、`ExamAiControllerTest`、`QuestionAiTutorDrawer.test.js`、`ExamFeedback.test.js`、`WrongBook.test.js` | **PASS** |
| **AC-P1-02** | 单题讲题最多 3 轮追问，超限服务端返回 SSE `event: error`、前端禁用输入，敏感内容脱敏 | `QuestionTutorServiceTest.followUpTurnsEnforce3TurnCapAndRedactSensitiveText`、`QuestionAiTutorDrawer.test.js` | **PASS** |
| **AC-P1-03** | **实战模拟零后门防作弊**：`SIMULATION` 活跃期拦截登录与公开讲题（SSE `event: error` + `EXAM_TUTOR_FORBIDDEN_DURING_SIMULATION`，零 HTTP 406），取消游客无 `sessionId` 放行后门，交卷保留 `max(expiresAt+5m, submittedAt+30m)` | `QuestionTutorServiceTest.antiCheatBlocksActiveSimulationAndGuestWithoutSession`、`ExamAiControllerTest`、`ExamWorkspace.test.js` | **PASS** |
| **AC-P1-04** | 首轮讲题命中 Redis Hash / 本地 LRU 缓存时 0 LLM 秒返；`QuestionController.update/delete` 联动原子按题失效并保留既有 2/3 参构造器 | `QuestionTutorCacheTest`、`QuestionTutorServiceTest`、`QuestionControllerP1Test`、`QuestionIndexSyncLinkageTest` | **PASS** |
| **AC-P1-05** | 游客及首页非学员角色在 `ExamHub` 严格按 `props.guest` 走 `/public` 接口（零 Bearer、防 403），复用 `ChatIdentityResolver.extractClientIp` 频控且不写库 | `ExamAiControllerTest`、`ai.test.js`、`request.test.js`、`ExamHub.integration.test.js` | **PASS** |
| **AC-P1-06** | `POST /mock-exams/start` 支持 `mode=SMART_DRILL`（40/40/20 + `chapter`/`seedQuestionIds` + `wrongBook` 互斥 + `drillTag`/`drillReason`/`drillPlan`）、`check()` 放行 `SMART_DRILL`、新增学员只读 `GET /mock-exams/chapters` | `SmartDrillAssemblerTest`、`MockExamSessionTest`、`MockExamControllerContractTest`、`MockExamSetup.test.js`、`useMockExamSession.test.js` | **PASS** |
| **AC-P1-07** | 双引擎熔断与优雅降级：单次批量 `embed(List<String>)` + `minScore` 过滤 + 60s 冷却熔断降级 `CHAPTER_LEXICAL`；游客 `SMART_DRILL` 强制词项零成本；零错题新学员返回高频摸底 | `QuestionSimilarityServiceTest`、`SmartDrillAssemblerTest` | **PASS** |
| **AC-P1-08** | 学员 Agent v2 `wrongCount > 0` 首动作升级为「按今日方案 AI 靶向开练」（`count=clamp(dailyTotalQuestions(), 10, 30)`），`BusinessDashboardView` 与 `dashboardFallback.js` 同步白名单 `count`，跳转自动预填 `SMART_DRILL` 与题量 | `StudentDashboardV2AndWrongBookChapterTest`、`DashboardComponents.test.js`、`MockExamSetup.test.js`、`MockExam.test.js` | **PASS** |
| **AC-P1-09** | 交卷 10 秒失分归因登录凭 `examId`、游客凭已提交 `sessionId` 同口径反查题库输出 `totalInExam`/`wrongRate`/`qTypeBreakdown`；纯 SVG 横向失分条 + 6s 异步 AI 点评；全对 0 LLM；超时平滑兜底 | `ExamResultReviewServiceTest`、`ExamResultAiReviewCard.test.js`、`ExamResult.test.js` | **PASS** |
| **AC-P1-10** | 交卷页点击「再来 10 题变体巩固」在 `MockExamPanel` 原地启动 `SMART_DRILL`（同步刷新 `ExamHub` 弹窗标题）；错题本点击「举一反三练 10 题」跳 `/app/mock-exam?...&autoStart=1` 自动开练并清理一次性 query | `MockExamPanel.test.js`、`ExamHub.integration.test.js`、`MockExam.test.js`、`WrongBook.test.js` | **PASS** |
| **AC-P1-11** | 切题、关闭抽屉、`<KeepAlive>` 切页/卸载立即 `abort` 在途流；`ai.exam-tutor.enabled=false` 时平滑确定性中文兜底 | `QuestionTutorServiceTest`、`QuestionAiTutorDrawer.test.js`、`MockExam.test.js` | **PASS** |
| **AC-P1-12** | 全部既有锁定契约（13 工具、`BizAiMessage`、4 组菜单、`golden/v1`、`vue/package.json`、既有构造器与前后端测试）0 破坏、全绿通过 | 见 §1 全量回归与零 diff 检查 | **PASS** |

---

## 3. 独立整分支代码审查（`qa-reviewer`）与收口修复记录

在最终门禁前由独立只读审查者 `qa-reviewer` 完成全量 `git diff main` 审查，捕获并全量修复了以下 2 项 P0 与 4 项 P1 问题（均已补充对应回归单测并全绿）：
1. **[P0 已修复]** `QuestionTutorService.metaExecutor` 嵌套提交同池自死锁：拆分独立 `metaDocExecutor` 承载文档检索、相似题检索在父线程并行执行并在 `finally` 强 `cancel(true)` 残留子 `Future`（新增 3 并发压测回归用例 `concurrentVectorMetaLookupsDoNotDeadlockAndFollowUpSkipsVectorEmbedding`）。
2. **[P0 已修复]** `MockExamSetup.vue` 异步 `watch(localMode)` 在 `<KeepAlive>` 重进时覆写 Agent 传入的 `questionCount`：为 `watch(localMode)` 增加 `{ flush: 'sync' }`（新增 `setProps({ mode: 'SMART_DRILL', questionCount: 25 })` 回归测试）。
3. **[P1 已修复]** `QuestionTutorService` 追问轮跳过远程 `embedQuery` 与双向量检索。
4. **[P1 已修复]** `QuestionAiTutorDrawer.vue` `buildConversationHistory()` 过滤失败或无答案的追问条目，避免白扣轮次或发送连续 `user` 消息。
5. **[P1 已修复]** `QuestionAiTutorDrawer.vue` 首帧前点「停止」或 `<KeepAlive>` 中断后，头部保持显示「开始解析 / 重新生成」按钮避免空挂抽屉。
6. **[P1 已修复]** `MockExam.vue` `onDeactivated()` 清空 `lastProcessedSignature`，确保重复点击同一 Agent 快捷入口可正常重置已完成 `RESULT` 态。
