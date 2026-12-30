# 商用 SaaS 演进 · 包 2（统一对象存储、富媒体 IM 与核心教务闭环）实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 完成商用 SaaS 演进包 2 全部四大闭环交付——零重型依赖 `ObjectStorageService` SPI（本地安全磁盘 + 纯 JDK 17 SigV4 S3/MinIO 适配器）与全站图片/IM 图片语音管道、公安部 162 号令完整闭环（3 年有效期 / 5 次上限 / 可配学时 / 定时预警）、预约 SQL 级区间防重叠 + 教练周排班请假 + 教练车台账，以及学员换教练/退学流转（含 IM 群与私聊自动同步）+ 分阶段评价与驾校回复/申诉治理。

**Architecture:** 由 **Wave 1** 串行冻结 `V20261231`/`R20261231` 加性迁移、全部新旧实体/Mapper、网关与 Multipart/限流底座以及完整 `com.jiakao.ydt.storage` 对象存储核心（含上传与公私签名读取端点）；随后 **Wave 2** 按严格零文件冲突边界拆分为 **3 条可完全并行独立测试的轨道**（2A 富媒体业务接入与 IM 音图闭环、2B 162 号令与排班请假/车队/预约防重叠、2C 换教练退学与分阶段评价/回复/申诉）；最后 **Wave 3** 在真实 MySQL 8 隔离库执行 22 版本全链与正反向零漂移验证并完成全量回归与交接落盘。

**Tech Stack:** Java 17 (`java.net.http.HttpClient`, `javax.crypto.Mac` AWS SigV4), Spring Boot 3.5.16, Spring Security, Spring AOP (`@AuditLog`), MyBatis-Plus 3.5.6, Flyway 11.7.2, MySQL 8, Vue 3, Vite, Pinia, Vue Router, Element Plus, Native HTML5 `MediaRecorder` / `<audio>`, Vitest, Docker Compose (Optional `storage` Profile MinIO), Nginx.

**Spec:** [2026-12-29-pkg2-storage-media-im-and-teaching-ops-design.md](../specs/2026-12-29-pkg2-storage-media-im-and-teaching-ops-design.md)（总路线图：[2026-12-28-saas-commercial-evolution-roadmap.md](../specs/2026-12-28-saas-commercial-evolution-roadmap.md)）

---

## Global Constraints

- **零新增依赖红线**：后端 `springboot/pom.xml` **0 新增依赖**（S3 协议严格采用纯 JDK 17 `HttpClient` + 自研 `AwsSigV4Signer`，严禁引入 AWS/MinIO SDK）；前端 `vue/package.json` **0 新增依赖**（图片灯箱与 `MediaRecorder`/`<audio>` 语音录播全部用浏览器原生 API）。
- **零成本启动与离线单测**：`app.storage.provider` 默认 `local`（目录 `./data/uploads`），本地无 MinIO、无 Redis、无外网均可一键启动并跑通全部单测；`AlertProperties.scheduledScanEnabled` Java POJO 默认维持 `false` 保护单测纯净。
- **数据库迁移严格 Additive-Only**：仅追加 `V20261231__saas_pkg2_storage_media_im_and_teaching_ops.sql` 与配对回滚 `R20261231__saas_pkg2_storage_media_im_and_teaching_ops.sql`；所有 7 张新表统一 `ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci`；**严禁 `DROP INDEX biz_review.uk_student_user`**，严禁修改历史迁移与 `database/jiakao_yidiantong.sql`；生产 Java 代码严禁出现 `"ALTER TABLE"` 字面量（`FlywayBaselineSchemaContractTest` 强检）。
- **安全与 ADR-0002 红线**：严禁 JWT 进入 URL，私密媒体一律采用 15 分钟 HMAC-SHA256 签名 URL 代理并支持 `<audio>` `Range` 请求；除二进制文件流、SSE、Actuator 外统一 HTTP 200 + `R<T>`（`GlobalExceptionHandler` 捕获 `MaxUploadSizeExceededException` 返回 `R.fail(400, ...)`）；文件删除、请假审批、车辆增删改/状态变更、学时政策更新、换教练/退学审批、驾校回复评价、评价申诉与裁决全部标注 `@AuditLog`；分阶段评价与驾校回复强制经过 `ContentModerationService`；上传接口全部经 `PublicRateLimitGuard` 限流。
- **既有契约与构造器向后兼容**：所有扩展依赖的既有 Service 与 Controller（`AppointmentCommandService` 5 参、`ExamReadinessService` 4/5 参、`ExamRegistrationCommandService` 3 参、`HomeChatActionCardDeriver` 8 参、`ChatMessageService` 12/13/14 参、`StudentPortalService` 7 参、`AuthService` 7/13 参、`SchoolController` 3 参、`UserController` 3 参、`AppointmentController` 5 参、`ExamRegistrationController` 5/6 参、`UserDisplayService` 4 参、`SecurityConfig` 2 参）均通过 `ObjectProvider` / `@Autowired(required = false)` 注入新依赖并保留原构造器重载；`SysSchool.licenseAttachmentFileId` 与 `SysCoach.licenseAttachmentFileId` 标注 `@JsonIgnore` 防止 `GET /schools/public/list` 泄露内部文件 ID；`RedisCacheBehaviorTest` 反射校验的 `AuthService.registerSchool` 与 `StudentPortalService.submitReview` 签名及 `@Caching` 零破坏。
- **前端菜单与静态 Mock 隔离红线**：`routes.js` 保持 4 组连续顺序 `['概览与智能', '教学与招生', '考试与题库', '平台与治理']`（`/app/teaching-ops` 只能置于 `trainings` 后、`venues` 前）；包 2 新增前端接口独立放在 `vue/src/api/storage.js`、`vue/src/api/teachingOps.js`、`vue/src/api/reviewOps.js`，严禁向既有 `@/api/biz` / `@/api/chat` / `@/api/auth` 追加被旧页面引入的新命名导出以免破坏 6 份存量静态 `vi.mock` 测试。
- **本机命令约定**：后端 Maven 在 `springboot/` 下使用 `mvn -s ../.tools/maven-settings.xml ...`（勿写入脚本/CI）；前端测试与构建在 `vue/` 下使用 `npx.cmd vitest run ...` 与 `npm.cmd run build`；所有 Git 提交使用中文。

---

## Review Focus

1. **对象存储路径穿越、匿名入驻 `fileId` 劫持、SVG 伪造 XSS 与 IM 私密媒体撤回/删文件绕过**：客户端可能提交含 `../` 的 `objectKey`、枚举匿名上传返回的自增 `fileId` 劫持他人营业执照、把 SVG/HTML 改名为 `.png` 上传、在 IM 塞入外链或他人 `fileId`，或在撤回后重放旧签名 URL / 调 `DELETE /files/{id}` 绕过 10 分钟撤回窗口。**期望**：`LocalDiskObjectStorageService` 双重白名单正则 + `normalize().startsWith(root)` 防穿越；`MediaFileValidator` 凭 Magic Byte 判型拒收 SVG/脚本；`/upload/onboarding` 签发一次性 HMAC `bindToken` 且注册绑定原子 CAS `PENDING_BIND -> BOUND`；`ChatMessageService` 严禁外链、先只读校验并兼容 `clientMsgId` 幂等重试、写库成功后再原子绑定；`GET /api/files/private/{fileId}` 恒定时间验签 + 绑定 `msgId` 核查 `deleted == 0 && recalled == 0`；非管理员调 `DELETE /files/{id}` 仅允许删 `PENDING_BIND` 或 `AVATAR` 文件。*（落点：Task 2、Task 3）*
2. **预约半开区间边界、历史 `NULL` 结束时间、并发幻读双约与存量 Mockito 兼容**：同教练 10:00–12:00 与 11:00–13:00 部分重叠须拒绝、12:00–14:00 紧邻不冲突须放行；历史预约 `appointment_end_time IS NULL` 若漏折算会放行冲突；无存量行时双请求并发预约同教练会触发幻读双约；且 `AppointmentCommandServiceTest:89` stub `appointmentMapper.selectList(any())` 返回仅设 `id=88L`（`appointmentTime=null`）的对象。**期望**：先以 `sysCoachMapper.selectByIdForUpdate(coachId)` 加教练行锁，再在 `appointmentMapper.selectList(...)` 上用 SQL 条件 `appointment_time < endTime AND COALESCE(appointment_end_time, DATE_ADD(appointment_time, INTERVAL COALESCE(duration_minutes, 120) MINUTE)) > startTime` + `FOR UPDATE` 同时覆盖教练/学员/车辆三维度，既精准堵死并发与历史空值又 100% 兼容存量 mock。*（落点：Task 6）*
3. **公安部 162 号令单调守卫与历史存量数据不误杀**：`ExamRegistrationCommandServiceTest:153-168` 强制断言「阶段 4 学员通过科目一时不调用 `studentMapper.updateById`」；历史已升阶段学员 `learning_permit_expire_date` 为 `NULL`；`ExamReadinessAndOfficialBookingTest:176` 断言科目三 0 学时默认返回 `ADVISORY`（`readyToSubmit=true`）。**期望**：科目一通过自动签发 3 年学习驾驶证明仅在 `currentStage < targetStage && learningPermitIssueDate == null` 分支执行；历史 `NULL` 证明在 `PERMIT_VALIDITY` 中返回 `PASS` 提示以 12123 为准；学时门槛默认 `strict_hours_enforcement = 0`（未达标仅 `WARN`），开启 `1` 后才返回 `BLOCK` 并阻断提交。*（落点：Task 5）*
4. **退学与重报名显式置空字段及 IM `REQUIRES_NEW` 群同步隔离**：MyBatis-Plus `updateById` 默认跳过 `null` 字段，无论是退学清空 `school_id`/`coach_id` 还是退学学员重新报名时清空 `withdraw_status`/`withdrawn_at`，若仅调用 `updateById` 均会静默不生效导致越权或永久拦截；`ChatCodeReviewRegressionTest` 强检 `ChatGroupSyncService` 所有事件同步方法标注 `@Transactional(propagation = Propagation.REQUIRES_NEW)`。**期望**：退学审批通过必须使用 `LambdaUpdateWrapper` 显式置 `sys_student.school_id = null, coach_id = null, withdraw_status = 'WITHDRAWN'` 与 `sys_user.school_id = null`，取消活跃预约并关闭待审报考；`StudentPortalService.enroll` 在保留原有 `studentMapper.updateById(st)` 的基础上，当原 `withdrawStatus != null` 时追加 `LambdaUpdateWrapper` 显式置 `withdraw_status = null, withdrawn_at = null`；`onStudentCoachChanged` 与 `onStudentWithdrawn` 均标注 `Propagation.REQUIRES_NEW`。*（落点：Task 8）*
5. **`biz_review.uk_student_user` 零改动、驾校严禁自删差评与申诉裁决全口径同步**：删除 `uk_student_user` 会破坏历史唯一约束与 `R20261231` 回滚安全；驾校若可私删差评或回复绕过内容风控将破坏平台公信力；管理员裁决申诉成立若漏清公开缓存或漏刷口碑洞察会导致首页榜单残留已屏蔽评价。**期望**：分阶段评价独立建表 `biz_stage_review`，`biz_review` 仅加性追加回复 3 列；驾校仅可对本校未屏蔽评价回复 1 次且经 `ContentModerationService` 校验；仅 `ADMIN` 可裁决 `UPHELD_HIDDEN`，成立后置 `hidden = 1`、清 4 个公开缓存并 `afterCommit` 调用 `reviewInsightService.refreshAfterModeration`。*（落点：Task 9）*
6. **存量前端测试静态 Mock、懒加载 Tab 与精确 DOM/选择器保护**：6 份存量 Vitest 对 `@/api/biz` / `@/api/chat` / `@/api/auth` 做静态全量 `vi.mock`；`RegisterOnboarding.test.js` 按 `inputs[0..7]` 顺序定位表单项；`AppointmentList.test.js` 强断言 4 字段 `form` 与 `[data-slot="ws-status-badge"]` 文本数组；`SchoolDiscoverySection.test.js` 校验纯展示零 API 导入与走马灯 CSS 选择器；`EnrollmentList.test.js` 与 `AuditAndModeration.test.js` 校验 `onMounted` 调用集；`MainLayout.test.js` 锁定 4 组连续顺序。**期望**：新 API 全部走独立模块；入驻证件上传置于密码输入框之后且未上传不入 payload；预约时长与车辆用独立 ref 且表格不用 `WsStatusBadge`；`SchoolDiscoverySection` 仅纯展示 `review.schoolReply`；`EnrollmentList.vue` 与 `AuditAndModeration.vue` 新增 Tab 严格在切换 Tab 时懒加载 `@/api/reviewOps.js`（且 `SCHOOL` 角色不渲染申诉裁决按钮）；`/app/teaching-ops` 置于 `trainings` 后、`venues` 前。*（落点：Task 4、Task 7、Task 10）*

