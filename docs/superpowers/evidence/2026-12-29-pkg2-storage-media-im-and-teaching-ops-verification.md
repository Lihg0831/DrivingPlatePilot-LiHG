# 商用 SaaS 演进 · 包 2（统一对象存储、富媒体 IM 与核心教务闭环）验收证据

| 项目 | 记录 |
|---|---|
| 验收日期 | 2026-12-30（详细设计与实施计划定稿 2026-12-29，分波并行实现与真库全门禁验收 2026-12-30） |
| 总路线图 | `docs/superpowers/specs/2026-12-28-saas-commercial-evolution-roadmap.md` |
| 设计规格 | `docs/superpowers/specs/2026-12-29-pkg2-storage-media-im-and-teaching-ops-design.md` |
| 实施计划 | `docs/superpowers/plans/2026-12-29-pkg2-storage-media-im-and-teaching-ops.md` |
| 开发分支 | `feat/pkg2-storage-media-im-and-teaching-ops`（终审 `--no-ff` 合入 `main` 后打锚点标签 `post-saas-pkg2`） |
| 数据库迁移 | **1 份加性迁移**：`database/migrations/V20261231__saas_pkg2_storage_media_im_and_teaching_ops.sql` 与配对回滚 `R20261231__saas_pkg2_storage_media_im_and_teaching_ops.sql`（新建 `sys_media_file`、`biz_coach_schedule`、`biz_coach_leave`、`biz_vehicle`、`biz_student_transfer_request`、`biz_stage_review`、`biz_review_appeal` 共 **7 张 `utf8mb4_unicode_ci` 表**；为 `sys_school`、`sys_coach`、`sys_student`、`biz_appointment`、`biz_review` 追加加性列与索引，**严格零触碰 `biz_review.uk_student_user`**；Flyway 链扩展至 **22 份 `V*.sql`**，本地 `jiakao_yidiantong` 已同步至 `v20261231`） |
| 依赖变更 | `springboot/pom.xml` **0 新增依赖**（0 diff；S3 协议适配采用纯 JDK 17 `java.net.http.HttpClient` + `javax.crypto.Mac` 标准 AWS SigV4 实现）；`vue/package.json` 与 `vue/package-lock.json` **0 新增依赖**（0 diff；富媒体上传、灯箱预览与 `MediaRecorder`/`<audio>` 语音录播全用原生浏览器能力） |
| **最终验收结论** | **PASS（`AC-S2-01`–`AC-S2-12` 全 12 项验收通过；后端全量 1906 tests 0F/0E/22 外部跳过；MySQL 8.0.46 隔离库 22 版本全链、本地零漂移与 `V20261231`/`R20261231` 正反向重放及 `biz_review.uk_student_user` 完整性校验 13/13 PASS；打包 JAR 精确含 22 份 `V*.sql` 与 0 份 `R*.sql`；前端全量 125 文件 / 1379 tests 与 Vite 4894 模块生产构建全绿）** |

---

## 1. 验收标准逐项核对（`AC-S2-01`–`AC-S2-12`）

