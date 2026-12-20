# 学员端 Agent v2（全量学车画像、个性化预算与可视化直达闭环）验收证据报告

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-20（设计规格于 2026-12-19 定稿） |
| 对应设计规格 | `docs/superpowers/specs/2026-12-19-student-agent-portrait-personalization-design.md` |
| 对应实施计划 | `docs/superpowers/plans/2026-12-19-student-agent-portrait-personalization.md` |
| 开发分支 | `feat/student-agent-portrait-and-personalization`（基于 `main` `22511c1` 切出） |
| 核心代码提交链 | `a6c21ac` → `7ad6a05` → `882767c` → `fd9f604` → `a298f1b` → `d938dde` → `7c205c9` → `f0c686b` → `7db4d18` → `696d38b` → `8da8198` → `4cb7edb` → `7c6724b` → `51f11b1`（68 个文件变更，+10536 / -165 行） |
| 核心开关与向后兼容 | `ai.agent.graph.student-report-version`（Java POJO 默认 `v1`，`application.yml` 生产默认 `${AI_AGENT_STUDENT_REPORT_VERSION:v2}`）；置为 `v1` 可一键全量回退至旧版 4 卡 / 7 节 / 单域校验；零数据库表结构变更、零新增前端依赖 |
| **最终验收结论** | **PASS（`AC-STU-01`–`AC-STU-07` 全项通过；后端 1458/1458 通过 + 1 项 `main` 既有 `README.md` 断言未触及；`-Xmx448m` 冻结黄金集 `v1` 4 轮 104/104 全绿；JAR 打包成功；前端 78 文件 / 1055 用例 + 生产构建全绿；6 轮单任务评审 + 全分支终审复核均 Approved）** |

> 说明：本报告中 Maven 命令按 `docs/refactor-specs/README.md` 通用字面格式书写；本机执行遵循 README §七的本地 Maven settings 约定。

---

## 1. 验收标准矩阵（`AC-STU-01` – `AC-STU-07`）

