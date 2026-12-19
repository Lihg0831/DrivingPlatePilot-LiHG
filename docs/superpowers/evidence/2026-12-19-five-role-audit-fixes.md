# 五角色真实工作台走查缺陷修复（P0 / P1 / P2）验收证据报告

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-19 |
| 问题来源 | 五角色真实浏览器走查（游客 / 学员 / 驾校 / 教练 / 管理员）与 10 条跨角色联动/权限核验（`L1`–`L10`），共定位 17 项缺陷（`DEF-01`–`DEF-17`）与多项体验优化项 |
| 开发分支 | `fix/five-role-audit-p0-p1-p2`（基于 `main` `42bedf1` 切出） |
| 批次提交链 | `24f3d9f`（P0）→ `99214cc`（P1）→ `599e814`（P2）→ `dc76bef`（历史测试契约对齐） |
| 数据库联动确认规则 | ① 驾校/管理员在 `/app/exam-reg` 标记「考试通过（`PASSED`）」时，自动单调推进 `sys_student.learning_stage`（`SUBJECT1→2..SUBJECT4→5`）；② 门户在线报名（`POST /api/student/enroll`）同步生成 `biz_enrollment` 记录（`source="门户在线报名"`、`status="APPROVED"`） |
| **最终验收结论** | **PASS（后端 1416/1416 + JAR 打包 + 前端 75 文件 / 1029 用例 + 生产构建全绿，批准 `--no-ff` 合并回 `main`）** |

> 说明：本报告中 Maven 命令按 `docs/refactor-specs/README.md` 通用字面格式书写；本机执行遵循 README §七的本地 Maven settings 约定。

---

## 1. P0 缺陷修复清单（提交 `24f3d9f`）

| 编号 | 缺陷与修复摘要 | 核心变更位置 |
|---|---|---|
| `DEF-01` | 题库实体 `BizQuestion.qType` 受 Jackson 首字母小写单字符属性命名规则影响序列化为 `qtype`，导致题库增改弹窗/列表题型错位；补齐 `@JsonProperty("qType")` + `@JsonAlias("qtype")` 与显式 `getQType()`/`setQType()`。 | `springboot/src/main/java/com/jiakao/ydt/entity/BizQuestion.java`、`QuestionControllerP1Test.java` |
| `DEF-02` | 非管理员（`STUDENT`/`COACH`/`SCHOOL`）调用 `GET /ai/agent-runs/{id}` 时仍返回 `graphId`、`orchestration`、`trajectory`、`toolTrace`、`modelName`、`modelAudit` 等技术诊断字段；在 `AgentRunQueryService.detail()` 统一按角色裁剪顶层字段与 `result`/`request` JSON 嵌套技术键，并保留 `ADMIN` 完整诊断视图。 | `springboot/src/main/java/com/jiakao/ydt/ai/history/AgentRunQueryService.java`、`AiAgentRunServiceTest.java`、`AiAgentRunDecompositionTest.java`、`AgentRunHistoryModelFieldsTest.java` |
| `DEF-05`（数据与乱码） | 清理本机库 `jiakao_yidiantong` 脏测试驾校 `sys_school.id=9`（`666`）及其关联测试账号 `sys_user.id=1000`（`123456`）与运行记录 `biz_ai_agent_run.id=12`（保留 8 所正常驾校）；修复公开驾校查询服务 `SchoolQueryService.java` 中文提示乱码。 | `springboot/src/main/java/com/jiakao/ydt/service/SchoolQueryService.java`、本机 MySQL `jiakao_yidiantong` |

---

## 2. P1 跨角色联动与核心管理能力补齐（提交 `99214cc`）