| AC 编号 | 交付内容与核验要点 | 关键文件与测试 | 结论 |
|---|---|---|---|
| **AC-S2-01** | 交付 `ObjectStorageService` SPI、`LocalDiskObjectStorageService`（双重正则 + `normalize().startsWith(root)` 防路径穿越 + 原子替换）与纯 JDK 17 `AwsSigV4Signer` + `S3CompatibleObjectStorageService`（0 新增 Maven 依赖，真实本地 `HttpServer` 四动词往返验签）；`MediaFileValidator` 基于 Magic Byte 判型拒收 SVG/HTML/XML/ZIP/可执行文件且零 AWT 解析 PNG/GIF 尺寸；`MediaUrlSigner` 15 分钟短时 HMAC-SHA256 签名（零 JWT 进 URL，秒级截断防 MySQL 进位失签，支持 `Range` 206/`416`）；`deploy/docker-compose.yml` 增 `storage` Profile `minio` 服务与 `uploads-data` 卷，`deploy/nginx.conf` 与 `deploy/host-nginx.conf` 增 `/api/files/` 并保持既有 1 WS + 5 SSE 契约。 | `ObjectStorageService.java`、`LocalDiskObjectStorageService.java`、`AwsSigV4Signer.java`、`S3CompatibleObjectStorageService.java`、`MediaFileValidator.java`、`MediaUrlSigner.java`、`FileStorageController.java`、`deploy/docker-compose.yml`、`deploy/nginx.conf`、`deploy/host-nginx.conf`、`LocalDiskObjectStorageTest`、`AwsSigV4AndS3StorageTest`、`MediaFileValidatorAndSignerTest`、`FileStorageControllerTest`、`NginxGatewayConfigContractTest` | **PASS** |
| **AC-S2-02** | 贯通个人头像（`AVATAR`）、入驻营业执照/教练证（`QUALIFICATION_DOC` 经 `POST /api/files/upload/onboarding` 匿名限流 + 2 小时 `PENDING_BIND` + 一次性 HMAC `bindToken` 防自增 ID 劫持，注册提交原子 CAS 绑定，`SysSchool`/`SysCoach.licenseAttachmentFileId` 标 `@JsonIgnore` 仅在审核接口动态水合签名预览）、题库配图（`QUESTION_IMAGE`）与考场线路图（`VENUE_MAP`）；`application.yml` 配置 `12MB`/`15MB` multipart 限额，`GlobalExceptionHandler` 捕获 `MaxUploadSizeExceededException`/`MultipartException` 返回 HTTP 200 + `R.fail(400)`；`DELETE /api/files/{fileId}` 标注 `@AuditLog(module="STORAGE", action="FILE_DELETE")` 且非管理员禁删已 `BOUND` 业务附件；前端新增独立 `vue/src/api/storage.js` 与 `MediaUploadField.vue` 并接入 6 处页面（保持注册表单既有输入索引零破坏）。 | `MediaStorageService.java`、`FileStorageController.java`、`AuthService.java`、`SchoolController.java`、`UserController.java`、`GlobalExceptionHandler.java`、`vue/src/api/storage.js`、`MediaUploadField.vue`、`UserProfileDialog.vue`、`RegisterSchool.vue`、`RegisterCoach.vue`、`SchoolList.vue`、`UserList.vue`、`QuestionList.vue`、`VenueList.vue`、`OnboardingQualificationUploadTest`、`MediaUploadField.test.js`、`RegisterOnboarding.test.js` | **PASS** |
| **AC-S2-03** | `ChatConstants` 新增 `MSG_IMAGE`/`MSG_AUDIO`；`ChatMessageService`（保留 12/13/14 参构造）拒绝客户端任意外链 URL，前置 `verifyChatMediaBeforeSend` 强验归属/MIME 兼顾 `(convId, clientMsgId)` 幂等重放，写库成功后、`conversationMapper.updateById` 与广播前原子绑定 `bindChatMediaToMessage`，`content` 存 `[图片]`/`[语音 N"]`；`toMessageVOs` 按 `msgId` 动态签发 15 分钟私有 URL，撤回或风控屏蔽后 `GET /api/files/private/{fileId}` 实时校验 `recalled == 0` 即时返 404；`ChatForwardPolicy` 允许转发未撤回 `IMAGE`、显式 403 拒绝转发 `AUDIO`；游客仅限发图片（≤ 3 MB）且独立限流；前端 `ChatComposer`/`ChatMessageStream`/`ChatWorkspace` 落地图片上传+`<Teleport>`灯箱预览、原生 `MediaRecorder` 60 秒录播+本地音频文件降级上传与 `<audio controls>` 播放。 | `ChatConstants.java`、`ChatForwardPolicy.java`、`ChatMessageService.java`、`ChatComposer.vue`、`ChatMessageStream.vue`、`ChatWorkspace.vue`、`ChatRichMediaMessageTest`、`ChatRichMedia.test.js`、`ChatMessageRichFeaturesTest`、`ChatCodeReviewRegressionTest` | **PASS** |
| **AC-S2-04** | `ExamRegistrationCommandService`（保留 3/4 参构造）在 `SUBJECT1` 录入 `PASSED` 且 `currentStage < targetStage && learningPermitIssueDate == null` 单调分支自动签发 3 年学习驾驶证明，并交付 `PUT /api/exam-registrations/students/{studentId}/learning-permit`（`@AuditLog(module="EXAM", action="LEARNING_PERMIT_UPDATE")`）支持驾校/管理员补录校准；`ExamReadinessService`（保留 4/5 参构造）将考前资格自检扩展至 **6 项**（新增 `PERMIT_VALIDITY` 与 `FIVE_ATTEMPT_LIMIT` + 退学拦阻 + 历史 `NULL` 证明友好 `PASS`），报考提交服务端执行 3 年有效期过期与科二/三 5 次上限硬阻断、第 4 次末次机会预警；前端 `ExamCollaborationWorkbench.vue` 展示证明倒计时与剩余次数。 | `ExamPolicyProperties.java`、`ExamReadinessService.java`、`ExamReadinessDto.java`、`ExamRegistrationCommandService.java`、`ExamRegistrationController.java`、`ExamCollaborationWorkbench.vue`、`Decree162ComplianceAndAlertTest`、`ExamReadinessAndOfficialBookingTest`、`ExamRegistrationCommandServiceTest`、`ExamCollaborationWorkbench.test.js` | **PASS** |
| **AC-S2-05** | `SchoolExamPolicyController` 提供 `GET/PUT /api/schools/my/exam-policy`（`@AuditLog(module="SCHOOL", action="EXAM_POLICY_UPDATE")`，`LambdaUpdateWrapper` 显式支持清空回退平台默认 16.0h/24.0h，`ADMIN` 支持指定 `schoolId`）；默认 `strictHoursEnforcement=0` 学时未达标返回 `WARN`（保持既有 `ADVISORY` 契约），开启 `1` 后自检与提交报考均执行硬阻断 `BLOCK`；`AlertScheduledMonitor`（保留 6 参构造）挂接学习证明 90/30 天及过期（`PERMIT_EXPIRE:S{id}:{tier}`）、科二/三第 4/5 次约考风险（`ATTEMPT_LIMIT`）及车辆 30 天年检/保险到期（`VEHICLE_EXPIRE:V{id}`）防重巡检，提醒跳转路径均为有效站内路由。 | `SchoolExamPolicyController.java`、`ExamReadinessService.java`、`AlertScheduledMonitor.java`、`TeachingOps.vue`、`Decree162ComplianceAndAlertTest`、`AlertNotificationAndSseTest`、`TeachingOps.test.js` | **PASS** |
| **AC-S2-06** | `AppointmentController.ApptBody` 加性支持可空 `durationMinutes`（白名单 `60/90/120/180`，默认 `120`）与 `vehicleId`；`AppointmentCommandService`（保留 5 参构造）先以 `sysCoachMapper.selectByIdForUpdate(coachId)` 行锁串行化防幻读双约，再执行 SQL 级半开区间 `[start, end)` `FOR UPDATE` 同时覆盖教练/学员/车辆三维度且兼容历史 `NULL` 结束时间行；完课自动生成 `BizTraining` 按 `durationMinutes / 60.0` 折算学时，精准对齐 162 号令实操学时账本。 | `AppointmentCommandService.java`、`AppointmentController.java`、`AppointmentOverlapScheduleVehicleTest`、`AppointmentCommandServiceTest`、`AppointmentControllerP1Test` | **PASS** |
| **AC-S2-07** | `CoachScheduleService` 与 `TeachingOpsController` 交付周排班模板维护（`GET/PUT /teaching-ops/schedules`，`@AuditLog(module="TEACHING", action="COACH_SCHEDULE_UPDATE")`，未配排班默认平滑放行）、教练请假申请/审批/撤销（`POST/GET /teaching-ops/leaves`、`PUT /{id}/review` `@AuditLog(module="TEACHING", action="COACH_LEAVE_REVIEW")`、`PUT /{id}/cancel`），批准请假实时统计冲突预约 `affectedAppointmentCount` 并向受影响学员推送改约提醒；`GET /appointments/available-slots` 与 `HomeChatActionCardDeriver`（保留 8 参构造）`APPOINTMENT_PREFILL` 候选时段同步避开已批请假与区间重叠。 | `CoachScheduleService.java`、`TeachingOpsController.java`、`HomeChatActionCardDeriver.java`、`AppointmentList.vue`、`TeachingOps.vue`、`AppointmentOverlapScheduleVehicleTest`、`HomeChatActionCardDeriverTest`、`AppointmentList.test.js` | **PASS** |
| **AC-S2-08** | `VehicleService` 与 `TeachingOpsController` 交付本校教练车台账 CRUD 与启停维修退役流转（唯一车牌校验、跨校 403、存在 `BOOKED`/`CHECKED_IN` 活跃预约禁删、`updateVehicle` 用 `LambdaUpdateWrapper` 显式支持清空可空字段，全部写入口挂 `@AuditLog(module="VEHICLE", action="VEHICLE_*")`）；预约支持选车或自动匹配默认可用无冲突教练车，`UserDisplayService`（保 4 参构造）回填 `vehiclePlateNo`；前端新增独立 `vue/src/api/teachingOps.js` 与 `TeachingOps.vue`（`WsTeachingOps`），严格挂入 `routes.js` `教学与招生` 连续区 `trainings` 后、`venues` 前，守住 4 组菜单契约。 | `VehicleService.java`、`TeachingOpsController.java`、`UserDisplayService.java`、`vue/src/api/teachingOps.js`、`TeachingOps.vue`、`AppointmentList.vue`、`routes.js`、`MainLayout.vue`、`AppointmentOverlapScheduleVehicleTest`、`TeachingOps.test.js`、`routes.test.js`、`MainLayout.test.js` | **PASS** |
| **AC-S2-09** | `StudentTransferService` 与 `StudentTransferController` 交付学员换教练/退学申请、撤销与行锁审批（`@AuditLog(module="STUDENT_OPS", action="STUDENT_TRANSFER_HANDLE")`）：换教练更新 `coach_id` 并通过 `ChatRelationshipEvent(STUDENT_COACH_CHANGED)` + `ChatGroupSyncService.onStudentCoachChanged`（`@Transactional(REQUIRES_NEW)`）归档旧群（`READ_ONLY_LEFT`+`leftAtMsgId`）、冻结无活跃预约旧私聊、拉入新教练群；退学取消活跃预约、关闭待审报考，以 `LambdaUpdateWrapper` 显式置空 `sys_student.school_id/coach_id` 与 `sys_user.school_id` 并置 `withdraw_status='WITHDRAWN'`，借 `onStudentWithdrawn`（`REQUIRES_NEW`）离群并冻结原校/原教练私聊；`StudentPortalService.enroll` 退学重报名时显式清 `withdraw_status/withdrawn_at`；前端集成至 `StudentDriving.vue` 与 `EnrollmentList.vue` 懒加载 Tab。 | `StudentTransferService.java`、`StudentTransferController.java`、`ChatRelationshipEvent.java`、`ChatRelationshipEventListener.java`、`ChatGroupSyncService.java`、`StudentPortalService.java`、`vue/src/api/reviewOps.js`、`StudentDriving.vue`、`EnrollmentList.vue`、`StudentTransferAndImSyncTest`、`ChatCodeReviewRegressionTest`、`StudentTransferAndStageReview.test.js` | **PASS** |
| **AC-S2-10** | 严守 `biz_review.uk_student_user` 唯一索引零改动；分阶段评价独立落库 `biz_stage_review`（`POST /reviews/stage`、`GET /reviews/stage/mine`、`GET /reviews/public/stages` `permitAll`，经 `ContentModerationService` 校验）；驾校仅可对本校未屏蔽总评/阶段评回复 1 次（`POST /reviews/{id}/reply`、`POST /reviews/stage/{id}/reply`，经 `ContentModerationService` + `@AuditLog(module="REVIEW", action="SCHOOL_REVIEW_REPLY")` + 驱逐 `REVIEWS_PUBLIC_RECENT` 缓存）；`ReviewPublicVO`/`ReviewQueryService` 透出 `schoolReply`/`schoolReplyAt`，`SchoolDiscoverySection.vue` 纯展示渲染且零破坏走马灯选择器与纯展示边界。 | `ReviewOpsService.java`、`ReviewOpsController.java`、`ReviewPublicVO.java`、`ReviewQueryService.java`、`SecurityConfig.java`、`StudentDriving.vue`、`Dashboard.vue`、`SchoolDiscoverySection.vue`、`StageReviewReplyAndAppealTest`、`SchoolDiscoverySection.test.js`、`StudentTransferAndStageReview.test.js` | **PASS** |
| **AC-S2-11** | 严禁驾校自删差评，驾校仅可通过 `POST /reviews/appeals`（`@AuditLog(module="REVIEW", action="REVIEW_APPEAL_CREATE")`）提交申诉，附佐证图经 `MediaStorageService.bindAppealEvidence` 强校同校归属与原子绑定；平台管理员在 `/app/audit-logs`（`AuditAndModeration.vue` 第 3 Tab 切 Tab 懒加载，含包 2 全部新增审计模块/动作中文标签）通过 `PUT /reviews/appeals/{id}/handle`（`@AuditLog(module="MODERATION", action="REVIEW_APPEAL_HANDLE")`）行锁裁决 `UPHELD_HIDDEN`/`REJECTED`，成立后置 `hidden=1`、驱逐 4 组公开缓存并 `afterCommit` 刷新口碑洞察；驾校端严格只读无裁决按钮。 | `ReviewOpsService.java`、`ReviewOpsController.java`、`AuditAndModeration.vue`、`Dashboard.vue`、`StageReviewReplyAndAppealTest`、`ReviewAppealGovernance.test.js`、`AuditAndModeration.test.js` | **PASS** |
| **AC-S2-12** | `V20261231` 与 `R20261231` 在真实 MySQL 8.0.46 隔离库完成 22 版本全链正向迁移、7 张新表 `utf8mb4_unicode_ci` 与 5 张表加性列/索引及 `biz_review.uk_student_user` 完整性核验、`R20261231` 回滚零漂移及重放零漂移演练（13/13 PASS）；本地开发库 `jiakao_yidiantong` 已同步至 `v20261231` 且与全新空库 22 版本全链零模式漂移；前后端 0 新增依赖；全量后端单测、JAR 打包（22 `V*.sql`/0 `R*.sql`）、全量前端 Vitest 与 Vite 生产构建全绿。 | `V20261231__saas_pkg2_storage_media_im_and_teaching_ops.sql`、`R20261231__saas_pkg2_storage_media_im_and_teaching_ops.sql`、`FlywayBaselineSchemaContractTest`（4/4）、`FlywayMySqlIntegrationTest`（9/9）、全量后端/前端门禁 | **PASS** |