---

## File Structure

### Wave 1：共享底座、加性迁移与对象存储核心（串行先行，供 Wave 2 三轨零冲突复用）
- Create:
  - `database/migrations/V20261231__saas_pkg2_storage_media_im_and_teaching_ops.sql`
  - `database/migrations/R20261231__saas_pkg2_storage_media_im_and_teaching_ops.sql`
  - `springboot/src/main/java/com/jiakao/ydt/entity/SysMediaFile.java`, `BizCoachSchedule.java`, `BizCoachLeave.java`, `BizVehicle.java`, `BizStudentTransferRequest.java`, `BizStageReview.java`, `BizReviewAppeal.java`
  - `springboot/src/main/java/com/jiakao/ydt/mapper/SysMediaFileMapper.java`, `BizCoachScheduleMapper.java`, `BizCoachLeaveMapper.java`, `BizVehicleMapper.java`, `BizStudentTransferRequestMapper.java`, `BizStageReviewMapper.java`, `BizReviewAppealMapper.java`
  - `springboot/src/main/java/com/jiakao/ydt/storage/StorageProperties.java`, `ObjectStorageService.java`, `StoredObjectData.java`, `LocalDiskObjectStorageService.java`, `AwsSigV4Signer.java`, `S3CompatibleObjectStorageService.java`, `ObjectStorageConfiguration.java`, `MediaFileValidator.java`, `MediaUrlSigner.java`, `MediaUploadVO.java`, `MediaStorageService.java`, `FileStorageController.java`
  - `springboot/src/test/java/com/jiakao/ydt/storage/LocalDiskObjectStorageTest.java`, `AwsSigV4AndS3StorageTest.java`, `MediaFileValidatorAndSignerTest.java`, `FileStorageControllerTest.java`
- Modify:
  - `springboot/src/main/resources/application.yml`, `.env.example`, `deploy/docker-compose.yml`, `deploy/nginx.conf`, `deploy/host-nginx.conf`
  - `springboot/src/main/java/com/jiakao/ydt/common/exception/GlobalExceptionHandler.java`
  - `springboot/src/main/java/com/jiakao/ydt/config/SecurityConfig.java`
  - `springboot/src/main/java/com/jiakao/ydt/security/ratelimit/PublicRateLimitProperties.java`, `PublicRateLimitGuard.java`
  - `springboot/src/main/java/com/jiakao/ydt/entity/SysSchool.java`, `SysCoach.java`, `SysStudent.java`, `BizAppointment.java`, `BizReview.java`
  - `springboot/src/main/java/com/jiakao/ydt/mapper/SysCoachMapper.java`（追加 `selectByIdForUpdate`）
  - `springboot/src/test/java/com/jiakao/ydt/config/NginxGatewayConfigContractTest.java`

### Wave 2A：全站富媒体接入与 IM 图片/语音闭环（AC-S2-02, AC-S2-03）
- Create:
  - `springboot/src/test/java/com/jiakao/ydt/chat/ChatRichMediaMessageTest.java`
  - `springboot/src/test/java/com/jiakao/ydt/service/OnboardingQualificationUploadTest.java`
  - `vue/src/api/storage.js`
  - `vue/src/components/common/MediaUploadField.vue`, `vue/src/components/common/MediaUploadField.test.js`
  - `vue/src/components/chat/ChatRichMedia.test.js`
- Modify:
  - `springboot/src/main/java/com/jiakao/ydt/chat/model/ChatConstants.java`, `springboot/src/main/java/com/jiakao/ydt/chat/service/ChatForwardPolicy.java`, `springboot/src/main/java/com/jiakao/ydt/chat/service/ChatMessageService.java`
  - `springboot/src/main/java/com/jiakao/ydt/dto/RegisterSchoolRequest.java`, `RegisterCoachRequest.java`, `UserListVO.java`
  - `springboot/src/main/java/com/jiakao/ydt/service/AuthService.java`, `springboot/src/main/java/com/jiakao/ydt/controller/SchoolController.java`, `UserController.java`
  - `vue/src/components/workspace/UserProfileDialog.vue`, `vue/src/views/RegisterSchool.vue`, `RegisterCoach.vue`, `vue/src/views/admin/SchoolList.vue`, `UserList.vue`, `QuestionList.vue`, `vue/src/views/exam/VenueList.vue`
  - `vue/src/components/chat/ChatComposer.vue`, `ChatMessageStream.vue`, `ChatWorkspace.vue`

### Wave 2B：162 号令闭环 + 预约区间防重叠 + 教练排班请假 + 教练车台账（AC-S2-04..08）
- Create:
  - `springboot/src/main/java/com/jiakao/ydt/config/ExamPolicyProperties.java`
  - `springboot/src/main/java/com/jiakao/ydt/dto/SchoolExamPolicyRequest.java`, `SchoolExamPolicyVO.java`, `AvailableSlotVO.java`, `CoachScheduleSlotRequest.java`, `CoachLeaveRequest.java`, `CoachLeaveReviewRequest.java`, `VehicleSaveRequest.java`
  - `springboot/src/main/java/com/jiakao/ydt/controller/SchoolExamPolicyController.java`, `TeachingOpsController.java`
  - `springboot/src/main/java/com/jiakao/ydt/service/CoachScheduleService.java`, `VehicleService.java`
  - `springboot/src/test/java/com/jiakao/ydt/service/Decree162ComplianceAndAlertTest.java`
  - `springboot/src/test/java/com/jiakao/ydt/service/AppointmentOverlapScheduleVehicleTest.java`
  - `vue/src/api/teachingOps.js`
  - `vue/src/views/teaching/TeachingOps.vue`, `vue/src/views/teaching/TeachingOps.test.js`
- Modify:
  - `springboot/src/main/java/com/jiakao/ydt/dto/ExamReadinessDto.java`
  - `springboot/src/main/java/com/jiakao/ydt/service/ExamReadinessService.java`, `ExamRegistrationCommandService.java`, `AppointmentCommandService.java`, `UserDisplayService.java`
  - `springboot/src/main/java/com/jiakao/ydt/controller/ExamRegistrationController.java`, `AppointmentController.java`
  - `springboot/src/main/java/com/jiakao/ydt/alert/monitor/AlertScheduledMonitor.java`
  - `springboot/src/main/java/com/jiakao/ydt/copilot/service/HomeChatActionCardDeriver.java`
  - `springboot/src/test/java/com/jiakao/ydt/service/ExamReadinessAndOfficialBookingTest.java`
  - `vue/src/router/routes.js`, `vue/src/layout/MainLayout.vue`
  - `vue/src/components/exam/ExamCollaborationWorkbench.vue`, `vue/src/views/teaching/AppointmentList.vue`

