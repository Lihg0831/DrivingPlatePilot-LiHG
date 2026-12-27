# 首页全景拿证路线图、跳转过场明暗适配与 12123 站内约考协同工作台验收证据

| 项目 | 记录 |
|---|---|
| 验收日期 | 2026-12-27 |
| 设计规格 | `docs/superpowers/specs/2026-12-27-roadmap-portal-theme-and-exam-workbench-design.md` |
| 开发分支 | `feat/roadmap-portal-theme-and-exam-workbench`（`--no-ff` 合并至 `main`，锚点 `post-roadmap-portal-theme-and-exam-workbench`） |
| 数据库迁移 | **1 份加性迁移**：`database/migrations/V20261229__exam_official_booking_sync.sql` 与配对回滚 `R20261229__exam_official_booking_sync.sql`（`biz_exam_registration` 追加 3 个可空列 `official_booking_status` / `official_receipt_no` / `official_booked_at`；Flyway 链扩展至 **20 份 `V*.sql`**，本地 `jiakao_yidiantong` 已同步至 `v20261229`） |
| 依赖变更 | `springboot/pom.xml` 与 `vue/package.json` **零新增依赖**（0 diff） |
| **最终验收结论** | **PASS（`AC-UX-01`–`AC-UX-05`、`AC-EX-01`–`AC-EX-04` 全 9 项验收通过；后端全量 1806 tests 0F/0E/20 外部跳过；MySQL 8.0 隔离库 20 版本全链与 `V20261229`/`R20261229` 正反向重放 11/11 零漂移；前端全量 114 文件 / 1322 tests 与 Vite 4883 模块构建全绿）** |

---

## 1. 验收标准逐项核对

| AC 编号 | 交付内容与核验要点 | 关键文件与测试 | 结论 |
|---|---|---|---|
| **AC-UX-01 / AC-UX-02** | `WorkspacePortalOverlay.vue` 接入 `useWorkspaceTheme().isDark`，默认输出 `data-portal-theme="light"`（`#f7f8fa` 浅色画布 + `color-scheme: light` + 钴蓝轨道光环与深色文字），仅在用户启用深色工作台时切换为 `data-portal-theme="dark"`（`#09090b` + `color-scheme: dark`）。 | `WorkspacePortalOverlay.vue`、`WorkspacePortalOverlay.test.js`（5/5）、`tokens.test.js`（2/2） | **PASS** |
| **AC-UX-03 / AC-UX-04 / AC-UX-05** | `HomePage.vue` 将 `.flow-exam-band` 升级为全宽单列纵向堆叠（路线图与模拟考试均全宽舒展）；`LearningFlowSection.vue` 升级为顶部拿证进度总览卡 + 横向 4 站公路里程碑轨（已完成勾选/当前蓝脉冲/待解锁）+「展开 4 科全景对比」切换 + 双栏全宽科目详情卡（考试指标、必考项目/考点、2 条避坑贴士）并打通 `ExamHub`（刷题 & 科三灯光盲测）、`SchoolDiscovery` 与 `HomeAiSection`/`AiChatPanel.prefillPrompt` 联动。 | `LearningFlowSection.vue`、`HomePage.vue`、`ExamHub.vue`、`HomeAiSection.vue`、`AiChatPanel.vue`、`LearningFlowSection.test.js`（11/11）、`HomePage.test.js`（44/44） | **PASS** |
| **AC-EX-01** | 新增 `V20261229` / `R20261229` 加性迁移在 `biz_exam_registration` 追加 3 个可空列，历史行 100% 兼容；真实 MySQL 8.0 本地同步至 `v20261229`，隔离库 20 版本全链与正反向回滚重放零漂移。 | `V20261229__exam_official_booking_sync.sql`、`R20261229__exam_official_booking_sync.sql`、`FlywayBaselineSchemaContractTest`（4/4）、`FlywayMySqlIntegrationTest`（7/7） | **PASS** |
| **AC-EX-02 / AC-EX-03** | 新增 `ExamReadinessService` / `ExamReadinessDto`（`GET /exam-registrations/readiness`：基于服务端登录身份校验驾校建档与阶段、162 号令挂科 10 日冷却期与最早可约日、进行中去重及模考/培训充分度）与 `ExamRegistrationCommandService.syncOfficialBooking`（`PUT /exam-registrations/{id}/official-booking`：强校验本人归属 + `APPROVED` 主状态 + 白名单状态 + 控制字符清洗与 64 字符限长）。 | `BizExamRegistration.java`、`ExamReadinessDto.java`、`ExamReadinessService.java`、`ExamRegistrationCommandService.java`、`ExamRegistrationController.java`、`ExamReadinessAndOfficialBookingTest`（6/6）、`ExamRegistrationCommandServiceTest`（5/5） | **PASS** |
| **AC-EX-04** | 新增 `ExamCollaborationWorkbench.vue`（四步协同进度条、分科考前自检、一键预填提交/去模拟刷题、过审 12123 约考指引卡、无障碍 `role="status"` 一键复制备忘）与 `ExamOfficialSyncDialog.vue`（12123 官方 4 步指引 + 122 官网直达 + 站内状态与受理编号登记）；`ExamRegistration.vue` 全角色透出 12123 协同进度徽章与受理号。 | `biz.js`、`ExamCollaborationWorkbench.vue`、`ExamOfficialSyncDialog.vue`、`ExamRegistration.vue`、`biz.test.js`（14/14）、`ExamCollaborationWorkbench.test.js`（3/3）、`ExamRegistration.test.js`（26/26） | **PASS** |