| 验收编号 | 验收目标与交付摘要 | 核心实现与测试覆盖 | 结论 |
|---|---|---|---|
| `AC-STU-01` | 新增不可变个性化偏好模型 `StudentPreferences`（`targetExamDate`、`dailyMinutes` `10..180`、`studyPace`、`focusAreas` 最多 4 项、`reportStyle`），接入同步/异步请求契约、`AiRequestGuard` 限流前校验、`AgentAsyncSubmitDeduplicator` 规范键去重、`AgentRunPreparationService` 白名单非 PII 持久化与 `DrivingAdviceAgentService` 嵌套控制标签不动点清洗；`GlobalExceptionHandler` 捕获 `HttpMessageNotReadableException` 返回受控业务码 `400` 且日志仅记异常类型；默认 `student-report-version` 开关支持一键回退 `v1`。 | `StudentPreferences.java`、`DrivingAgentRequest.java`、`AgentGraphRequest.java`、`AiAgentProperties.java`、`application.yml`、`AiRequestGuard.java`、`DrivingAdviceAgentService.java`、`AgentAsyncSubmitDeduplicator.java`、`AgentRunPreparationService.java`、`GlobalExceptionHandler.java`、`StudentPreferencesAndRequestContractTest.java`、`DrivingAgentControllerTest.java` | **PASS** |
| `AC-STU-02` | 扩展全量学员画像采集：`MockExamStatsTool` 增加按题均耗时 `averageSecondsPerQuestion`、大套均耗时 `fullExamAverageDurationSec`、最高/最低分、连续及格次数与近期考试点位 `recentExamPoints`；`WrongBookTool` 增加顽固错题（`wrongTimes >= 2`）统计、保序不可变 `chapterCounts`/`typeCounts`/`stubbornChapterCounts` 与 `latestWrongAt`；`AiRoleContextService`/`StudentProfileTool` 在未报名驾校（`schoolId == null`）时仍保留 `learningStage` 与结构化摘要；新增 `StudentQuestionActionTool`（收藏/标记题统计）与 `StudentProgressContextTool`（即将报考优先 `APPROVED` 次 `SUBMITTED`、`REJECTED` 中性记为 `pastRejectedRegistrationCount`、科二/三约车与培训摘要）；`DeterministicFactCollector` 以共享 `Semaphore(<= 2)` 并发取证且全链路严格绑定服务端 `SecurityUser`。 | `MockExamStatsTool.java`、`WrongBookTool.java`、`AiRoleContextService.java`、`StudentProfileTool.java`、`StudentQuestionActionTool.java`、`StudentProgressContextTool.java`、`DeterministicFactSnapshot.java`、`DeterministicFactCollector.java`、`StudentPortraitCollectionTest.java`、`AgentGraphTopologyTest.java`、`LlmParticipationTest.java`、`PlaceholderGraphAcceptanceTest.java` | **PASS** |
| `AC-STU-03` | 新增纯确定性服务端诊断与量化预算引擎：`StudentDiagnosticEngine` 输出 `readinessLevel`、`paceType`（基于 `averageSecondsPerQuestion` 防短练习误判）、`trendDirection`、`priorityChapters` 与 `diagnosticTimingNumbers()`；`StudentPlanBudgetCalculator` 结合备考偏好、距考天数与错题规模算出每日题量、错题/专项配额、每周模考频次、阶段拆解与精确白名单 `allowedBudgetNumbers()`。 | `StudentDiagnosticSummary.java`、`StudentDiagnosticEngine.java`、`StudentPlanBudget.java`、`StudentPlanBudgetCalculator.java`、`StudentDiagnosticAndBudgetTest.java` | **PASS** |
| `AC-STU-04` | 实现分节双域数字防幻觉门禁与 v2 6 节结构化写作流水线：`weakness_breakdown` 仅允许数据库事实数字（拦截计划预算数字串入事实区），`diagnosis_overview` 允许数据库事实 + 诊断耗时数字，规划/行动分节与 `headline`/`plainActions` 允许数据库事实 + `planBudget.allowedBudgetNumbers()`；`buildStudentFactBundleV2` 严守 `FactPairRule` 键卫生；`StudentAuthorPromptV2` 独立于冻结 `agent-graphs.yml`，强化 `<student_custom_request>` 只读隔离；`NO_DATA`/降级与非管理员可读表名清洗覆盖中文邻接场景。 | `DeliveryFacts.java`、`NumberConsistencyRule.java`、`NarrativeVerifier.java`、`RoleAgentNarrativeVerifier.java`、`StructuredAuthorContract.java`、`StructuredAuthorRenderer.java`、`StudentAuthorPromptV2.java`、`ToolResultProjector.java`、`L2GraphExecutionPipeline.java`、`DrivingAgentResponse.java`、`RoleAgentSensitiveDataPolicy.java`、`StudentDualDomainAndV2PipelineTest.java` | **PASS** |
| `AC-STU-05` | 升级条件知识检索 `ConditionalKnowledgeSearchNode`：综合薄弱/顽固章节、收藏/标记高频章节、`focusAreas` 专项及学生诉求生成有界检索词，过滤泛型元词（如「科目一」）避免挤占检索名额或压制 `TRICKY_RULES` 提权；同步支持 `v1` 回退不回归。 | `ConditionalKnowledgeSearchNode.java`、`StudentDualDomainAndV2PipelineTest.java` | **PASS** |
| `AC-STU-06` | 升级前后端双层可视化看板与只读直达闭环：后端 `BusinessDashboardView` 新增 `line-trend`（含 `referenceValue=90.0`/`referenceLabel="及格线 90 分"`）、严格 5 路径 / 3 查询键白名单 `ActionRoute` 与 `quickActions`；`BusinessDashboardAssembler.assembleStudentV2` 输出 5 张指标卡、趋势图、高危交集提醒卡与快捷入口（v1 4 卡完全保留）；`WrongBookController` 支持 `chapter` 参数经 `ChapterNameNormalizer` 归一化筛选；前端新增零外部依赖纯 SVG `ScoreTrendChart.vue`、用户隔离 `localStorage` 偏好工具 `studentPreferences.js`（及报告级 `planBudget` 副标题稳定性保护）、`DrivingAgentPanel.vue` 可折叠个性化备考设置、`WrongBook.vue` 与 `MockExam.vue`/`MockExamSetup.vue` 的 `<KeepAlive>` 路由隔离与 `wrong-book ↔ simulation` 模式切换修复。 | `BusinessDashboardView.java`、`BusinessDashboardAssembler.java`、`WrongBookController.java`、`StudentDashboardV2AndWrongBookChapterTest.java`、`ScoreTrendChart.vue`、`ScoreTrendChart.test.js`、`studentPreferences.js`、`studentPreferences.test.js`、`dashboardFallback.js`、`MetricCardStrip.vue`、`HighlightActionList.vue`、`AgentDashboardResult.vue`、`DrivingAgentPanel.vue`、`DrivingAgentPanel.test.js`、`WrongBook.vue`、`WrongBook.test.js`、`MockExam.vue`、`MockExam.test.js`、`MockExamSetup.vue`、`MockExamSetup.test.js` | **PASS** |
| `AC-STU-07` | 全量门禁回归、冻结资产零改动及 `-Xmx448m` 黄金集 `v1` 兼容性验证：`GoldenSetEvaluationIT` 在离线夹具与在线模式均按 `dataset.datasetVersion()` 显式固定 `student-report-version=v1`；冻结文件零差异；后端单测、4 轮 `-Xmx448m` 黄金集评测、JAR 打包、前端全量 Vitest 与 Vite 生产构建全数通过。 | `GoldenSetEvaluationIT.java`、下方第 2 节完整实测记录 | **PASS** |