### Wave 2C：换教练/退学流转与 IM 同步 + 分阶段评价、驾校回复与申诉治理（AC-S2-09..11）
- Create:
  - `springboot/src/main/java/com/jiakao/ydt/dto/StudentTransferCreateRequest.java`, `StudentTransferHandleRequest.java`, `StudentTransferVO.java`, `StageReviewCreateRequest.java`, `StageReviewVO.java`, `SchoolReviewReplyRequest.java`, `ReviewAppealCreateRequest.java`, `ReviewAppealHandleRequest.java`, `ReviewAppealVO.java`
  - `springboot/src/main/java/com/jiakao/ydt/service/StudentTransferService.java`, `ReviewOpsService.java`
  - `springboot/src/main/java/com/jiakao/ydt/controller/StudentTransferController.java`, `ReviewOpsController.java`
  - `springboot/src/test/java/com/jiakao/ydt/service/StudentTransferAndImSyncTest.java`
  - `springboot/src/test/java/com/jiakao/ydt/service/StageReviewReplyAndAppealTest.java`
  - `vue/src/api/reviewOps.js`
  - `vue/src/views/student/StudentTransferAndStageReview.test.js`
  - `vue/src/views/admin/ReviewAppealGovernance.test.js`
- Modify:
  - `springboot/src/main/java/com/jiakao/ydt/chat/event/ChatRelationshipEvent.java`, `ChatRelationshipEventListener.java`, `springboot/src/main/java/com/jiakao/ydt/chat/service/ChatGroupSyncService.java`
  - `springboot/src/main/java/com/jiakao/ydt/service/StudentPortalService.java`, `ReviewQueryService.java`, `springboot/src/main/java/com/jiakao/ydt/dto/ReviewPublicVO.java`
  - `vue/src/views/student/StudentDriving.vue`, `vue/src/views/enrollment/EnrollmentList.vue`, `vue/src/components/home/SchoolDiscoverySection.vue`, `vue/src/views/Dashboard.vue`, `vue/src/views/admin/AuditAndModeration.vue`

### Wave 3：真库 Flyway 22 版本零漂移、全量回归与交接落盘（AC-S2-12）
- Modify: `springboot/src/test/java/com/jiakao/ydt/database/FlywayMySqlIntegrationTest.java`, `AGENTS.md`, `CODEBUDDY.md`
- Create: `docs/superpowers/evidence/2026-12-29-pkg2-storage-media-im-and-teaching-ops-verification.md`

---

## Tasks

### Task 1: Flyway `V20261231`/`R20261231`、实体/Mapper、网关/Compose 与 Multipart/限流底座（Wave 1A，AC-S2-01, AC-S2-12）

**Files:**
- Create:
  - `database/migrations/V20261231__saas_pkg2_storage_media_im_and_teaching_ops.sql`
  - `database/migrations/R20261231__saas_pkg2_storage_media_im_and_teaching_ops.sql`
  - `springboot/src/main/java/com/jiakao/ydt/entity/SysMediaFile.java`, `BizCoachSchedule.java`, `BizCoachLeave.java`, `BizVehicle.java`, `BizStudentTransferRequest.java`, `BizStageReview.java`, `BizReviewAppeal.java`
  - `springboot/src/main/java/com/jiakao/ydt/mapper/SysMediaFileMapper.java`, `BizCoachScheduleMapper.java`, `BizCoachLeaveMapper.java`, `BizVehicleMapper.java`, `BizStudentTransferRequestMapper.java`, `BizStageReviewMapper.java`, `BizReviewAppealMapper.java`
- Modify:
  - `springboot/src/main/resources/application.yml`, `.env.example`, `deploy/docker-compose.yml`, `deploy/nginx.conf`, `deploy/host-nginx.conf`
  - `springboot/src/main/java/com/jiakao/ydt/common/exception/GlobalExceptionHandler.java`
  - `springboot/src/main/java/com/jiakao/ydt/config/SecurityConfig.java`
  - `springboot/src/main/java/com/jiakao/ydt/security/ratelimit/PublicRateLimitProperties.java`, `PublicRateLimitGuard.java`
  - `springboot/src/main/java/com/jiakao/ydt/entity/SysSchool.java`, `SysCoach.java`, `SysStudent.java`, `BizAppointment.java`, `BizReview.java`
  - `springboot/src/main/java/com/jiakao/ydt/mapper/SysCoachMapper.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/config/NginxGatewayConfigContractTest.java`

**Interfaces:**
- Consumes: 既有 `SecurityConfig`, `GlobalExceptionHandler`, `PublicRateLimitGuard`, `YdtApplication` `@MapperScan("com.jiakao.ydt.mapper")`
- Produces (供 Wave 2 全部作者直接复用):
  - 全部 7 张新表实体与 Mapper（含 `SysCoachMapper.selectByIdForUpdate(Long id)`、`BizStudentTransferRequestMapper.selectByIdForUpdate(Long id)`、`BizReviewAppealMapper.selectByIdForUpdate(Long id)`）
  - 既有实体加性字段：`SysSchool`（`@JsonIgnore licenseAttachmentFileId`, `@TableField(exist=false) licenseAttachmentUrl`, `minHoursSubject2`, `minHoursSubject3`, `strictHoursEnforcement`）、`SysCoach`（`@JsonIgnore licenseAttachmentFileId`, `@TableField(exist=false) licenseAttachmentUrl`）、`SysStudent`（`learningPermitIssueDate`, `learningPermitExpireDate`, `withdrawStatus`, `withdrawnAt`）、`BizAppointment`（`durationMinutes`, `appointmentEndTime`, `vehicleId`, `@TableField(exist=false) vehiclePlateNo`）、`BizReview`（`schoolReply`, `schoolReplyBy`, `schoolReplyAt`）
  - `SysMediaFileMapper`: 含原子 CAS 方法 `bindPendingFile(Long id, String expectedScope, String ownerRefType, Long ownerRefId, LocalDateTime now)`（条件 `WHERE id=#{id} AND biz_scope=#{expectedScope} AND bind_status='PENDING_BIND' AND deleted=0 AND (expires_at IS NULL OR expires_at > #{now})`）
  - `PublicRateLimitGuard`: `checkFileUpload(String subjectKey, boolean isGuest)`、`checkOnboardingUpload(HttpServletRequest request)`
  - `SecurityConfig`: 放行 `GET /files/public/**`、`GET /files/private/**`、`POST /files/upload`、`POST /files/upload/onboarding`、`GET /reviews/public/stages`（保留 2 参构造器）
  - `GlobalExceptionHandler`: 捕获 `MaxUploadSizeExceededException` 与 `MultipartException` 返回 HTTP 200 + `R.fail(400, ...)`

- [ ] **Step 1: Write failing contract assertions in `NginxGatewayConfigContractTest.java`**
  - Assert `deploy/nginx.conf` & `deploy/host-nginx.conf` define `location /api/files/` with `proxy_request_buffering off;` and `proxy_read_timeout 120s;` while preserving 1 WS + 5 SSE + 4 security headers.
  - Assert `deploy/docker-compose.yml` defines optional `minio` service under `profiles: ["storage"]` and `uploads-data` volume.
  - Assert `database/migrations/V20261231__saas_pkg2_storage_media_im_and_teaching_ops.sql` and `R20261231__saas_pkg2_storage_media_im_and_teaching_ops.sql` exist and do NOT contain `DROP INDEX \`uk_student_user\`` or `DROP INDEX uk_student_user`.

- [ ] **Step 2: Run contract test to verify RED**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=NginxGatewayConfigContractTest`
  - Expected: FAIL (`V20261231` / `/api/files/` / `minio` profile missing).

- [ ] **Step 3: Author `V20261231`/`R20261231`, configs, infra, entities/mappers, `GlobalExceptionHandler`, `SecurityConfig`, and rate limiters**
  - Author `V20261231` & `R20261231` per spec §2（7 张 `utf8mb4_unicode_ci` 新表含 6 类 `biz_scope` + 5 表加性列/索引，绝不触碰 `biz_review.uk_student_user`；`R20261231` 在同表上严格先 `DROP INDEX` 再 `DROP COLUMN`）。
  - Update `application.yml`（`spring.servlet.multipart.max-file-size: 12MB`、`max-request-size: 15MB`、`app.storage.*`、`app.exam.*`、`app.security.rate-limit.file-upload-*`）、`.env.example`、`deploy/docker-compose.yml`、`deploy/nginx.conf`、`deploy/host-nginx.conf`.
  - Add 7 new entities & 7 new Mappers in `com.jiakao.ydt.entity` / `com.jiakao.ydt.mapper`, add additive fields to 5 existing entities, add `selectByIdForUpdate` to `SysCoachMapper`.
  - Update `GlobalExceptionHandler` (`MaxUploadSizeExceededException`/`MultipartException` → `R.fail(400, ...)`), `SecurityConfig`, `PublicRateLimitProperties`, and `PublicRateLimitGuard`.

- [ ] **Step 4: Run contract tests and `test-compile` to verify GREEN**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=NginxGatewayConfigContractTest,AuthRegisterSecurityTest,PublicRateLimitGuardTest,FlywayBaselineSchemaContractTest`
  - Expected: ALL PASS.

- [ ] **Step 5: Commit**
  - Commit in Chinese: `feat(pkg2-foundation): 落地V20261231加性迁移、7张教务与存储实体Mapper及网关限流底座`

---

### Task 2: 统一对象存储 SPI（本地安全存储 + 纯 JDK 17 SigV4 S3/MinIO）、Magic Byte 校验与公私签名代理（Wave 1B，AC-S2-01）

**Files:**
- Create:
  - `springboot/src/main/java/com/jiakao/ydt/storage/StorageProperties.java`, `StoredObjectData.java`, `ObjectStorageService.java`, `LocalDiskObjectStorageService.java`, `AwsSigV4Signer.java`, `S3CompatibleObjectStorageService.java`, `ObjectStorageConfiguration.java`, `MediaFileValidator.java`, `MediaUrlSigner.java`, `MediaUploadVO.java`, `MediaStorageService.java`, `FileStorageController.java`
