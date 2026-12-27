# 首页全景拿证路线图、跳转过场明暗适配与 12123 站内约考协同工作台设计规格

- 日期：2026-12-27
- 分支：`feat/roadmap-portal-theme-and-exam-workbench`
- 目标范围：
  1. **首页「拿证路线图」独立全宽横向里程碑升级**（方案 A）
  2. **首页 ↔ 工作台跳转过场配色随主题适配**（默认浅色，深色仅在用户开启深色工作台后生效）
  3. **交管 12123 站内「约考协同工作台」端到端闭环**（资格自检 + 校内审核 + 12123 指引与一键复制 + 受理回执登记与全角色可见）

## 1. 交付项与验收标准（AC）

### 1.1 首页跳转过场浅/深色主题适配（`WorkspacePortalOverlay.vue`）

- **AC-UX-01（默认浅色过场）**：当工作台主题为默认浅色（`useWorkspaceTheme().isDark === false`）时，[WorkspacePortalOverlay.vue](../../../vue/src/components/portal/WorkspacePortalOverlay.vue) 渲染 `data-portal-theme="light"`，使用贴合首页（`#f7f8fa`）与浅色工作台（`#f4f4f5`）的浅色画布、低对比网格、钴蓝光环与深色文字，不再出现黑色闪屏。
- **AC-UX-02（用户开启深色模式自动切黑）**：当用户将工作台切换为深色模式（`useWorkspaceTheme().isDark === true`）后，过场层渲染 `data-portal-theme="dark"`，展示 `#09090b` 深色精密过场，且遵守 `color-scheme` 隔离与 `prefers-reduced-motion: reduce` 降级。

### 1.2 首页「拿证路线图」独立全宽横向里程碑（`LearningFlowSection.vue` + `HomePage.vue` + `ExamHub.vue`）

- **AC-UX-03（独立全宽横向布局）**：在 [HomePage.vue](../../../vue/src/views/HomePage.vue) 中将「拿证路线图」独立为全宽板块（`.flow-band`），「模拟考试」紧随其下成为全宽舒展板块（`.exam-band`），消除原有 5fr/7fr 左右高度不齐与窄栏拥挤。
- **AC-UX-04（横向 4 站里程碑与动态进度）**：[LearningFlowSection.vue](../../../vue/src/components/home/LearningFlowSection.vue) 展示顶部拿证总进度条（游客显示全流程 4 科 45–60 天概览，学员动态显示已完成科数/当前阶段/结业态）、横向 4 站路线里程碑（已完成绿色勾选、当前阶段蓝脉冲、待解锁节点及公路连线），支持「展开全部 / 仅看当前」一键切换，并 100% 保持既有 ARIA 与多展开契约。
- **AC-UX-05（富信息科目详情与首页联动）**：每科展开卡升级为双栏全宽详情——展示考试规则指标（题量/项目、及格线、建议周期）、必考核心考点/项目清单、2 条通关避坑贴士，以及真实可点的站内快捷动作（科一/科四直达对应模拟刷题、科三直达语音灯光盲测、科二直达驾校榜单、全科可唤起 AI 助手）。

### 1.3 交管 12123 站内「约考协同工作台」

- **AC-EX-01（数据库加性迁移与回滚）**：新增 `V20261229__exam_official_booking_sync.sql` 与配对回滚 `R20261229__exam_official_booking_sync.sql`，在 `biz_exam_registration` 追加 3 个可空列（`official_booking_status`、`official_receipt_no`、`official_booked_at`），历史行 100% 兼容，真实 MySQL 8 隔离库 20 版本全链与正反向回滚重放零漂移。
- **AC-EX-02（学员考前资格自检接口）**：新增 `GET /exam-registrations/readiness?examSubject=...`（仅 `STUDENT`），严格按登录身份从数据库计算 4 项真实依据：① 驾校建档与学车阶段顺序；② 公安部 162 号令挂科 10 日冷却期与最早可再约日期；③ 同科目进行中报考去重；④ 理论近 5 次模考达标度或实操培训次数/学时；同时返回建议考试日期与考前材料清单。
- **AC-EX-03（学员 12123 约考状态与受理回执登记接口）**：新增 `PUT /exam-registrations/{id}/official-booking`（仅 `STUDENT`），严格校验记录归属本人且主状态为 `APPROVED`，白名单校验状态（`NOT_BOOKED`/`BOOKED`/`CONFIRMED`/`CANCELLED`）并清洗/限长受理编号（≤64 字符），自动维护 `officialBookedAt`。
- **AC-EX-04（站内协同工作台与全角色透出）**：[ExamRegistration.vue](../../../vue/src/views/exam/ExamRegistration.vue) 接入 `ExamCollaborationWorkbench.vue` 与 `ExamOfficialSyncDialog.vue`：学员端展示四步约考闭环进度条、分科目资格自检卡（可一键预填「提交报考」或跳转模拟刷题）、过审记录 12123 指引卡（含一键复制约考信息 + 无障碍 `role="status"` 提示 + 官方 4 步指引 + 官网直达 + 站内回填受理编号）；驾校/教练/管理员端在报考台账同步看到各学员的 12123 官方预约进度与受理编号。

## 2. 不可破坏约束

- 零新增前后端第三方依赖。
- 学员身份与组织范围只能由服务端 `SecurityUtils.requireUser()` 确定，不信任客户端传 `studentId` / `schoolId`。
- 严禁在前端或后端伪装 12123 官方界面、严禁反向代理或抓取 12123 账号凭证；一切实名约考均明确标注须由学员本人在官方「交管 12123」完成。
- 不破坏既有 `LearningFlowSection.test.js`、`WorkspacePortalOverlay.test.js`、`ExamRegistration.test.js`、`ExamRegistrationCommandServiceTest`、`tokens.test.js` 及 `FlywayBaselineSchemaContractTest`。