---

## 2. 真实命令验证记录

| 验证项 | 命令与范围 | 退出码 | 实测结果 |
|---|---|---:|---|
| 本地 MySQL 8.0.46 迁移同步 | 基于 `springboot/target/classes/db/migration`（22 份 `V*.sql`）增量迁移 `jiakao_yidiantong` | `0` | **`Successfully validated 23 migrations`，`Successfully applied 1 migration to schema jiakao_yidiantong, now at version v20261231 (00:00.994s)`，`FLYWAY_LOCAL_SUCCESS=true EXECUTED=1 TARGET=20261231`** |
| MySQL 8.0.46 22 版本隔离库与正反向演练 | `RUN_MYSQL_FLYWAY_TESTS=true` 下执行 `springboot/`：`mvn -s ../.tools/maven-settings.xml test "-Dtest=FlywayBaselineSchemaContractTest,FlywayMySqlIntegrationTest"` | `0` | **Tests run: 13, Failures: 0, Errors: 0, Skipped: 0**（`43.651 s`；`FlywayBaselineSchemaContractTest` 4/4 + `FlywayMySqlIntegrationTest` 9/9：空库 22 版本全链与本地 `jiakao_yidiantong` 零漂移、`20261231` 基线+模拟 `V20261232`、`V20261225`/`20261227`/`20261228`/`20261229`/`20261230`/`20261231` 全系列正向→回滚零漂移→重放零漂移与 `biz_review.uk_student_user` 完好无损全绿、checksum/broken SQL fail-fast 全绿） |
| 后端全量单测 | `springboot/`：`mvn -s ../.tools/maven-settings.xml test` | `0` | **Tests run: 1906, Failures: 0, Errors: 0, Skipped: 22**（`01:12 min`；22 项跳过均为受控 MySQL / 真实模型 Key / MyBatis IT 环境门禁；跨分支全量集成零失败） |
| 后端 JAR 打包与迁移包核验 | `springboot/`：`mvn -s ../.tools/maven-settings.xml package -DskipTests` + `jar tf target/jiakao-ydt-server-1.0.0.jar` | `0` | **BUILD SUCCESS（`6.440 s`）**；JAR 内精确包含 **22 份 `V*.sql`**（`V20260101` 至 `V20261231`）与 **0 份 `R*.sql`** |
| 前端全量单测 | `vue/`：`npx.cmd vitest run` | `0` | **Test Files 125 passed (125) \| Tests 1379 passed (1379)**（`87.95 s`，0 失败 / 0 跳过） |
| 前端生产构建 | `vue/`：`npm.cmd run build`（`vite build`） | `0` | **✓ 4894 modules transformed, built in 13.02s**（零错误，含 `TeachingOps-*.js`、`storage-*.js`、`teachingOps-*.js`、`reviewOps-*.js`） |
| 依赖边界、锁定契约与成对回滚核验 | `git diff main..HEAD -- springboot/pom.xml vue/package.json vue/package-lock.json springboot/src/main/resources/agent-graphs.yml` + 核对 `database/migrations/V202612*.sql` 配对 `R*.sql` | `0` | 全部锁定文件 **0 diff**（后端 0 新增依赖、前端 0 新增依赖）；全部 **11/11** 份 `V202612*.sql` 均具配对 `R202612*.sql`（总计 22 份 `V*.sql`、20 份 `R*.sql`） |