- Test:
  - `springboot/src/test/java/com/jiakao/ydt/storage/LocalDiskObjectStorageTest.java`
  - `springboot/src/test/java/com/jiakao/ydt/storage/AwsSigV4AndS3StorageTest.java`
  - `springboot/src/test/java/com/jiakao/ydt/storage/MediaFileValidatorAndSignerTest.java`
  - `springboot/src/test/java/com/jiakao/ydt/storage/FileStorageControllerTest.java`

**Interfaces:**
- Consumes: `SysMediaFileMapper`, `BizChatMessageMapper`, `BizChatParticipantMapper`, `ChatIdentityResolver`, `PublicRateLimitGuard`, `@AuditLog`
- Produces (供 Wave 2A/2C 直接复用):
  - `ObjectStorageService`: `providerName()`, `putObject(String, byte[], String)`, `getObject(String)`, `deleteObject(String)`, `exists(String)`
  - `MediaStorageService`:
    - `MediaUploadVO uploadForActor(ChatIdentity actor, MultipartFile file, String scope, Integer durationSec, HttpServletRequest request)`（支持 `AVATAR`/`QUALIFICATION_DOC`/`APPEAL_EVIDENCE`/`QUESTION_IMAGE`/`VENUE_MAP`/`CHAT_MEDIA` 6 大作用域；`APPEAL_EVIDENCE` 仅 `SCHOOL`/`ADMIN` 上传图片 ≤5MB 并写入 `school_id` 与 `PENDING_BIND`）
    - `MediaUploadVO uploadForOnboarding(MultipartFile file, HttpServletRequest request)`（返回 `fileId`, `previewUrl`, 一次性 HMAC `bindToken`）
    - `SysMediaFile bindPendingQualification(Long fileId, String bindToken, String ownerRefType, Long ownerRefId)`（恒定时间验签 `bindToken` + 原子 CAS `PENDING_BIND -> BOUND`）
    - `SysMediaFile bindAppealEvidence(Long fileId, Long schoolId, Long appealId)`（校验 `biz_scope=APPEAL_EVIDENCE` + `schoolId` 归属防跨校 IDOR + 原子 CAS `PENDING_BIND -> BOUND`）
    - `SysMediaFile verifyChatMediaBeforeSend(ChatIdentity actor, Long fileId, String expectedCategory)`（只读校验，兼容 `clientMsgId` 幂等重试）
    - `void bindChatMediaToMessage(Long fileId, Long messageId)`（`messageMapper.insert` 成功后原子 CAS `PENDING_BIND -> BOUND`）
    - `String buildAccessUrl(SysMediaFile file)` / `String buildSignedPrivateUrl(Long fileId)` / `String buildSignedChatMediaUrl(Long fileId, Long msgId)` / `String buildPublicUrl(Long fileId)`
    - `String refreshSignedUrl(SecurityUser actor, Long fileId)`
    - `StoredObjectData loadPublicContent(Long fileId)`
    - `StoredObjectData loadPrivateContent(Long fileId, Long msgId, long exp, String sig)`（强制核查签名、`msgId` 绑定、有效期、`deleted==0` 与对应聊天消息 `recalled==0`）
    - `void deleteFile(SecurityUser actor, Long fileId)`（`@AuditLog(module="STORAGE", action="FILE_DELETE")`；非管理员仅允许删本人 `PENDING_BIND` 或 `AVATAR`，禁止删已 `BOUND` 的 `CHAT_MEDIA`/`QUALIFICATION_DOC`/`APPEAL_EVIDENCE`）
  - REST: `POST /api/files/upload`, `POST /api/files/upload/onboarding`, `GET /api/files/public/{fileId}`, `GET /api/files/private/{fileId}`（含 HTTP `Range` 206 支持）, `GET /api/files/{fileId}/signed-url`, `DELETE /api/files/{fileId}`