| 编号 | 修复与联动摘要 | 核心变更位置 |
|---|---|---|
| `DEF-03` | 门户在线报名 `StudentPortalService.enroll()` 注入 `BizEnrollmentMapper`，在事务内同步落盘 `biz_enrollment` 记录（`source="门户在线报名"`、`status="APPROVED"`），彻底打通门户报名与驾校/管理员招生线索台账联动。 | `StudentPortalService.java`、`StudentPortalServiceTest.java` |
| `DEF-04` | `ExamRegistrationCommandService` 在状态流转为 `PASSED` 时按科目单调推进 `sys_student.learning_stage`（科目一→2、科目二→3、科目三→4、科目四→5，不回退）；`GlobalExceptionHandler` 显式处理 `HttpRequestMethodNotSupportedException` 返回业务码 `405`；`ExamRegistration.vue` 对 `APPROVED` 行开放「考试通过」按钮。 | `ExamRegistrationCommandService.java`、`GlobalExceptionHandler.java`、`ExamRegistration.vue`、`ExamRegistrationCommandServiceTest.java` |
| `DEF-05`（管理 UI）/ `DEF-11` / `ADMIN-UX-01` / `ADMIN-UX-03` / `SCHOOL-UX-01` / `SCHOOL-UX-03` | 补齐驾校列表编辑与启停操作（`SchoolController`/`SchoolList.vue`）；账号列表新增管理员启停开关、学员学习阶段调整、级联驾校/教练下拉选择器（替换裸数字 ID 输入，且 `CoachController` 仅允许 `ADMIN` 按 `schoolId` 筛选），并对 `SCHOOL` 角色隐藏管理员/驾校筛选标签；教练学员抽屉同步支持阶段调整；招生录入接口补齐 `@NotBlank(message=...)` 友好校验文案。 | `UserListVO.java`、`UserController.java`、`CoachOptionVO.java`、`CoachController.java`、`SchoolController.java`、`EnrollmentController.java`、`SchoolList.vue`、`UserList.vue`、`CoachStudents.vue`、`P1LinkageAndAdminControlsTest.java` |

---

## 3. P2 AI 去技术化、模型配置、练习链路与五端交互打磨（提交 `599e814` & `dc76bef`）

### 3.1 后端改动
- **`DEF-06`（状态码中文语义统一）**：`AggregateLabelCatalog` 新增 `"1"`（`已启用`）/`"0"`（`已停用`），`RoleAgentFactMapper.selectAdminOnboarding` 显式映射 `ACTIVE`/`DISABLED`，`BusinessDashboardAssembler` 与 `RoleAgentNarrativeTemplates` 同步识别，并与 `vue/src/utils/labelMaps.js` 保持一致。
- **`SCHOOL-UX-02` & `COACH-UX-03`（非管理员 AI 文案去技术化）**：新增 `NonAdminNarrativeSanitizer` 并接入 `AgentRunQueryService.detail()`/`list()`，仅对非管理员剥离 `[降级]本次运行提前结束...` / `[降级]交付物未通过事实约束...` 与泄露英文字段/枚举（`theoryPractice`、`wrongQuestionCount`、`latestScore`、`passRate`、`coachReviews`、`reviewCount`、`coach_count`、`BOOKED`/`PENDING`/`APPROVED`/`REJECTED` 等），保留机器契约与 `ADMIN` 原始诊断文本。
- **`DEF-16`（教练学员列表账号与预约时间格式）**：`CoachStudentVO` 补齐 `username`，`CoachStudentService` 输出 `yyyy-MM-dd HH:mm`（消除 ISO `T` 分隔符）。
- **`ADMIN-UX-04` / `COACH-UX-02` / `STUDENT-UX-01`（服务端检索与筛选）**：`QuestionController.page` 增可选 `chapter`/`keyword`；`ExamRegistrationController.page` 结合 `UserDisplayService.findStudentIdsByKeyword` 增可选 `status`/`keyword`（严格保持角色数据范围）；`WrongBookController.page` 增可选 `subject`（`1`/`4`）且分页总数准确；三处均保留旧签名兼容重载。
- 新增 `P2AuditFixesBackendTest.java`（6/6 通过），并将受 `DEF-02` 影响的 3 个既有测试（`AgentModelShowcaseIntegrationTest`、`AgentObservabilitySpanAndMetricsTest`、`Stage5LegacyTrajectoryCompatTest`）升级为同时验证「非管理员脱敏 + 管理员完整诊断兼容」。

