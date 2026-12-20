# Package 3: 真实考试扩展 + 站内实时提醒中心（方案 A）+ 教练端 Agent v2 Implementation Plan

> **For agentic workers:** Implement task-by-task with strict TDD, additive Flyway migration (`V20261220` / `R20261220`), MySQL 8 forward/rollback verification, and zero regression on frozen `golden/v1`.

**Goal:**
1. 加性扩展 `biz_exam_registration`（`exam_score` + `FAILED` 状态流转与 162 号令分科及格线校验）并新建 `biz_alert_notification` / `sys_alert_preference`；
2. 建设方案 A 混合双轨站内实时提醒中心（领域事件异步监测 + 有界 `AlertSseHub` + 顶栏铃铛/抽屉 + 一键发送提醒 + 高危自动直发开关 + 定时巡检）；
3. 升级教练端 Agent 至 v2（实时全量读取名下学员分科模拟考成绩、真实考试记录与同科复考/挂科次数、当前阶段与实操学时；`CoachStudentMonitorEngine` 5 类规则与实时提醒 100% 共享；v2 看板 5 卡 + 风险条 + 2 图 + `remindTarget` 一键提醒按钮 + 4 节报告）。

**Spec:** [2026-12-20-role-agents-alerts-zero-degradation-profile-design.md](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/docs/superpowers/specs/2026-12-20-role-agents-alerts-zero-degradation-profile-design.md) (§5.3, AC-AL-01, AC-AL-02, AC-CO-01, AC-REG-01)

## Review Focus
1. **分科实考成绩与状态机**：`SUBJECT2` 及格线 `80`、`SUBJECT1`/`SUBJECT3`/`SUBJECT4` 及格线 `90`；`APPROVED -> PASSED | FAILED`；`FAILED` 绝不推进 `learning_stage`；`REJECTED`（报考审核驳回）绝不计入实考次数或挂科次数，且旧 v1 `AggregateLabelCatalog` 映射保持不变保护冻结 `golden/v1`。
2. **分科模拟考独立聚合**：`CoachStudentMonitorEngine` 与教练端 v2 按 `subject=1` 与 `subject=4` 独立聚合模考统计，绝不混池；`learningStage=1` 仅判科一、`learningStage=4` 仅判科四、7 天内临考按对应待考科目校验。
3. **提醒权限与防刷屏**：`POST /api/alerts/remind` 严防跨校/跨教练越权（`COACH` 仅能提醒本人名下同校 `STUDENT`，`SCHOOL` 仅能提醒本校 `COACH`）；同一发送者对同一对象 10 分钟防刷屏；文本经 `RoleAgentSensitiveDataPolicy.redactModelText` 脱敏。
4. **低内存与异步隔离**：`AlertSseHub` 全局 `<= 128`、单用户 `<= 2`、单守护线程 25s 心跳；事件监听运行在 `@TransactionalEventListener(AFTER_COMMIT)` + 有界 `alert-monitor-*` 执行器，绝不阻塞或回滚主业务。

---

### Task 1: Flyway 迁移 `V20261220` / `R20261220` + 实考 `FAILED` / `examScore` 与领域事件发布

**Files:**
- Create: `database/migrations/V20261220__exam_result_and_alert_notifications.sql`
- Create: `database/migrations/R20261220__exam_result_and_alert_notifications.sql`
- Create: `springboot/src/main/java/com/jiakao/ydt/alert/event/MockExamSubmittedEvent.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/alert/event/ExamResultRecordedEvent.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/alert/event/CoachReviewSubmittedEvent.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/alert/event/StudentCoachAssignedEvent.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/entity/BizExamRegistration.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/service/ExamRegistrationCommandService.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/controller/ExamRegistrationController.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/service/MockExamService.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/service/StudentPortalService.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/service/UserCommandService.java`
- Modify: `vue/src/utils/labelMaps.js`, `vue/src/api/biz.js`, `vue/src/views/exam/ExamRegistration.vue`
- Test: `springboot/src/test/java/com/jiakao/ydt/service/ExamRegistrationCommandServiceTest.java`, `springboot/src/test/java/com/jiakao/ydt/database/FlywayMySqlIntegrationTest.java`

### Task 2: 站内实时提醒中心后端（方案 A：`biz_alert_notification` + `sys_alert_preference` + `AlertSseHub` + Controller + Listener + ScheduledMonitor）

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/alert/config/AlertProperties.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/alert/entity/BizAlertNotification.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/alert/entity/SysAlertPreference.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/alert/mapper/BizAlertNotificationMapper.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/alert/mapper/SysAlertPreferenceMapper.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/alert/dto/AlertRemindRequest.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/alert/dto/AlertPreferenceRequest.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/alert/dto/AlertUnreadCountVO.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/alert/sse/AlertSseHub.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/alert/service/AlertNotificationService.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/alert/controller/AlertNotificationController.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/alert/monitor/AlertEventListener.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/alert/monitor/AlertScheduledMonitor.java`
- Modify: `springboot/src/main/resources/application.yml`
- Test: `springboot/src/test/java/com/jiakao/ydt/alert/AlertNotificationAndSseTest.java`

### Task 3: 教练端 Agent v2 全景取证、`CoachStudentMonitorEngine` 与双层输出

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/config/AiAgentProperties.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/coach/CoachStudentDetailFacts.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/coach/CoachStudentDetailMapper.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/coach/CoachStudentDetailCollector.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/coach/CoachStudentMonitorEngine.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/coach/CoachAuthorPromptV2.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/dashboard/BusinessDashboardView.java` (add `RemindTarget`, expand `ALLOWED_ACTION_PATHS` / `ALLOWED_ACTION_QUERY_KEYS`)
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/dashboard/BusinessDashboardAssembler.java` (`assembleCoachV2`)
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/StructuredAuthorContract.java` (`COACH_V2_SECTIONS`)
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/StructuredAuthorRenderer.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/ToolResultProjector.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/L2GraphExecutionPipeline.java` (`executeCoachV2` for all 3 coach `analysisType`s when v2 enabled)
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/coach/CoachAgentV2AndMonitorEngineTest.java`

### Task 4: 前端实时提醒中心（顶栏铃铛 + 抽屉 + 一键提醒弹窗 + 高亮卡 `remindTarget` 集成）

**Files:**
- Create: `vue/src/api/alerts.js`
- Create: `vue/src/features/alerts/useAlertCenter.js`
- Create: `vue/src/components/workspace/AlertCenterDrawer.vue`
- Create: `vue/src/components/workspace/RemindDialog.vue`
- Modify: `vue/src/layout/MainLayout.vue` (top-bar bell badge + drawer)
- Modify: `vue/src/components/ai/dashboard/dashboardFallback.js` (sync 10 routes + 5 query keys + `remindTarget`)
- Modify: `vue/src/components/ai/dashboard/HighlightActionList.vue` (render 「发送提醒」 button when `remindTarget` present)
- Modify: `vue/src/components/ai/dashboard/AgentDashboardResult.vue` (forward `remind` / mount `RemindDialog`)
- Test: `vue/src/components/workspace/AlertCenterAndRemind.test.js`, update `vue/src/views/exam/ExamRegistration.test.js` & `AgentDashboardResult.test.js`

### Task 5: 包 3 全量回归、MySQL 8 `V20261220`/`R20261220` 实库正反向演练、`-Xmx448m` 黄金集 `v1` 验证与合并交付