- [ ] **Step 1: Write failing unit tests for storage SPI, SigV4 S3, Magic Byte validator, HMAC signer, and controller**
  - `LocalDiskObjectStorageTest`: tests atomic `put`/`get`/`exists`/`delete` in `@TempDir`, rejects `../etc/passwd`, `/abs/path`, `a\b.png`, and oversized keys (Review Focus #1).
  - `AwsSigV4AndS3StorageTest`: verifies `AwsSigV4Signer` canonical request & `AWS4-HMAC-SHA256` signature determinism + real JDK `com.sun.net.httpserver.HttpServer` stub round-trip (`PUT`/`GET`/`HEAD`/`DELETE`) verifying `Authorization`, `x-amz-date`, `x-amz-content-sha256` headers with zero third-party SDKs.
  - `MediaFileValidatorAndSignerTest`: verifies Magic Byte detection for JPEG/PNG/WEBP/GIF and WebM/OGG/MP4/MP3/WAV; rejects SVG (`<svg`) disguised as `.png` and HTML/ZIP payloads (Review Focus #1); verifies HMAC signed URL valid pass, tampered sig reject, expired `exp` reject.
  - `FileStorageControllerTest`: verifies role-scope RBAC (`STUDENT` rejected on `QUESTION_IMAGE` & `APPEAL_EVIDENCE`, `SCHOOL` allowed on `APPEAL_EVIDENCE`, `GUEST` rejected on `AUDIO` and allowed on `IMAGE` <= 3MB), onboarding upload returns `bindToken` and `bindPendingQualification` rejects missing/tampered/replayed `bindToken` (Review Focus #1), non-ADMIN `DELETE /files/{id}` rejects already-`BOUND` `CHAT_MEDIA`/`QUALIFICATION_DOC`/`APPEAL_EVIDENCE` with 403 while allowing `PENDING_BIND`/`AVATAR` and `ADMIN` deletion, recalled chat message makes `GET /files/private/{fileId}` immediately return 404 (Review Focus #1), HTTP `Range: bytes=0-9` returns `206 Partial Content`, and `MaxUploadSizeExceededException` returns HTTP 200 + `R.fail(400)`.

- [ ] **Step 2: Run tests to verify RED**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=LocalDiskObjectStorageTest,AwsSigV4AndS3StorageTest,MediaFileValidatorAndSignerTest,FileStorageControllerTest`
  - Expected: FAIL (classes not created yet).

- [ ] **Step 3: Implement `com.jiakao.ydt.storage.*`**
  - Implement `StorageProperties`, `ObjectStorageService`, `LocalDiskObjectStorageService`, `AwsSigV4Signer`, `S3CompatibleObjectStorageService` (JDK 17 `HttpClient`), `ObjectStorageConfiguration` (selects `LOCAL` by default, `S3` when `app.storage.provider=s3`).
  - Implement `MediaFileValidator`, `MediaUrlSigner`, `MediaStorageService`, and `FileStorageController` (supporting `Accept-Ranges: bytes` and `206 Partial Content` for `<audio>` seeking).

- [ ] **Step 4: Run tests and full `test-compile` to verify GREEN**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=LocalDiskObjectStorageTest,AwsSigV4AndS3StorageTest,MediaFileValidatorAndSignerTest,FileStorageControllerTest`
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test-compile`
  - Expected: ALL PASS, 0 compile errors.

- [ ] **Step 5: Commit**
  - Commit in Chinese: `feat(storage): 实现本地安全存储与纯JDK17 SigV4 S3适配器、魔数校验及短时签名访问端点`

---

### Task 3: 后端富媒体业务接入（入驻证件绑定 + IM `IMAGE`/`AUDIO` 消息闭环）（Wave 2A，AC-S2-02, AC-S2-03）

**Files:**
- Modify:
  - `springboot/src/main/java/com/jiakao/ydt/chat/model/ChatConstants.java`
  - `springboot/src/main/java/com/jiakao/ydt/chat/service/ChatForwardPolicy.java`
  - `springboot/src/main/java/com/jiakao/ydt/chat/service/ChatMessageService.java`
  - `springboot/src/main/java/com/jiakao/ydt/dto/RegisterSchoolRequest.java`, `RegisterCoachRequest.java`, `UserListVO.java`
  - `springboot/src/main/java/com/jiakao/ydt/service/AuthService.java`
  - `springboot/src/main/java/com/jiakao/ydt/controller/SchoolController.java`, `UserController.java`
- Test:
  - `springboot/src/test/java/com/jiakao/ydt/chat/ChatRichMediaMessageTest.java`
  - `springboot/src/test/java/com/jiakao/ydt/service/OnboardingQualificationUploadTest.java`

**Interfaces:**
- Consumes: `MediaStorageService`（Wave 1B：`bindPendingQualification`, `verifyChatMediaBeforeSend`, `bindChatMediaToMessage`, `buildSignedPrivateUrl`, `buildSignedChatMediaUrl`）
- Produces:
  - `ChatConstants.MSG_IMAGE = "IMAGE"`, `ChatConstants.MSG_AUDIO = "AUDIO"`
  - `ChatMessageService` 保留既有 12/13/14 参构造器，`@Autowired` 通过 `ObjectProvider<MediaStorageService>` 注入；发送 `IMAGE`/`AUDIO` 先只读校验 `fileId` 并支持 `clientMsgId` 幂等重试、写库成功后再原子绑定，并在 `toMessageVOs` 动态注入绑定 `msgId` 的新鲜签名 `url`
  - `RegisterSchoolRequest` / `RegisterCoachRequest` 加性追加 `licenseAttachmentFileId` + `licenseAttachmentBindToken`；`AuthService` 保留 7/13 参构造器、`SchoolController` 保留 3 参构造器、`UserController` 保留 3 参构造器（`@Autowired(required = false)` 注入 `MediaStorageService`）；`UserListVO.licenseAttachmentUrl`

- [ ] **Step 1: Write failing tests in `ChatRichMediaMessageTest` and `OnboardingQualificationUploadTest`**
  - `ChatRichMediaMessageTest`:
    - Sending `IMAGE` with client-supplied arbitrary `url` and missing/foreign `fileId` is rejected with 400/403 (Review Focus #1).
    - Valid `IMAGE` validates before insert, binds `sys_media_file` only after insert, stores `[图片]` in `content` and `{fileId, mimeType, sizeBytes}` in `payloadJson`, and `toMessageVOs` hydrates fresh `msgId`-bound signed `url`; duplicate retry with same `clientMsgId` returns existing message idempotently while reusing a `BOUND` `fileId` under a different `clientMsgId` is rejected 400.
    - Valid `AUDIO` (`durationSec=15`) succeeds for logged-in `STUDENT`/`COACH`, stores `[语音 15"]`; rejects `GUEST` with 403 and rejects `durationSec > 60` with 400.
    - Forwarding `IMAGE` succeeds via verified payload snapshot without uploader mismatch; forwarding `AUDIO` throws `403: "语音消息暂不支持转发"`.
    - Existing 12-arg `ChatMessageService` tests remain 100% compatible.
  - `OnboardingQualificationUploadTest`:
    - `registerSchool` / `registerCoach` with valid `licenseAttachmentFileId + licenseAttachmentBindToken` calls `bindPendingQualification`, persists `licenseAttachmentFileId`, and `SchoolController.page` / `UserController.page` hydrate signed `licenseAttachmentUrl`; missing/wrong `bindToken` rejects 400/403; omitting both stays backward compatible; `SysSchool` JSON serialization omits `licenseAttachmentFileId` (`@JsonIgnore`).

- [ ] **Step 2: Run tests to verify RED**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=ChatRichMediaMessageTest,OnboardingQualificationUploadTest`
  - Expected: FAIL.

- [ ] **Step 3: Implement IM `IMAGE`/`AUDIO` support, forward policy, and onboarding qualification binding**
  - Add `MSG_IMAGE` and `MSG_AUDIO` to `ChatConstants`.
  - Update `ChatForwardPolicy` to allow `MSG_IMAGE` and explicitly reject `MSG_AUDIO`.
  - Update `ChatMessageService` (`sendMessage`, `forwardMessage`, `toMessageVOs`) preserving all legacy constructors.
  - Wire optional `licenseAttachmentFileId + licenseAttachmentBindToken` in `RegisterSchoolRequest`, `RegisterCoachRequest`, `AuthService` (keep 7/13-arg constructors, `registerSchool` signature & `@Caching`), and hydrate `licenseAttachmentUrl` in `SchoolController` & `UserController` (keep 3-arg constructors via `@Autowired(required = false)`).

- [ ] **Step 4: Run tests to verify GREEN**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=ChatRichMediaMessageTest,OnboardingQualificationUploadTest,ChatMessageRichFeaturesTest,ChatCodeReviewRegressionTest,RedisCacheBehaviorTest,AuthRegisterSecurityTest`
  - Expected: ALL PASS.

- [ ] **Step 5: Commit**
  - Commit in Chinese: `feat(media-im): 接入入驻资质附件绑定与IM图片语音消息收发转发安全闭环`

---

### Task 4: 前端统一上传组件、全站图片入口与 IM 原生图片灯箱/语音录播（Wave 2A，AC-S2-02, AC-S2-03）

**Files:**
- Create:
  - `vue/src/api/storage.js`
  - `vue/src/components/common/MediaUploadField.vue`, `vue/src/components/common/MediaUploadField.test.js`
  - `vue/src/components/chat/ChatRichMedia.test.js`
- Modify:
  - `vue/src/components/workspace/UserProfileDialog.vue`
  - `vue/src/views/RegisterSchool.vue`, `vue/src/views/RegisterCoach.vue`
  - `vue/src/views/admin/SchoolList.vue`, `vue/src/views/admin/UserList.vue`, `vue/src/views/admin/QuestionList.vue`, `vue/src/views/exam/VenueList.vue`
  - `vue/src/components/chat/ChatComposer.vue`, `vue/src/components/chat/ChatMessageStream.vue`, `vue/src/components/chat/ChatWorkspace.vue`

**Interfaces:**
- Consumes: `/files/upload`, `/files/upload/onboarding`, `chatSendMessage`（复用已有 `chatStore` 发送通道，不新增 `@/api/chat` 导出）
- Produces:
  - `vue/src/api/storage.js`: `uploadMediaFile(file, scope, extra)`, `uploadOnboardingFile(file)`, `getSignedFileUrl(fileId)`, `deleteMediaFile(fileId)`
  - `MediaUploadField.vue`: 通用无依赖上传组件（`scope`, `onboarding`, `modelValue`, `previewUrl`, `accept`, `maxSizeMb`）

- [ ] **Step 1: Write failing Vitest tests in `MediaUploadField.test.js` and `ChatRichMedia.test.js`**
  - `MediaUploadField.test.js`: verifies file selection validates size/type, invokes `uploadMediaFile`/`uploadOnboardingFile`, renders preview thumbnail and clear button.
  - `ChatRichMedia.test.js`:
    - `ChatComposer.vue` exposes image upload button (for all) and voice record/upload button (hidden for `isGuest=true`), emits `send-image` and `send-audio` with uploaded `fileId` + `durationSec`, falls back to audio file picker when `MediaRecorder` is absent.
    - `ChatMessageStream.vue` renders `IMAGE` bubble with clickable `<Teleport>` fullscreen lightbox (closes on Esc) and `AUDIO` bubble with duration badge + native `<audio controls>`.

- [ ] **Step 2: Run tests to verify RED**
  - Run: `cd vue; npx.cmd vitest run src/components/common/MediaUploadField.test.js src/components/chat/ChatRichMedia.test.js`
  - Expected: FAIL.

- [ ] **Step 3: Implement `storage.js`, `MediaUploadField.vue`, site-wide upload touchpoints, and IM image/audio UI**
  - Create `vue/src/api/storage.js` and `MediaUploadField.vue`.
  - Wire avatar upload into `UserProfileDialog.vue` (keep URL input), question image upload into `QuestionList.vue`, route map image upload into `VenueList.vue`, qualification attachment upload into `RegisterSchool.vue` / `RegisterCoach.vue` **strictly after password inputs** and only include `licenseAttachmentFileId` + `licenseAttachmentBindToken` in payload when uploaded (Review Focus #6!), and clickable signed preview thumbnails into `SchoolList.vue` & `UserList.vue`.
  - Add image upload + native `MediaRecorder` (60s cap, MIME negotiation, file fallback) into `ChatComposer.vue`, `IMAGE` lightbox + `AUDIO` `<audio controls>` + update `canForwardMsg` to allow `'IMAGE'` and reject `'AUDIO'` in `ChatMessageStream.vue`, and wire `send-image`/`send-audio` in `ChatWorkspace.vue`.

- [ ] **Step 4: Run new & existing regression tests to verify GREEN**
  - Run: `cd vue; npx.cmd vitest run src/components/common/MediaUploadField.test.js src/components/chat/ChatRichMedia.test.js src/components/chat/ChatWorkspace.test.js src/components/workspace/UserProfileDialog.test.js src/views/RegisterOnboarding.test.js src/views/admin/QuestionList.test.js src/views/admin/SchoolList.test.js src/views/admin/UserList.test.js`
  - Expected: ALL PASS, 0 existing test breakage.

- [ ] **Step 5: Commit**
  - Commit in Chinese: `feat(media-ui): 落地全站无依赖图片上传组件与IM图片灯箱预览及原生语音录播`

---

### Task 5: 公安部 162 号令完整闭环（3 年有效期、5 次上限、可配置学时门槛与定时到期预警）（Wave 2B，AC-S2-04, AC-S2-05）

**Files:**
- Create:
  - `springboot/src/main/java/com/jiakao/ydt/config/ExamPolicyProperties.java`
  - `springboot/src/main/java/com/jiakao/ydt/dto/SchoolExamPolicyRequest.java`, `SchoolExamPolicyVO.java`
  - `springboot/src/main/java/com/jiakao/ydt/controller/SchoolExamPolicyController.java`
- Modify:
  - `springboot/src/main/java/com/jiakao/ydt/dto/ExamReadinessDto.java`
  - `springboot/src/main/java/com/jiakao/ydt/service/ExamReadinessService.java`
  - `springboot/src/main/java/com/jiakao/ydt/service/ExamRegistrationCommandService.java`
  - `springboot/src/main/java/com/jiakao/ydt/controller/ExamRegistrationController.java`
  - `springboot/src/main/java/com/jiakao/ydt/alert/monitor/AlertScheduledMonitor.java`
- Test:
  - `springboot/src/test/java/com/jiakao/ydt/service/Decree162ComplianceAndAlertTest.java`
  - `springboot/src/test/java/com/jiakao/ydt/service/ExamReadinessAndOfficialBookingTest.java`

**Interfaces:**
- Consumes: `SysStudent`（`learningPermitIssueDate`, `learningPermitExpireDate`, `withdrawStatus`）、`SysSchool`（`minHoursSubject2`, `minHoursSubject3`, `strictHoursEnforcement`）、`BizVehicleMapper`、`AlertNotificationService.emitSystemAlert`、`@AuditLog`
- Produces:
  - `ExamReadinessDto`: 保留 12 参构造器 + 加性 7 字段（`learningPermitExpireDate`, `permitDaysRemaining`, `subjectAttemptsUsed`, `subjectAttemptsLimit`, `requiredHours`, `completedHours`, `strictHoursEnforced`）
  - REST: `GET /api/schools/my/exam-policy`, `PUT /api/schools/my/exam-policy`, `PUT /api/exam-registrations/students/{studentId}/learning-permit`（`@AuditLog`）

- [ ] **Step 1: Write failing tests in `Decree162ComplianceAndAlertTest` and update `ExamReadinessAndOfficialBookingTest` check count**
  - `Decree162ComplianceAndAlertTest`:
    - `SUBJECT1` passing at stage 1 sets `learningPermitIssueDate` & `learningPermitExpireDate = issueDate.plusYears(3)`; stage 4 passing `SUBJECT1` does NOT call `studentMapper.updateById` (Review Focus #3).
    - Expired learning permit blocks both `ExamReadinessService.evaluate` (`PERMIT_VALIDITY=BLOCK`) and `ExamRegistrationCommandService.create` (400); permit expiring within 90 days returns `WARN`; historical `NULL` permit returns `PASS`.
    - `SUBJECT2`/`SUBJECT3` with 5 historical `FAILED` records blocks both readiness (`FIVE_ATTEMPT_LIMIT=BLOCK`) and `create` (400); 4 failures returns `WARN`; `SUBJECT1`/`SUBJECT4` never capped.
    - Configurable school hours: `strictHoursEnforcement=0` returns `WARN` when hours < required; `strictHoursEnforcement=1` returns `BLOCK` and rejects `create`.
    - `AlertScheduledMonitor.scanLearningPermitExpirations()` emits deduplicated alerts (`PERMIT_EXPIRE:S...`) to student & bound coach for 90d/30d/expired permits; `scanVehicleExpirations()` emits deduplicated alerts (`VEHICLE_EXPIRE:V...`) to school for inspection/insurance expiring <= 30d.
  - Update `ExamReadinessAndOfficialBookingTest:99` `hasSize(4)` → `hasSize(6)`（反映新增 `PERMIT_VALIDITY` 与 `FIVE_ATTEMPT_LIMIT` 两项合规自检，严禁删除用例）。

- [ ] **Step 2: Run tests to verify RED**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=Decree162ComplianceAndAlertTest,ExamReadinessAndOfficialBookingTest`
  - Expected: FAIL.

- [ ] **Step 3: Implement 162 Decree engine, policy controller, and scheduled expiry monitors**
  - Implement `ExamPolicyProperties`, `SchoolExamPolicyRequest`/`VO`, `SchoolExamPolicyController` (`@AuditLog`).
  - Extend `ExamReadinessDto` (keeping 12-arg constructor), `ExamReadinessService` (keeping 4/5-arg constructors), `ExamRegistrationCommandService` (keeping 3-arg constructor, adding 162 enforcement + permit auto-issuance + manual permit update), `ExamRegistrationController` (keeping 5/6-arg constructors), and `AlertScheduledMonitor` (`scanLearningPermitExpirations` + `scanVehicleExpirations`).

- [ ] **Step 4: Run tests to verify GREEN**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=Decree162ComplianceAndAlertTest,ExamReadinessAndOfficialBookingTest,ExamRegistrationCommandServiceTest`
  - Expected: ALL PASS.

- [ ] **Step 5: Commit**
  - Commit in Chinese: `feat(decree162): 落地162号令3年有效期、5次约考上限、可配置学时门槛与到期定时预警`

---

### Task 6: 预约时段区间防重叠、教练周排班请假、空闲时段与教练车台账后端（Wave 2B，AC-S2-06, AC-S2-07, AC-S2-08）

**Files:**
- Create:
  - `springboot/src/main/java/com/jiakao/ydt/dto/AvailableSlotVO.java`, `CoachScheduleSlotRequest.java`, `CoachLeaveRequest.java`, `CoachLeaveReviewRequest.java`, `VehicleSaveRequest.java`
  - `springboot/src/main/java/com/jiakao/ydt/service/CoachScheduleService.java`, `VehicleService.java`
  - `springboot/src/main/java/com/jiakao/ydt/controller/TeachingOpsController.java`
- Modify:
  - `springboot/src/main/java/com/jiakao/ydt/controller/AppointmentController.java`
  - `springboot/src/main/java/com/jiakao/ydt/service/AppointmentCommandService.java`
  - `springboot/src/main/java/com/jiakao/ydt/service/UserDisplayService.java`
  - `springboot/src/main/java/com/jiakao/ydt/copilot/service/HomeChatActionCardDeriver.java`
- Test:
  - `springboot/src/test/java/com/jiakao/ydt/service/AppointmentOverlapScheduleVehicleTest.java`

**Interfaces:**
- Consumes: `BizAppointmentMapper`, `SysCoachMapper.selectByIdForUpdate`, `BizCoachScheduleMapper`, `BizCoachLeaveMapper`, `BizVehicleMapper`, `AlertNotificationService`, `@AuditLog`
- Produces:
  - `CoachScheduleService`: `listSchedules`, `replaceSchedules` (`@AuditLog`), `submitLeave`, `listLeaves`, `reviewLeave` (`@AuditLog`), `cancelLeave`, `assertBookableByScheduleAndLeave(Long coachId, LocalDateTime start, LocalDateTime end)`, `listAvailableSlots(SecurityUser actor, Long coachId, LocalDate date, int durationMinutes)`
  - `VehicleService`: `listVehicles`, `createVehicle` (`@AuditLog`), `updateVehicle` (`@AuditLog`), `updateStatus` (`@AuditLog`), `deleteVehicle` (`@AuditLog`), `resolveAndValidateVehicleForBooking(Long schoolId, Long coachId, Long requestedVehicleId, LocalDateTime start, LocalDateTime end)`
  - REST: `GET /api/appointments/available-slots`, `GET/PUT /api/teaching-ops/schedules`, `GET/POST /api/teaching-ops/leaves`, `PUT /api/teaching-ops/leaves/{id}/review`, `PUT /api/teaching-ops/leaves/{id}/cancel`, `GET/POST/PUT/DELETE /api/teaching-ops/vehicles`, `PUT /api/teaching-ops/vehicles/{id}/status`

- [ ] **Step 1: Write failing tests in `AppointmentOverlapScheduleVehicleTest.java`**
  - Interval overlap: `10:00–12:00` rejects overlapping `11:00–13:00` and `09:00–11:00` (coach, student, or vehicle), allows adjacent `12:00–14:00`; validates whitelist `durationMinutes ∈ {60, 90, 120, 180}` (default `120`); verifies `COMPLETED` creates `BizTraining` with `durationHours = durationMinutes / 60.0` (e.g. `90` → `1.5`, `120` → `2.0`); verifies withdrawn student cannot book (Review Focus #2).
  - Schedule & leave: coach with configured Monday 08:00–12:00 rejects Monday 14:00 booking while coach with 0 configured rows allows any future slot; approved leave blocks overlapping booking; approving a leave counts affected appointments and emits alerts; `listAvailableSlots` marks booked & leave slots unavailable.
  - Vehicle ledger: enforces unique `(schoolId, plateNo)`, cross-school 403, blocks deleting vehicle with active `BOOKED`/`CHECKED_IN` appointments, auto-assigns coach's default `AVAILABLE` vehicle when omitted.
  - `HomeChatActionCardDeriver` skips coach leave slots and overlapping intervals when generating `APPOINTMENT_PREFILL` candidate slots while keeping 8-arg constructor intact.

- [ ] **Step 2: Run test to verify RED**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=AppointmentOverlapScheduleVehicleTest`
  - Expected: FAIL.

- [ ] **Step 3: Implement `CoachScheduleService`, `VehicleService`, `TeachingOpsController`, and upgrade `AppointmentCommandService` / `HomeChatActionCardDeriver`**
  - Keep `AppointmentCommandService` 5-arg constructor, `AppointmentController` 5-arg constructor, `UserDisplayService` 4-arg constructor, and `HomeChatActionCardDeriver` 8-arg constructor intact; inject new services/mappers via `ObjectProvider` or `@Autowired(required = false)`.
  - Use `sysCoachMapper.selectByIdForUpdate(coachId)` + SQL `COALESCE(appointment_end_time, DATE_ADD(...)) > startTime AND appointment_time < endTime` `FOR UPDATE` on `appointmentMapper.selectList(...)` (Review Focus #2).
  - Enrich `BizAppointment.vehiclePlateNo` in `UserDisplayService.fillAppointmentParties` (nullable `vehicleMapper`).

- [ ] **Step 4: Run new & existing tests to verify GREEN**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=AppointmentOverlapScheduleVehicleTest,AppointmentCommandServiceTest,AppointmentControllerP1Test,HomeChatActionCardDeriverTest`
  - Expected: ALL PASS.

- [ ] **Step 5: Commit**
  - Commit in Chinese: `feat(teaching-ops): 落地预约SQL区间防重叠、教练周排班请假、空闲时段与教练车资产台账`

---

### Task 7: 前端 162 号令自检增强、预约时段/车辆选择与「排班与车队」页面（Wave 2B，AC-S2-04..08）

**Files:**
- Create:
  - `vue/src/api/teachingOps.js`
  - `vue/src/views/teaching/TeachingOps.vue`
  - `vue/src/views/teaching/TeachingOps.test.js`
- Modify:
  - `vue/src/router/routes.js`（仅在 `教学与招生` 连续区 `trainings` 后、`venues` 前追加 `/app/teaching-ops`）
  - `vue/src/layout/MainLayout.vue`（注册 `CalendarRange` 图标与 `'WsTeachingOps'` KeepAlive）
  - `vue/src/components/exam/ExamCollaborationWorkbench.vue`（展示 3 年学习证明有效期倒计时、5 次上限剩余次数与学时达标进度）
  - `vue/src/views/teaching/AppointmentList.vue`（保留 4 字段 `form` 与 `WsStatusBadge` 数量，新增可选时长/空闲时段/教练车选择与展示）

**Interfaces:**
- Consumes: `/teaching-ops/*`, `/appointments/available-slots`, `/schools/my/exam-policy`, `ExamReadinessDto` 扩展字段
- Produces: `vue/src/api/teachingOps.js`（独立模块，不污染 `@/api/biz`）、`/app/teaching-ops`（「排班与车队」，角色 `['ADMIN','SCHOOL','COACH']`）

- [ ] **Step 1: Write failing Vitest tests in `TeachingOps.test.js`**
  - Renders 2 tabs（「教练排班与请假」「教练车台账」+ 驾校端「162 学时策略」配置卡）for `SCHOOL`/`ADMIN`/`COACH` with proper role permissions (`COACH` read-only on vehicles, can edit own schedule & submit leave; `SCHOOL` can approve leave & CRUD vehicles & save exam policy).
  - Verifies `/app/teaching-ops` sits inside `教学与招生` contiguous group and does not break `MainLayout.test.js` route transition direction.

- [ ] **Step 2: Run tests to verify RED**
  - Run: `cd vue; npx.cmd vitest run src/views/teaching/TeachingOps.test.js`
  - Expected: FAIL.

- [ ] **Step 3: Implement `teachingOps.js`, `TeachingOps.vue`, route registration, `ExamCollaborationWorkbench` & `AppointmentList` enhancements**
  - Register `{ path: 'teaching-ops', name: 'TeachingOps', component: () => import('@/views/teaching/TeachingOps.vue'), meta: { title: '排班与车队', roles: ['ADMIN', 'SCHOOL', 'COACH'], group: '教学与招生', icon: 'CalendarRange' } }` right after `trainings` in `routes.js` and add `CalendarRange` + `'WsTeachingOps'` in `MainLayout.vue`.
  - In `AppointmentList.vue`, store `durationMinutes` (`ref(120)`) and `selectedVehicleId` (`ref(null)`) separately from `form` (keeping `form` exact 4 keys for Review Focus #6!), fetch available slots / vehicles on demand when dialog opens (swallowing errors silently if unmocked), and render duration + plateNo in plain `<span>` (never extra `WsStatusBadge`!).
  - In `ExamCollaborationWorkbench.vue`, display `learningPermitExpireDate` / `permitDaysRemaining`, `subjectAttemptsUsed / subjectAttemptsLimit`, and `completedHours / requiredHours` badges when present.

- [ ] **Step 4: Run new & existing regression tests to verify GREEN**
  - Run: `cd vue; npx.cmd vitest run src/views/teaching/TeachingOps.test.js src/layout/MainLayout.test.js src/router/routes.test.js src/views/teaching/AppointmentList.test.js src/views/exam/ExamRegistration.test.js src/components/exam/ExamCollaborationWorkbench.test.js`
  - Expected: ALL PASS.

- [ ] **Step 5: Commit**
  - Commit in Chinese: `feat(teaching-ops-ui): 落地排班与车队页面、162号令自检展示与预约空闲时段选车交互`

---

### Task 8: 学员换教练与退学审批流转及 IM 自动同步（Wave 2C，AC-S2-09）

**Files:**
- Create:
  - `springboot/src/main/java/com/jiakao/ydt/dto/StudentTransferCreateRequest.java`, `StudentTransferHandleRequest.java`, `StudentTransferVO.java`
  - `springboot/src/main/java/com/jiakao/ydt/service/StudentTransferService.java`
  - `springboot/src/main/java/com/jiakao/ydt/controller/StudentTransferController.java`
- Modify:
  - `springboot/src/main/java/com/jiakao/ydt/chat/event/ChatRelationshipEvent.java`
  - `springboot/src/main/java/com/jiakao/ydt/chat/event/ChatRelationshipEventListener.java`
  - `springboot/src/main/java/com/jiakao/ydt/chat/service/ChatGroupSyncService.java`
  - `springboot/src/main/java/com/jiakao/ydt/service/StudentPortalService.java`（重报名清除 `withdrawStatus`/`withdrawnAt`，保留 7 参构造器）
- Test:
  - `springboot/src/test/java/com/jiakao/ydt/service/StudentTransferAndImSyncTest.java`

**Interfaces:**
- Consumes: `BizStudentTransferRequestMapper`, `SysStudentMapper`, `SysUserMapper`, `SysCoachMapper`, `BizAppointmentMapper`, `BizExamRegistrationMapper`, `AlertNotificationService`, `@AuditLog`
- Produces:
  - `ChatRelationshipEvent.studentCoachChanged(Long schoolId, Long fromCoachId, Long toCoachId, Long studentId, Long studentUserId)`
  - `ChatRelationshipEvent.studentWithdrawn(Long schoolId, Long coachId, Long studentId, Long studentUserId)`
  - `ChatGroupSyncService.onStudentCoachChanged(...)` & `onStudentWithdrawn(...)`（均标注 `@Transactional(propagation = Propagation.REQUIRES_NEW)`）
  - REST: `POST /api/student-transfers`, `GET /api/student-transfers`, `PUT /api/student-transfers/{id}/cancel`, `PUT /api/student-transfers/{id}/handle`（`@AuditLog`）

- [ ] **Step 1: Write failing tests in `StudentTransferAndImSyncTest.java`**
  - Student submits `CHANGE_COACH` (rejects cross-school/same coach/duplicate PENDING) and `WITHDRAW` (rejects graduated stage 5).
  - School approves `CHANGE_COACH`: updates `sys_student.coach_id = toCoachId`, publishes `STUDENT_COACH_CHANGED`; `ChatGroupSyncService.onStudentCoachChanged` sets old coach group to `READ_ONLY_LEFT` + `leftAtMsgId`, freezes old coach direct chat when no active appointment exists, and joins new coach group.
  - School approves `WITHDRAW`: cancels active `BOOKED`/`CHECKED_IN` appointments, closes `SUBMITTED` exam registrations, uses `LambdaUpdateWrapper` to explicitly set `sys_student.school_id = null, coach_id = null, withdraw_status = 'WITHDRAWN'` and `sys_user.school_id = null` (Review Focus #4!), publishes `STUDENT_WITHDRAWN`; `ChatGroupSyncService.onStudentWithdrawn` exits old coach group (`READ_ONLY_LEFT`) and freezes old school/coach `DIRECT` chats; subsequently calling `StudentPortalService.enroll` on the withdrawn student preserves `studentMapper.updateById(st)` AND executes `LambdaUpdateWrapper` clearing `withdraw_status = null, withdrawn_at = null` (Review Focus #4!).
  - Cross-school `SCHOOL` handling throws 403; `onStudentCoachChanged`/`onStudentWithdrawn` both declare `@Transactional(propagation = Propagation.REQUIRES_NEW)`.

- [ ] **Step 2: Run test to verify RED**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=StudentTransferAndImSyncTest`
  - Expected: FAIL.

- [ ] **Step 3: Implement transfer workflow, IM sync events/handlers, and re-enroll cleanup**
  - Implement `StudentTransferService` (`@AuditLog` on `handleRequest`, `selectByIdForUpdate` lock, `LambdaUpdateWrapper` explicit null clear on withdrawal) and `StudentTransferController`.
  - Add `STUDENT_COACH_CHANGED` / `STUDENT_WITHDRAWN` to `ChatRelationshipEvent`, wire listener in `ChatRelationshipEventListener`, and implement `REQUIRES_NEW` handlers in `ChatGroupSyncService`.
  - In `StudentPortalService.enroll`, keep existing `studentMapper.updateById(st)` (preserving `StudentPortalServiceTest:117` & 7-arg constructor / `@Caching`), and when original `withdrawStatus != null || withdrawnAt != null`, execute an explicit `LambdaUpdateWrapper` setting `withdrawStatus = null, withdrawnAt = null`.

- [ ] **Step 4: Run new & existing tests to verify GREEN**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=StudentTransferAndImSyncTest,ChatGroupSyncAndLifecycleTest,ChatCodeReviewRegressionTest,StudentPortalServiceTest`
  - Expected: ALL PASS.

- [ ] **Step 5: Commit**
  - Commit in Chinese: `feat(student-transfer): 落地学员换教练与退学审批流转及IM群组私聊自动同步归档`

---

### Task 9: 分阶段评价、驾校官方回复与评价申诉治理后端（Wave 2C，AC-S2-10, AC-S2-11）

**Files:**
- Create:
  - `springboot/src/main/java/com/jiakao/ydt/dto/StageReviewCreateRequest.java`, `StageReviewVO.java`, `SchoolReviewReplyRequest.java`, `ReviewAppealCreateRequest.java`, `ReviewAppealHandleRequest.java`, `ReviewAppealVO.java`
  - `springboot/src/main/java/com/jiakao/ydt/service/ReviewOpsService.java`
  - `springboot/src/main/java/com/jiakao/ydt/controller/ReviewOpsController.java`
- Modify:
  - `springboot/src/main/java/com/jiakao/ydt/dto/ReviewPublicVO.java`（追加 `schoolReply`, `schoolReplyAt`）
  - `springboot/src/main/java/com/jiakao/ydt/service/ReviewQueryService.java`（透出 `schoolReply`, `schoolReplyAt`）
- Test:
  - `springboot/src/test/java/com/jiakao/ydt/service/StageReviewReplyAndAppealTest.java`

**Interfaces:**
- Consumes: `BizStageReviewMapper`, `BizReviewMapper`, `BizReviewAppealMapper`, `ContentModerationService`, `ReviewInsightService.refreshAfterModeration`, `MediaStorageService`（`bindAppealEvidence`, `buildSignedPrivateUrl`）, `CacheManager`, `AlertNotificationService`, `@AuditLog`
- Produces:
  - REST:
    - `POST /api/reviews/stage`, `GET /api/reviews/stage/mine`, `GET /api/reviews/public/stages`
    - `GET /api/reviews/school/manage`, `POST /api/reviews/{reviewId}/reply`, `POST /api/reviews/stage/{stageReviewId}/reply`（`@AuditLog`）
    - `POST /api/reviews/appeals`, `GET /api/reviews/appeals`, `PUT /api/reviews/appeals/{id}/handle`（`@AuditLog`）

- [ ] **Step 1: Write failing tests in `StageReviewReplyAndAppealTest.java`**
  - Stage review: student at stage 2 can submit `SUBJECT2` review but is rejected on `SUBJECT3`/`GRADUATION`; duplicate `(student, stageCode)` rejected; fraud/exposed-phone content blocked by `ContentModerationService`; `biz_review.uk_student_user` untouched.
  - School reply: `SCHOOL` can reply once to own-school non-hidden `FINAL_REVIEW` or `STAGE_REVIEW`; second reply rejected (400); cross-school rejected (403); violating reply text blocked by `ContentModerationService`; evicts `REVIEWS_PUBLIC_RECENT`; `ReviewQueryService.recentPublic` exposes `schoolReply` & `schoolReplyAt`.
  - Review appeal: `SCHOOL` files appeal (cannot hide directly, duplicate `PENDING` rejected; optional `evidenceFileId` validated via `bindAppealEvidence` asserting `APPEAL_EVIDENCE` scope & same-school ownership to block cross-school IDOR); `ADMIN` handles `UPHELD_HIDDEN` -> sets `hidden = 1`, evicts 4 public caches, triggers `reviewInsightService.refreshAfterModeration`, notifies school; `REJECTED` leaves `hidden = 0`; non-`ADMIN` calling `/handle` gets 403 (Review Focus #5).

- [ ] **Step 2: Run test to verify RED**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=StageReviewReplyAndAppealTest`
  - Expected: FAIL.

- [ ] **Step 3: Implement `ReviewOpsService`, `ReviewOpsController`, and extend `ReviewPublicVO`/`ReviewQueryService`**
  - Implement all stage review, school reply, and appeal adjudication endpoints with `@AuditLog`, `ContentModerationService`, `CacheManager` eviction, and `TransactionSynchronization.afterCommit` insight refresh.

- [ ] **Step 4: Run new & existing tests to verify GREEN**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=StageReviewReplyAndAppealTest,ContentModerationAndReportTest,RedisCacheBehaviorTest`
  - Expected: ALL PASS.

- [ ] **Step 5: Commit**
  - Commit in Chinese: `feat(review-ops): 落地分阶段评价、驾校单次合规回复与管理员评价申诉裁决闭环`

---

### Task 10: 前端换教练/退学、分阶段评价、驾校回复与申诉治理视图（Wave 2C，AC-S2-09..11）

**Files:**
- Create:
  - `vue/src/api/reviewOps.js`（同时封装 `studentTransfers*`、`stageReviews*`、`schoolReply*`、`reviewAppeals*` 与佐证图直传辅助函数，确保零跨轨依赖）
  - `vue/src/views/student/StudentTransferAndStageReview.test.js`
  - `vue/src/views/admin/ReviewAppealGovernance.test.js`
- Modify:
  - `vue/src/views/student/StudentDriving.vue`（增加「阶段评价」与「换教练/退学申请」按需弹窗按钮，不触碰 `@/api/biz` 导入且不引入 12 个 `FORBIDDEN_STUDENT_TERMS` 禁词）
  - `vue/src/views/enrollment/EnrollmentList.vue`（顶部增加「招生线索 / 学籍异动审批」Tab，切 Tab 懒加载 `@/api/reviewOps.js` 不影响 `onMounted` 存量单测，供 `SCHOOL`/`ADMIN` 审批换教练与退学）
  - `vue/src/components/home/SchoolDiscoverySection.vue`（纯展示追加驾校官方回复块，零 API 导入，不破坏走马灯 CSS 选择器）
  - `vue/src/views/Dashboard.vue`（`SCHOOL` 增加「学员评价回复与申诉」管理面板）
  - `vue/src/views/admin/AuditAndModeration.vue`（增加第 3 Tab「评价申诉复核」，切 Tab 懒加载 `@/api/reviewOps.js`，`ADMIN` 裁决，`SCHOOL` 只读查看进度且不渲染裁决按钮）

**Interfaces:**
- Consumes: `/student-transfers*`, `/reviews/stage*`, `/reviews/*/reply`, `/reviews/school/manage`, `/reviews/appeals*`
- Produces: `vue/src/api/reviewOps.js`、五端交互完整闭环

- [ ] **Step 1: Write failing Vitest tests in `StudentTransferAndStageReview.test.js` and `ReviewAppealGovernance.test.js`**
  - `StudentTransferAndStageReview.test.js`: verifies `StudentDriving.vue` opens stage review dialog & submits `SUBJECT2` review via `reviewOps.js`, opens transfer/withdraw dialog & submits `CHANGE_COACH` / `WITHDRAW`, and still passes all `FORBIDDEN_STUDENT_TERMS` checks; verifies `SchoolDiscoverySection.vue` renders `schoolReply` block when present without breaking carousel selectors.
  - `ReviewAppealGovernance.test.js`: verifies `EnrollmentList.vue` does NOT call transfer API on mount and lazy-loads on switching to transfer approval tab to approve/reject requests; verifies `AuditAndModeration.vue` does NOT call appeal API on mount and lazy-loads 3rd tab「评价申诉复核」allowing `ADMIN` to adjudicate `UPHELD_HIDDEN`/`REJECTED` while `SCHOOL` renders read-only with zero adjudicate buttons (Review Focus #6).

- [ ] **Step 2: Run tests to verify RED**
  - Run: `cd vue; npx.cmd vitest run src/views/student/StudentTransferAndStageReview.test.js src/views/admin/ReviewAppealGovernance.test.js`
  - Expected: FAIL.

- [ ] **Step 3: Implement `reviewOps.js` and update the 5 Vue views**
  - Implement `vue/src/api/reviewOps.js`.
  - Update `StudentDriving.vue`, `EnrollmentList.vue`, `SchoolDiscoverySection.vue`, `Dashboard.vue`, `AuditAndModeration.vue` strictly observing Review Focus #6.

- [ ] **Step 4: Run new & existing regression tests to verify GREEN**
  - Run: `cd vue; npx.cmd vitest run src/views/student/StudentTransferAndStageReview.test.js src/views/admin/ReviewAppealGovernance.test.js src/views/student/StudentDriving.test.js src/views/enrollment/EnrollmentList.test.js src/components/home/SchoolDiscoverySection.test.js src/views/Dashboard.test.js src/views/admin/AuditAndModeration.test.js`
  - Expected: ALL PASS.

- [ ] **Step 5: Commit**
  - Commit in Chinese: `feat(student-review-ui): 落地换教练退学申请审批、分阶段评价与驾校回复申诉治理前端`

---

### Task 11: MySQL 8 真库 22 版本 Flyway 零漂移验证、全量回归与交接证据落盘（Wave 3，AC-S2-12）

**Files:**
- Modify:
  - `springboot/src/test/java/com/jiakao/ydt/database/FlywayMySqlIntegrationTest.java`（更新版本门禁 `>= 22` / `"20261231"`，新增 `v20261231ForwardRollbackAndReapplyDrillOnIsolatedDatabase` 校验 7 张新表 `utf8mb4_unicode_ci`、5 表加性列/索引、`biz_review.uk_student_user` 完好保留以及回滚/重放零漂移）
  - `AGENTS.md`, `CODEBUDDY.md`（记录包 2 验收成果、锚点 `post-saas-pkg2` 与包 3 启动要求）
- Create:
  - `docs/superpowers/evidence/2026-12-29-pkg2-storage-media-im-and-teaching-ops-verification.md`

**Interfaces:**
- Consumes: 合并后的 Wave 1 + Wave 2A/2B/2C 完整代码
- Produces: 真库 22 版本 Flyway 零漂移记录、全量后端/前端/JAR/Vite 验收证据与刷新后的交接文档

- [ ] **Step 1: Add `v20261231ForwardRollbackAndReapplyDrillOnIsolatedDatabase` and bump version expectation in `FlywayMySqlIntegrationTest.java`**
  - Update `emptyDatabaseMigratesCleanlyAndMatchesExistingSchemaWithZeroDrift` to assert `migrationsExecuted >= 22` & `targetSchemaVersion == "20261231"` and `existingDatabaseBaselineSkipsHistoryAndAppliesOnlyNewerMigrations` to baseline at `20261231` with simulated `V20261232`.
  - Add `v20261231ForwardRollbackAndReapplyDrillOnIsolatedDatabase` asserting all 7 new tables are `utf8mb4_unicode_ci`, `biz_review.uk_student_user` remains intact, `R20261231` restores exact `V20261230` schema with zero drift, and re-applying `V20261231` matches forward snapshot with zero drift.

- [ ] **Step 2: Synchronize local MySQL `jiakao_yidiantong` to `V20261231` and run real MySQL Flyway integration suite**
  - Run `FlywayMySqlIntegrationTest` with `RUN_MYSQL_FLYWAY_TESTS=true` and `SPRING_DATASOURCE_PASSWORD` against real MySQL 8.
  - Expected: 100% PASS (zero schema drift).

- [ ] **Step 3: Execute full backend test suite, JAR packaging inspection, full frontend Vitest, and Vite production build**
  - Backend: `cd springboot; mvn -s ../.tools/maven-settings.xml test` && `mvn -s ../.tools/maven-settings.xml package -DskipTests` (verify JAR contains 22 `V*.sql` and 0 `R*.sql`, and `pom.xml` diff adds 0 dependencies).
  - Frontend: `cd vue; npm.cmd test` && `npm.cmd run build` (verify `vue/package.json` diff adds 0 dependencies).

- [ ] **Step 4: Author verification evidence and refresh handover entrypoints**
  - Write `docs/superpowers/evidence/2026-12-29-pkg2-storage-media-im-and-teaching-ops-verification.md` covering `AC-S2-01`–`AC-S2-12`, real commands & exit codes, Flyway drill output, and independent review closure.
  - Refresh `AGENTS.md` and `CODEBUDDY.md` pointing to `post-saas-pkg2` and next Package 3 (`feat/pkg3-packages-billing-and-alipay`, `V20261232`/`R20261232`).

- [ ] **Step 5: Commit**
  - Commit in Chinese: `docs(handover): 补齐V20261231真库Flyway零漂移测试、落盘包2验收证据并更新交接入口`