---

## 3. 独立工程审校闭环摘要（Wave 1 + Wave 2A/2B/2C 审校 2 P1 + 2 P2 全闭环）

全包按「架构设计 Builder Check（3 P0 + 3 P1 闭环于 `33b502f`）→ Wave 1 独立审校（`009690a`+`eeb4c99` 0 P0/0 P1 通过）→ Wave 2A/2B/2C 三轨独立工作区并行开发与三向零冲突独立审校 → Wave 3 全量真库与集成收尾」推进：

- **Wave 2A（`bb60a36` + `28da1a5`）**：独立审校一次性 **0 P0 / 0 P1** 通过，25 文件 100% 落在边界内，与 Wave 2B/2C 三向 0 文件冲突。
- **Wave 2B 审校闭环（`17c5cef`，1 P1 + 1 P2）**：
  1. **[P1 修复] `ADMIN` 在 `/app/teaching-ops` 新增车辆与保存 162 策略补齐驾校选择**：复用既有 `@/api/biz` `schoolsPage({ current: 1, size: 200 })`（零改 `@/api/biz`），在新增教练车弹窗新增 `vehicle-school-select` 透传 `schoolId`，在 162 学时策略页新增 `policy-school-select` 并在 `loadExamPolicy()`/`saveExamPolicy()` 透传 `?schoolId=...`，同步补齐 `TeachingOps.test.js` 管理员场景断言。
  2. **[P2 修复] `WsTeachingOps` `<KeepAlive>` 失活防弹窗滞留**：在 `TeachingOps.vue` 补充 `onDeactivated` 钩子自动关闭 `leaveDlg`/`vehicleDlg`/`deleteConfirm.open`。