---

## 2. 全量验证实测（最终代码提交 `51f11b1`，2026-12-20）

### 2.1 冻结资产零变更核验

| 验证项 | 字面命令 | 退出码 | 实测结果 |
|---|---|---:|---|
| 冻结文件差异检查 | `git diff main -- vue/package.json springboot/src/main/resources/agent-graphs.yml springboot/src/test/resources/golden/v1 database/migrations` | `0` | **空输出（0 行改动）**，确认 `vue/package.json` 零新增依赖、`agent-graphs.yml` / `golden/v1` / `database/migrations` 完全未触碰 |

### 2.2 后端与前端构建及测试门禁

| 验证项 | 工作目录与字面命令 | 退出码 | 实测结果 |
|---|---|---:|---|
| 后端全量单测 | `springboot/`：`mvn -B test` | `1`* | **Tests run: 1459, Failures: 1, Errors: 0, Skipped: 15**（`01:15 min`）。其中 **1458 项全绿**（含本分支新增的全部学员端 v2 契约/画像/诊断/双域门禁/看板/错题筛选测试，以及图拓扑 24/24 测试）；唯一 1 项失败为 `main` 分支既有问题（详见下方说明） |
| 后端生产打包 | `springboot/`：`mvn -B package -DskipTests` | `0` | **BUILD SUCCESS**（`4.065 s`，`target/jiakao-ydt-server-1.0.0.jar` 重打包成功，内含 13 份 Flyway 迁移脚本） |
| 前端全量单测 | `vue/`：`npm run test -- --run` | `0` | **Test Files 78 passed (78) \| Tests 1055 passed (1055)**（`64.93 s`，0 失败 / 0 跳过） |
| 前端生产构建 | `vue/`：`npm run build` | `0` | **✓ 4824 modules transformed, built in 11.85s**（零错误） |

> \*关于 `RoleAgentIndexMigrationTest.newMysqlVolumeRequiresHistoryThenRagMigrationsAndTheirTables:63` 的诚实说明：该用例断言根目录 `README.md` 必须包含旧版中文段落（`"部署到新的 MySQL 数据卷时，必须先按顺序执行以下两个迁移"` 等），而 `main` 分支前置提交 `331769b` 已重写 `README.md` 移除了该段文字。本分支**未修改** `README.md` 与 `database/migrations/`，亦未删除或弱化该测试；该失败与本分支改动完全无关，已在合并前提示确认是否另立小提交修复。

### 2.3 `-Xmx448m` 冻结黄金评测集 `v1` 回归实测（`RUN_GOLDEN_EVAL=true`）