---

## 2. 真实命令验证记录

| 验证项 | 命令与范围 | 退出码 | 实测结果 |
|---|---|---:|---|
| 后端全量单测 | `springboot/`：`mvn -B test` | `0` | **Tests run: 1806, Failures: 0, Errors: 0, Skipped: 20**（`01:46 min`；含新增 6 项 `ExamReadinessAndOfficialBookingTest` 全绿，20 项跳过为受控 MySQL / 真实模型 Key 门禁） |
| 本地 MySQL 8.0 迁移同步 | 基于 `springboot/target/classes/db/migration`（20 份 `V*.sql`）增量迁移 `jiakao_yidiantong` | `0` | **`FLYWAY_LOCAL_SUCCESS=true EXECUTED=1 TARGET=20261229`**（`107ms`，21 条历史/迁移校验通过） |
| MySQL 8.0 20 版本隔离库与正反向演练 | `RUN_MYSQL_FLYWAY_TESTS=true` 下执行 `mvn -B test -Dtest=FlywayBaselineSchemaContractTest,FlywayMySqlIntegrationTest` | `0` | **Tests run: 11, Failures: 0, Errors: 0, Skipped: 0**（`31.657s`；空库 20 版本全链与本地库零漂移、`20261229` 基线+模拟 `V20261230`、以及 `V20261229` 正向 → `R20261229` 回滚零漂移 → 重放全绿） |
| 后端 JAR 迁移包核验 | `jar tf springboot/target/jiakao-ydt-server-1.0.0.jar \| Select-String db/migration/` | `0` | 精确包含 **20 份 `V*.sql`**（`V20260101` 至 `V20261229`）与 **0 份 `R*.sql`**（注：本机宿主机其他进程持有 `target/jiakao-ydt-server-1.0.0.jar` 文件句柄导致 `spring-boot:repackage` 重命名 `.original` 报错，关闭持有进程后即可正常 repackage） |
| 前端全量单测 | `vue/`：`npm run test`（`vitest run`） | `0` | **Test Files 114 passed (114) \| Tests 1322 passed (1322)**（`109.82s`，0 失败 / 0 跳过） |
| 前端生产构建 | `vue/`：`npm run build`（`vite build`） | `0` | **✓ 4883 modules transformed, built in 20.36s**（零错误） |
| 零新增依赖校验 | `git diff --stat springboot/pom.xml vue/package.json` | `0` | **空输出（0 行改动）** |