- **Wave 2C 审校闭环（`a6822b7`，1 P1 + 1 P2）**：
  1. **[P1 修复] 教练端学籍异动站内提醒路径 404 死链**：将 `StudentTransferService` 中 3 处教练端提醒（换教练新/旧教练 + 退学原教练）的 `actionPath` 从 `/app/coach-students` 修正为真实路由 `/app/my-students`，并在 `StudentTransferAndImSyncTest` 补充 3 处 `actionPath` 断言。
  2. **[P2 修复] 佐证图上传请求头规范化**：移除 `vue/src/api/reviewOps.js` `uploadAppealEvidence` 中手动 `headers: { 'Content-Type': 'multipart/form-data' }`，交由浏览器自动生成带 `boundary` 的 multipart 请求头。
- **Wave 3 顺手打磨**：在 `vue/src/views/admin/AuditAndModeration.vue` 补全包 2 新增审计模块（`STORAGE`、`TEACHING`、`VEHICLE`、`STUDENT_OPS`、`REVIEW`）与动作（`FILE_DELETE`、`EXAM_POLICY_UPDATE`、`LEARNING_PERMIT_UPDATE`、`COACH_SCHEDULE_UPDATE`、`COACH_LEAVE_REVIEW`、`VEHICLE_*`、`STUDENT_TRANSFER_HANDLE`、`SCHOOL_REVIEW_REPLY`、`REVIEW_APPEAL_*` 等）中文展示文案，全量 Vitest 125/125 全绿。