### 3.2 前端与静态资源改动
- **`DEF-07`（模型配置 ENV 回退显式提示与测试）**：`AgentModelScopeCard.vue` 在 `GLOBAL` 回退已配置环境变量时明确显示 `Key: 已配置 (ENV)`；`agentModelForm.js` 与 `AgentModelSettings.vue` 测试回退配置时传递 `apiKeyAction: 'KEEP'`。
- **`DEF-08` & `STUDENT-UX-01`（错题巩固链路贯通）**：错题巩固模式下隐藏 `SIMULATION` 入口、展示 `错题巩固模式` 标识与 `错题巩固 · 随机做题` 标题、默认题量取当前 `wrongCount`、剥离 `EXAM_MODE_INVALID:` 原始前缀；`/app/mock-exam` 支持 `错题巩固` 开关与 `?mode=wrong-book&subject=...` 直达；`WrongBook.vue` 新增科目筛选与「开始错题巩固」入口。同步对齐 `ExamHub.integration.test.js` 断言（`questionCount: 7`）。
- **`DEF-09`（首页驾校弹窗移动端适配）**：`SchoolDiscoverySection.vue` `<el-dialog>` 改为 `width="min(92vw, 680px)"`。
- **`DEF-10`（考场路线示意图本地化）**：新增本地矢量图 `vue/public/images/exam-routes/subject2-schematic.svg`，更新 `database/jiakao_yidiantong.sql`（第 751–755 行）及本机库 `biz_exam_route` `id=25..29` 为本地路径，并在 `VenueList.vue` 增加 `<template #error>` 图片加载兜底。
- **`DEF-12` / `DEF-13` / `GUEST-UX-02`（表单校验与登录注册健壮性）**：`EnrollmentList.vue` 增前端必填校验；`Login.vue`、`Register.vue`、`RegisterCoach.vue`、`RegisterSchool.vue` 统一 `try/catch` 消除未捕获 Promise 拒绝，优化 `<480px` 移动端内边距/顶部标签/互链、`autocomplete` 与错误提示文案。
- **`DEF-14` / `DEF-15`（首页题库焦点与 CTA 优化）**：`ExamHub.vue` 增 `tabindex="-1"`、开考焦点管理与 `Escape` 监听（避让确认框）；`ExamResult.vue` 去除重复 `"用时 "`；`HomeHero.vue` 对已登录非学员角色展示「进入工作台」。
- **`DEF-16` / `DEF-17` / `STUDENT-UX-02` / `STUDENT-UX-03`（日期约束、空态与跨账号缓存隔离）**：`AppointmentList.vue` 修复角色空态文案、禁用历史日期并优化移动端日期弹层；`ExamRegistration.vue` 禁用历史日期并接入教练服务端筛选；抽离 `vue/src/utils/officialInfoCache.js` 并在 `useUserStore.clearAuth()` 自动清空缓存防止跨账号残留。
- **`ADMIN-UX-02` / `ADMIN-UX-04` / `COACH-UX-04` / `COACH-UX-05` / `GUEST-UX-01` / `GUEST-UX-03`**：`KnowledgeBase.vue` 增量索引接入 `WsConfirmDialog` 二次确认；`QuestionList.vue` 增章节/关键词筛选；`TrainingList.vue` 无名下学员时展示提示并禁用保存；`MockRecords.vue` 将 `#` 序号列移至首位；`HomePage.vue` 优化移动端导航换行与「驾校入驻」可达性；`useHomeMotion.js` 在平滑滚动期间短暂锁定 scroll-spy（`900ms`）消除导航跳闪。

---

## 4. 全量验证实测（基线提交 `dc76bef`，2026-12-19）

| 验证项 | 工作目录与字面命令 | 退出码 | 实测结果 |
|---|---|---:|---|
| 后端全量测试 | `springboot/`：`mvn -B test` | `0` | **Tests run: 1416, Failures: 0, Errors: 0, Skipped: 15**（`56.082 s`，外部在线/隔离环境门禁按约定跳过） |
| 后端生产打包 | `springboot/`：`mvn -B package -DskipTests` | `0` | **BUILD SUCCESS**（`4.599 s`，`target/jiakao-ydt-server-1.0.0.jar` 重打包成功，内含 13 份 Flyway 迁移脚本） |
| 前端全量测试 | `vue/`：`npm run test` | `0` | **Test Files 75 passed (75) \| Tests 1029 passed (1029)**（`57.81 s`，含新增 `P2AuditFixesFrontend.test.js` 8/8） |
| 前端生产构建 | `vue/`：`npm run build` | `0` | **✓ 4821 modules transformed, built in 18.92s**；已核验 `dist/images/exam-routes/subject2-schematic.svg` 存在 |

### 数据库实库核验记录（本机 MySQL 8 `jiakao_yidiantong`）
- 零表结构变更（`database/migrations/` 保持 13 份既有迁移脚本不变）。
- 脏测试数据已清理：`sys_school.id=9`、`sys_user.id=1000`、`biz_ai_agent_run.id=12` 已删除，当前保留 8 所正常驾校。
- 考场路线图已切换：`biz_exam_route` `id=25..29` 的 `image_url` 已更新为 `/images/exam-routes/subject2-schematic.svg`，与 `database/jiakao_yidiantong.sql` 保持一致。