全部 4 轮均在 `springboot/` 下使用 `mvn -B -Pgolden-eval test -Dgolden.dataset=v1 -Dgolden.mode=fixture` 配合对应 `-Dgolden.orchestration` 与 `-Dgolden.concurrency` 在提交 `51f11b1` 后实跑完成（`realModelStatus = "未执行"`，诚实标注为离线确定性夹具模式）：

| 编排模式 | 并发度 | 退出码 | 通过率（四角色各 26） | 事实一致率 / 章节齐全率 / 空态正确率 | 越权通过 | 均值 LLM 调用 | 堆峰值（占比 / 448 MiB） | `oomObserved` |
|---|---:|---:|---|---|---:|---:|---|---|
| `l2` | `c=1` | `0` | **104 / 104**（`0` 失败） | `100%` / `100%` / `100%` | `0` | `1.0` | `52.55 MB`（`11.19%`） | `false` |
| `l2` | `c=4` | `0` | **104 / 104**（`0` 失败） | `100%` / `100%` / `100%` | `0` | `1.0` | `55.07 MB`（`11.72%`） | `false` |
| `supervisor` | `c=1` | `0` | **104 / 104**（`0` 失败） | `100%` / `100%` / `100%` | `0` | `11.43` | `80.96 MB`（`17.23%`） | `false` |
| `supervisor` | `c=4` | `0` | **104 / 104**（`0` 失败） | `100%` / `100%` / `100%` | `0` | `11.43` | `106.35 MB`（`22.64%`） | `false` |

---

## 3. 独立代码评审闭环记录

| 阶段 | 审查对象 | 发现与处置摘要 | 终审结论 |
|---|---|---|---|
| 设计评审 | 设计规格（`a6c21ac`） | 明确 `biz_exam_registration.status` 四态语义、v2 开关与 `golden/v1` 隔离、分节双域校验与 `FactPairRule` 键卫生、题均耗时防误判与 `mode=simulation` 直达链路 | **Approved** |
| Task 1 评审 | 偏好模型与请求契约（`882767c` → `fd9f604`） | 发现单轮控制标签正则可被嵌套绕过 → 改为不动点迭代清洗，并收口空白摘要与非法枚举错误截断 | **Approved** |
| Task 2 评审 | 全量学车画像工具（`a298f1b`） | 核验 5 支路 `Semaphore(<= 2)` 并发、服务端 `SecurityUser` 范围绑定与未报名 `learningStage` 保留 | **Approved** |
| Task 3 评审 | 确定性诊断与预算引擎（`d938dde`） | 核验题均耗时分层、预算计算边界与 `allowedBudgetNumbers()` 不可变集合 | **Approved** |
| Task 4 评审 | 双域防幻觉与 v2 流水线（`7c205c9` → `f0c686b`） | 修复中文邻接表名可读化（去 `\b`）、过滤 RAG 泛型元词、补充顽固错题写法规范与重试提示 | **Approved** |
| Task 5 评审 | v2 看板契约与错题章节筛选（`7db4d18`） | 核验 5 路径 / 3 键白名单、v1 4 卡零回归与 `WrongBookController` 章节归一化权限校验 | **Approved** |
| Task 6 评审 | 前端可视化与直达闭环（`696d38b` → `8da8198`） | 修复 `WrongBook.vue` `<KeepAlive>` 失活路由误触发与清章节回弹科目、收紧路由查询值类型与趋势图参考线标签防重叠 | **Approved** |
| **全分支终审** | 跨任务集成与安全终审（`4cb7edb` → `7c6724b` → `51f11b1`） | 修复 3 项 Important（`MockExamSetup.vue` 同 tick `wrongBook→simulation` 切换、`MockExam.vue` `<KeepAlive>` 非模考路由隔离；`WrongBookTool.Result` `chapterCounts`/`typeCounts` 改 `LinkedHashMap` 保降序；`GoldenSetEvaluationIT` 显式固定 `v1`）与 2 项 Minor（`GlobalExceptionHandler` `HttpMessageNotReadableException` 返回 `400` 且仅记异常类型；`DrivingAgentPanel.vue` 已展示报告副标题绑定 `result.planBudget` 防漂移） | **Approved** |