---

## 4. MinIO / 阿里云 OSS / 腾讯云 COS 切换配置指引（`AC-S2-01`）

系统默认采用 **`APP_STORAGE_PROVIDER=local`**（安全本地磁盘 `./data/uploads`，防路径穿越 + 原子替换），保障本地开发与 CI 零外部依赖开箱即跑；需切换对象存储时无需引入任何新依赖，仅需切换环境变量：

### 4.1 本地/私有化部署切换 MinIO（Docker Compose `storage` Profile）
1. 一键拉起内置 MinIO 服务（默认仅监听 `127.0.0.1:9000` API 与 `127.0.0.1:9001` 控制台，数据持久化至 `minio-data` 卷）：
   ```powershell
   docker compose -f deploy/docker-compose.yml --profile storage up -d minio
   ```
2. 登录 `http://127.0.0.1:9001` 创建私有桶（默认 `ydt-media`，保持桶私有，由后端 `/api/files/public/{id}` 与 `/api/files/private/{id}` 短时 HMAC 签名统一代理鉴权）。
3. 在 `.env` 或 `.env.local.ps1` 注入以下变量（**严禁将真实 AK/SK 或签名密钥提交至 Git**）：
   ```properties
   APP_STORAGE_PROVIDER=s3
   APP_STORAGE_S3_ENDPOINT=http://127.0.0.1:9000
   # 容器内 backend 访问同 Compose 网络的 minio 时设为 http://minio:9000
   APP_STORAGE_S3_BUCKET=ydt-media
   APP_STORAGE_S3_REGION=us-east-1
   APP_STORAGE_S3_ACCESS_KEY=<MinIO Access Key>
   APP_STORAGE_S3_SECRET_KEY=<MinIO Secret Key>
   APP_STORAGE_S3_PATH_STYLE_ACCESS=true
   # 可选：私密媒体短时签名独立密钥（未设时回落 JWT_SECRET），有效期默认 900 秒
   APP_STORAGE_SIGNED_URL_TTL_SECONDS=900
   APP_STORAGE_URL_SIGNING_SECRET=<32字节以上随机密钥>
   ```

### 4.2 切换阿里云 OSS / 腾讯云 COS（标准 S3 兼容协议）
纯 JDK 17 `AwsSigV4Signer` 与 `S3CompatibleObjectStorageService` 原生支持 Virtual-Hosted-Style 访问，切换云厂商对象存储只需调整 4 项参数：
```properties
APP_STORAGE_PROVIDER=s3
# 阿里云 OSS 示例：https://oss-cn-hangzhou.aliyuncs.com；腾讯云 COS 示例：https://cos.ap-guangzhou.myqcloud.com
APP_STORAGE_S3_ENDPOINT=https://oss-cn-hangzhou.aliyuncs.com
APP_STORAGE_S3_BUCKET=<你的业务桶名>
APP_STORAGE_S3_REGION=cn-hangzhou
APP_STORAGE_S3_ACCESS_KEY=<RAM/CAM 最小权限子账号 AccessKey>
APP_STORAGE_S3_SECRET_KEY=<RAM/CAM 最小权限子账号 SecretKey>
# 云厂商 OSS/COS 必须设为 false（Virtual-Hosted-Style）
APP_STORAGE_S3_PATH_STYLE_ACCESS=false
# 生产建议配置允许主机白名单防止 SSRF 误配（逗号分隔）
APP_STORAGE_S3_ALLOWED_HOSTS=oss-cn-hangzhou.aliyuncs.com
```

---

## 5. 下一阶段衔接指向

商用 SaaS 演进包 2 终审合并至 `main` 并打锚点 `post-saas-pkg2` 后，下一阶段按总路线图 [2026-12-28-saas-commercial-evolution-roadmap.md](../specs/2026-12-28-saas-commercial-evolution-roadmap.md) 启动 **包 3｜班型套餐、学费账单与支付宝全链路支付闭环**（规划分支 `feat/pkg3-packages-billing-and-alipay`、锚点 `post-saas-pkg3`、规划迁移 `V20261232`/`R20261232`）：交付驾校班型套餐配置、学费报名订单与电子培训协议、平台统一收款 + 校级虚拟分账台账、免费报名与付费选班双通道兼容、以及支付宝开放平台 Java SDK（沙箱默认 / 参数切生产）PC+WAP 支付、RSA2 异步回调验签、幂等入账、定时对账查单、原路退款（联动包 2 退学流转扩展点）与本地沙箱模拟兜底。
