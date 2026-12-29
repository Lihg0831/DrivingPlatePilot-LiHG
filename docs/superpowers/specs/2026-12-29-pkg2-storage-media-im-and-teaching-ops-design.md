# 商用 SaaS 演进 · 包 2 详细设计：统一对象存储、富媒体 IM 与核心教务闭环

- **日期**：2026-12-29
- **所属总路线图**：[2026-12-28-saas-commercial-evolution-roadmap.md](2026-12-28-saas-commercial-evolution-roadmap.md)
- **前置基准**：`main`（`post-saas-pkg1`，Flyway 21 版本 `V20261230`，后端 1,853 tests / 前端 120 文件 1,362 tests）
- **规划实现分支**：`feat/pkg2-storage-media-im-and-teaching-ops`（合入后锚点标签 `post-saas-pkg2`）
- **规划数据库迁移**：`V20261231__saas_pkg2_storage_media_im_and_teaching_ops.sql` + `R20261231__saas_pkg2_storage_media_im_and_teaching_ops.sql`
- **新增依赖**：后端 `springboot/pom.xml` **0 新增依赖**（S3 协议适配采用纯 JDK 17 `java.net.http.HttpClient` + `javax.crypto.Mac` 标准 AWS SigV4 实现，彻底规避重型 AWS/MinIO SDK 引发的 OkHttp/Guava/Netty 冲突）；前端 `vue/package.json` **0 新增依赖**（全部媒体上传、灯箱预览与 `MediaRecorder`/`<audio>` 语音录播均采用浏览器原生能力）。
- **状态**：架构设计与实施计划完稿，待独立 Builder Check 审校

---

## 1. 目标、范围与非目标

### 1.1 目标（Why & What）
包 2 在包 1 安全准入与风控审计基座之上，补齐真实驾校日常运营与多角色实时沟通的四大核心业务闭环：
1. **统一对象存储 SPI 与全站富媒体管道**：交付 `ObjectStorageService` SPI（本地安全磁盘默认兜底 + 纯 JDK 17 标准 AWS SigV4 S3 适配器，零重型依赖兼容 MinIO / 阿里云 OSS / 腾讯云 COS），落地 Magic Byte 魔数校验、防路径穿越、公私分权短时 HMAC 签名访问端点，贯通个人头像、入驻营业执照/教练证附件、题库配图、考场线路图，以及 **IM 图片与语音消息** 闭环。
2. **公安部 162 号令完整闭环**：补齐学习驾驶证明 3 年有效期（科目一通过自动签发、单调守卫与人工校准）、科目二/三 5 次约考上限阻断与第 4 次预警、驾校可配置最低实操学时与软/硬阻断开关，以及 `AlertScheduledMonitor` 90/30 天到期定时防重预警。
3. **预约时段区间防重叠、教练排班请假与教练车资产台账**：将 `biz_appointment` 从「单时间点判重」升级为 SQL 级半开区间 `[start, end)` `FOR UPDATE` 防重叠（同时覆盖教练、学员、车辆三维度并兼容历史 `NULL` 结束时间行），建立教练周排班模板、请假审批与冲突提醒、空闲时段推荐（联动首页 AI Copilot `APPOINTMENT_PREFILL`）以及教练车台账与年检/保险到期预警。
4. **学员换教练/退学流转与分阶段评价/驾校回复/申诉治理**：落地「学员申请 → 驾校审批 → IM 群组与私聊自动同步归档」闭环；在**严禁删除 `biz_review.uk_student_user`** 的前提下，以独立加性表 `biz_stage_review` + `biz_review_appeal` + `biz_review` 加性回复列实现分阶段评价、驾校单次合规回复与管理员申诉裁决闭环。

### 1.2 非目标与不可破坏红线
- **非目标**：在线班型套餐、学费订单与支付宝退费结算推迟至包 3（包 2 退学流转仅处理学籍、预约、报考与 IM 关系，预留清晰扩展点供包 3 挂接退费账单）。
- **不可破坏红线**：
  1. **严禁 `DROP INDEX biz_review.uk_student_user`** 或修改任何历史迁移文件；
  2. **侧边栏严守 4 组连续顺序** `['概览与智能', '教学与招生', '考试与题库', '平台与治理']`（新增 `/app/teaching-ops`「排班与车队」挂入 `教学与招生` 末尾、`/app/trainings` 之后、`/app/venues` 之前）；
  3. **严禁 JWT 进 URL**：私密图片/语音/证件通过 15 分钟短时 HMAC-SHA256 签名 URL 代理访问，且在消息撤回或内容屏蔽后即时失效；
  4. **零破坏既有构造器与单测**：所有修改的既有后端 Service 与 Controller（`AppointmentCommandService` 5 参、`ExamReadinessService` 4/5 参、`ExamRegistrationCommandService` 3 参、`HomeChatActionCardDeriver` 8 参、`ChatMessageService` 12/13/14 参、`StudentPortalService` 7 参、`AuthService` 7/13 参、`SchoolController` 3 参、`UserController` 3 参、`AppointmentController` 5 参、`ExamRegistrationController` 5/6 参、`UserDisplayService` 4 参、`SecurityConfig` 2 参）均保留原构造器重载或采用 `@Autowired(required = false)` / `ObjectProvider` 注入新依赖；前端新增 API 独立沉淀至 `@/api/storage.js`、`@/api/teachingOps.js`、`@/api/reviewOps.js`，绝不向已被 6 份存量 Vitest 测试静态 `vi.mock` 锁死的 `@/api/biz` / `@/api/chat` / `@/api/auth` 追加新导出；
  5. **复用包 1 安全体系**：文件删除、审核/审批流转、车辆启停删除、驾校回复评价、评价申诉与裁决全部标注 `@AuditLog`；分阶段评价与驾校回复强制经过 `ContentModerationService`；上传接口接入 `PublicRateLimitGuard` 限流。

---

## 2. 数据库加性迁移设计（`V20261231` / `R20261231`）

所有新建表严格统一 `ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci`，全部变更 Additive-Only，历史行 `NULL` 语义完全向后兼容。

### 2.1 新建 7 张业务表
| 表名 | 用途 | 核心字段与索引 |
| --- | --- | --- |
| `sys_media_file` | 统一对象存储元数据与权限绑定表 | `id`, `object_key(varchar 255, UK)`, `storage_provider(LOCAL/S3)`, `bucket`, `biz_scope(AVATAR/QUALIFICATION_DOC/APPEAL_EVIDENCE/QUESTION_IMAGE/VENUE_MAP/CHAT_MEDIA)`, `visibility(PUBLIC/PRIVATE)`, `original_filename`, `mime_type`, `size_bytes`, `sha256(char 64)`, `duration_sec`, `width`, `height`, `uploader_user_id`, `uploader_guest_session_id`, `school_id`, `owner_ref_type`, `owner_ref_id`, `bind_status(PENDING_BIND/BOUND/DELETED)`, `expires_at`, `deleted(tinyint default 0)`, `deleted_at`, `deleted_by`, `create_time`；索引 `uk_media_object_key`, `idx_media_scope_ref`, `idx_media_uploader`, `idx_media_bind_expire` |
| `biz_coach_schedule` | 教练周排班模板 | `id`, `school_id`, `coach_id`, `day_of_week(tinyint 1..7)`, `start_time(time)`, `end_time(time)`, `slot_minutes(int default 120)`, `enabled(tinyint default 1)`, `create_time`, `update_time`；索引 `uk_coach_dow_start(coach_id, day_of_week, start_time)`, `idx_schedule_school_coach` |
| `biz_coach_leave` | 教练请假与调休屏蔽 | `id`, `school_id`, `coach_id`, `leave_start(datetime)`, `leave_end(datetime)`, `reason(varchar 255)`, `status(PENDING/APPROVED/REJECTED/CANCELLED)`, `reviewer_user_id`, `review_remark`, `reviewed_at`, `create_time`, `update_time`；索引 `idx_leave_coach_range`, `idx_leave_school_status` |
| `biz_vehicle` | 教练车资产台账 | `id`, `school_id`, `plate_no(varchar 24)`, `model_name(varchar 64)`, `transmission_type(C1/C2)`, `coach_id(默认绑定教练)`, `status(AVAILABLE/MAINTENANCE/RETIRED)`, `inspection_expire_date(date)`, `insurance_expire_date(date)`, `remark`, `create_time`, `update_time`；索引 `uk_school_plate(school_id, plate_no)`, `idx_vehicle_school_status`, `idx_vehicle_coach`, `idx_vehicle_expire` |
| `biz_student_transfer_request` | 学员换教练/退学流转申请 | `id`, `school_id`, `student_id`, `student_user_id`, `request_type(CHANGE_COACH/WITHDRAW)`, `from_coach_id`, `to_coach_id`, `reason(varchar 512)`, `status(PENDING/APPROVED/REJECTED/CANCELLED)`, `handler_user_id`, `handle_remark`, `handled_at`, `create_time`, `update_time`；索引 `idx_transfer_school_status`, `idx_transfer_student` |
| `biz_stage_review` | 学员分阶段评价（保护 `biz_review.uk_student_user`） | `id`, `student_user_id`, `school_id`, `coach_id`, `stage_code(SUBJECT2/SUBJECT3/GRADUATION)`, `school_stars(tinyint)`, `coach_stars(tinyint)`, `content(varchar 500)`, `hidden(tinyint default 0)`, `school_reply(varchar 500)`, `school_reply_by`, `school_reply_at`, `create_time`；索引 `uk_stage_review_student_stage(student_user_id, stage_code)`, `idx_stage_review_school`, `idx_stage_review_coach` |
| `biz_review_appeal` | 驾校评价申诉与管理员裁决表 | `id`, `review_type(FINAL_REVIEW/STAGE_REVIEW)`, `review_id`, `school_id`, `appellant_user_id`, `reason(varchar 512)`, `evidence_file_id`, `status(PENDING/UPHELD_HIDDEN/REJECTED)`, `handler_user_id`, `handle_remark`, `handled_at`, `create_time`, `update_time`；索引 `idx_appeal_status_time`, `idx_appeal_school`, `idx_appeal_target` |

### 2.2 既有 5 张表加性追加列与索引
1. **`sys_school`**：
   - `license_attachment_file_id bigint NULL DEFAULT NULL COMMENT '营业执照/办学许可证附件ID'`（实体字段标注 `@JsonIgnore`，防止 `GET /schools/public/list` 序列化泄露内部文件 ID；仅在管理员审核分页接口动态水合短时签名 `licenseAttachmentUrl`）
   - `min_hours_subject2 decimal(4,1) NULL DEFAULT NULL COMMENT '科目二最低实操学时门槛（NULL沿用平台默认）'`
   - `min_hours_subject3 decimal(4,1) NULL DEFAULT NULL COMMENT '科目三最低实操学时门槛（NULL沿用平台默认）'`
   - `strict_hours_enforcement tinyint NOT NULL DEFAULT 0 COMMENT '162号令学时未达标策略：0提示WARN 1硬阻断BLOCK'`
2. **`sys_coach`**：
   - `license_attachment_file_id bigint NULL DEFAULT NULL COMMENT '教练证附件ID'`（实体字段标注 `@JsonIgnore`）
3. **`sys_student`**：
   - `learning_permit_issue_date date NULL DEFAULT NULL COMMENT '162号令学习驾驶证明签发日（科目一通过日）'`
   - `learning_permit_expire_date date NULL DEFAULT NULL COMMENT '162号令学习驾驶证明3年有效期截止日'`
   - `withdraw_status varchar(24) NULL DEFAULT NULL COMMENT '学籍退学状态：NULL正常 / WITHDRAWN已退学'`
   - `withdrawn_at datetime NULL DEFAULT NULL COMMENT '退学批准时间'`
   - 新增索引：`idx_student_permit_expire (learning_permit_expire_date)`
4. **`biz_appointment`**：
   - `duration_minutes int NOT NULL DEFAULT 120 COMMENT '预约时长（分钟，默认120）'`
   - `appointment_end_time datetime NULL DEFAULT NULL COMMENT '预约结束时间（历史NULL按appointment_time+duration_minutes折算）'`
   - `vehicle_id bigint NULL DEFAULT NULL COMMENT '分配教练车ID（biz_vehicle.id）'`
   - 新增索引：`idx_appt_coach_range (coach_id, status, appointment_time, appointment_end_time)`、`idx_appt_student_range (student_id, status, appointment_time, appointment_end_time)`、`idx_appt_vehicle_range (vehicle_id, status, appointment_time, appointment_end_time)`
5. **`biz_review`**（严禁改动 `uk_student_user`）：
   - `school_reply varchar(500) NULL DEFAULT NULL COMMENT '驾校官方回复（每条评价限回复一次）'`
   - `school_reply_by bigint NULL DEFAULT NULL COMMENT '驾校回复人userId'`
   - `school_reply_at datetime NULL DEFAULT NULL COMMENT '驾校回复时间'`

### 2.3 回滚脚本 `R20261231`
严格按逆序执行 7 条 `DROP TABLE IF EXISTS` 及 5 张表的加性回滚（同一张表上严格先 `DROP INDEX` 再 `DROP COLUMN`），在隔离 MySQL 8 库验证回滚至 `V20261230` 与重放 `V20261231` 均零模式漂移。

---

## 3. 模块一：统一对象存储 SPI、全站上传与 IM 图片/语音闭环

### 3.1 `ObjectStorageService` SPI 与零重型依赖双适配器（`com.jiakao.ydt.storage`）
1. **SPI 契约 `ObjectStorageService`**：
   - `String providerName()`（返回 `"LOCAL"` 或 `"S3"`）
   - `void putObject(String objectKey, byte[] data, String contentType)`
   - `StoredObjectData getObject(String objectKey)`（返回 `byte[] content, String contentType, long contentLength`；不存在返回 `null`）
   - `void deleteObject(String objectKey)`
   - `boolean exists(String objectKey)`
2. **默认兜底实现 `LocalDiskObjectStorageService`**（`app.storage.provider=local`，根目录 `app.storage.local-root=./data/uploads`）：
   - **路径穿越硬防护**：强制校验 `objectKey` 仅匹配 `^[a-z0-9][a-z0-9/_-]{1,180}\.[a-z0-9]{2,8}$` 且不含 `..`、`\`、控制字符；`Path target = root.resolve(objectKey).normalize();` 后强制断言 `target.startsWith(root)`；写入采用同目录临时文件 + 原子替换。
3. **纯 JDK 17 S3 协议实现 `S3CompatibleObjectStorageService`**（`app.storage.provider=s3`）：
   - 基于 JDK 17 标准库 `java.net.http.HttpClient` 与自研 `AwsSigV4Signer`（`AWS4-HMAC-SHA256`、`x-amz-date`、`x-amz-content-sha256`、`Authorization` 规范签名），**零新增第三方 SDK**，原生支持 MinIO（默认 `path-style-access=true`）、阿里云 OSS 与腾讯云 COS（可切换 `path-style-access=false`）。
   - 启动/切换校验：当 `provider=s3` 时，要求 `endpoint`（仅允许 `http://` 或 `https://`，并在生产可选校验允许域名防 SSRF）、`bucket`、`accessKey`、`secretKey` 均非空；支持 5 秒连接超时与 30 秒读写超时。

### 3.2 Magic Byte 魔数校验、分作用域限额与短时签名访问
1. **`MediaFileValidator`（绝不轻信客户端 `Content-Type` 或扩展名）**：
   - 通过文件头魔数强制识别真实类型，**严禁上传 SVG / HTML / JS / ZIP / 可执行文件**（彻底阻断 Stored XSS）：
     - 图片白名单：`image/jpeg`（`FF D8 FF`）、`image/png`（`89 50 4E 47 0D 0A 1A 0A`）、`image/webp`（`RIFF....WEBP`）、`image/gif`（`GIF87a`/`GIF89a`，仅限 `CHAT_MEDIA`/`QUESTION_IMAGE`）；
     - 语音白名单：`audio/webm`（EBML `1A 45 DF A3`）、`audio/ogg`（`OggS`）、`audio/mp4`（offset 4 `ftyp`）、`audio/mpeg`（`ID3` 或 `FF FB/F3/F2`）、`audio/wav`（`RIFF....WAVE`）。
   - 分作用域限额与权限矩阵：

| `bizScope` | 默认可见性 | 允许角色 | 允许媒体类 | 单文件上限 | 备注 |
| --- | --- | --- | --- | --- | --- |
| `AVATAR` | `PUBLIC` | 任意已登录用户 | 图片（JPG/PNG/WEBP） | 2 MB | 写入 `sys_user.avatar` |
| `QUALIFICATION_DOC` | `PRIVATE` | `SCHOOL`/`COACH`/`ADMIN`（入驻前走专用 `/upload/onboarding` 并返回一次性 HMAC `bindToken`） | 图片（JPG/PNG/WEBP） | 5 MB | 营业执照/教练证，凭 `fileId + bindToken` 原子绑定，仅本人/所属驾校/管理员可刷签名 URL 预览 |
| `APPEAL_EVIDENCE` | `PRIVATE` | `SCHOOL`/`ADMIN` | 图片（JPG/PNG/WEBP） | 5 MB | 评价申诉佐证图（落 `school_id`、`PENDING_BIND`，提交申诉时强校 `school_id` 归属并原子绑定 `REVIEW_APPEAL`） |
| `QUESTION_IMAGE` | `PUBLIC` | `ADMIN` | 图片（JPG/PNG/WEBP/GIF） | 5 MB | 写入 `biz_question.image_url` |
| `VENUE_MAP` | `PUBLIC` | `ADMIN` | 图片（JPG/PNG/WEBP） | 5 MB | 写入 `biz_exam_route.map_image_url` |
| `CHAT_MEDIA` | `PRIVATE` | 登录用户（图+音）/ 游客（仅图） | 图片 ≤ 5 MB（游客 ≤ 3 MB）；语音 ≤ 3 MB 且 `durationSec ∈ [1, 60]` | 5 MB / 3 MB | 严禁游客发语音；撤回或风控屏蔽后即时失效 |

2. **`MediaUrlSigner`（零 JWT 进 URL，15 分钟短时 HMAC-SHA256 签名）**：
   - `PUBLIC` 文件统一访问地址：`/api/files/public/{fileId}`（`Cache-Control: public, max-age=86400`、`X-Content-Type-Options: nosniff`、`Content-Disposition: inline`）。
   - `PRIVATE` 文件统一访问地址：`/api/files/private/{fileId}?exp={epochSec}&sig={base64UrlHmac}`（IM 媒体额外绑定 `&msgId={messageId}` 纳入 HMAC 签名，默认 `app.storage.signed-url-ttl-seconds: 900`，密钥取 `app.storage.url-signing-secret` 回退 `jwt.secret`，恒定时间 `MessageDigest.isEqual` 验签）。
   - **即时撤销与 `<audio>` 拖拽支持**：`GET /api/files/private/{fileId}` 除验签和过期外，必须实时校验 `sys_media_file.deleted == 0`，且当 `biz_scope == "CHAT_MEDIA"` 时：若带签名绑定的 `msgId` 则核查该条 `biz_chat_message.recalled == 0`（精准隔离原消息与转发消息的独立撤回），否则核查 `owner_ref_id` 对应消息未撤回（消息一旦撤回或被管理员风控屏蔽，已有签名 URL 立即返回 `404`）；响应统一附带 `Cache-Control: private, no-store`、`X-Content-Type-Options: nosniff` 与 HTTP `Range` / `206 Partial Content` 支持（确保浏览器 `<audio>` 进度拖拽正常）。

3. **统一上传与文件管理接口（`FileStorageController` `/files`）**：
   - `POST /api/files/upload`（`multipart/form-data`，字段 `file`、`scope`、可选 `durationSec`；SecurityConfig 放行以便支持 `X-Guest-Token`，控制器内由 `ChatIdentityResolver` 强校验 JWT 或有效游客会话，拒绝匿名无令牌请求；接入 `PublicRateLimitGuard.checkFileUpload` 默认每分钟 20 次 / 游客每 10 分钟 5 次）。
   - `POST /api/files/upload/onboarding`（`permitAll`，仅允许 `QUALIFICATION_DOC` 图片 ≤ 5 MB，`PublicRateLimitGuard.checkOnboardingUpload` 限流同 IP 每 10 分钟 10 次；落库 `bind_status = PENDING_BIND`、`expires_at = now + 2h`，同步返回一次性 HMAC 签发的 `bindToken`（绑定 `fileId + objectKey + "QUALIFICATION_DOC" + expiresAt`），杜绝恶意注册者枚举自增 `fileId` 劫持他人证件；注册提交时必须成对校验 `licenseAttachmentFileId + licenseAttachmentBindToken` 并原子 CAS 更新 `PENDING_BIND -> BOUND`）。
   - `GET /api/files/public/{fileId}`、`GET /api/files/private/{fileId}`：流式输出字节（支持 `Range`）。
   - `GET /api/files/{fileId}/signed-url`（`@PreAuthorize("isAuthenticated()")`）：刷新单条私密文件签名 URL（强检归属/管理员/同校/会话成员权限；`APPEAL_EVIDENCE` 仅允许 `ADMIN` 或同校 `SCHOOL` 刷新）。
   - `DELETE /api/files/{fileId}`（`@PreAuthorize("isAuthenticated()")`，`@AuditLog(module="STORAGE", action="FILE_DELETE")`）：`ADMIN` 可删除违规文件；非管理员**仅允许删除本人上传的 `PENDING_BIND` 临时文件或 `AVATAR` 头像**，明确禁止删除已 `BOUND` 的 `CHAT_MEDIA` / `QUALIFICATION_DOC` / `APPEAL_EVIDENCE`（返回 `403: "已关联业务记录的附件不支持直接删除"`，防绕过 IM 10 分钟撤回窗口及销毁审计/申诉证据）。
   - **Multipart 限额与 ADR-0002 兜底**：`application.yml` 显式配置 `spring.servlet.multipart.max-file-size: 12MB`、`max-request-size: 15MB`；`GlobalExceptionHandler` 新增 `@ExceptionHandler({MaxUploadSizeExceededException.class, MultipartException.class})` 返回 HTTP 200 + `R.fail(400, "上传文件大小超出限制或格式错误")`。

### 3.3 全站媒体入口与 IM `IMAGE` / `AUDIO` 闭环
1. **入驻证件 / 头像 / 题库图 / 考场线路图**：
   - `RegisterSchoolRequest` / `RegisterCoachRequest` 加性增加可选 `licenseAttachmentFileId`（`Long`）与 `licenseAttachmentBindToken`（`String`）；`AuthService` 注册时经 `bindPendingQualification(fileId, bindToken, ...)` 恒定时间验签并原子 CAS 绑定到 `sys_school.license_attachment_file_id` / `sys_coach.license_attachment_file_id`；`SchoolController.page` 与 `UserController.page` 为有权审核方（`ADMIN` / 同校 `SCHOOL`）动态水合 15 分钟签名 `licenseAttachmentUrl`。
   - `UserProfileDialog.vue` 头像栏增加上传按钮（调用 `@/api/storage.js`，保留原 URL 输入框）；`QuestionList.vue` 增删改弹窗增加题目配图上传与预览；`RegisterSchool.vue` / `RegisterCoach.vue` 在密码输入框**之后**增加可选资质照片上传组件（保持既有测试 `inputs[0..7]` 索引完全不变，且未上传时请求体不带 `licenseAttachmentFileId`/`licenseAttachmentBindToken`）。
2. **IM 图片与语音消息**：
   - `ChatConstants` 新增 `MSG_IMAGE = "IMAGE"`、`MSG_AUDIO = "AUDIO"`（`biz_chat_message.msg_type` 已是 `varchar(32)`，无需扩列）。
   - `ChatMessageService.sendMessage`：
     - **严禁信任客户端传入的外链 URL，且严格保障 `clientMsgId` 幂等重试安全**：只接受 `payload.fileId`，在 `messageMapper.insert(entity)` **之前**执行只读前置校验（强验未删除、`biz_scope == CHAT_MEDIA`、上传者与当前 `ChatIdentity` 一致、MIME 与消息类型匹配且游客禁发 `AUDIO`；若文件已 `BOUND`，先按 `(convId, clientMsgId)` 查既有消息，存在则幂等直返，不存在则拒绝跨消息复用 `fileId`）；
     - 落库 `payload_json` 仅存不可变元数据（`{ fileId, mimeType, sizeBytes, durationSec }`），不将短时签名写死在 DB；`content` 存 `"[图片]"` 或 `"[语音 " + durationSec + "\"]"`，天然兼容引用快照、搜索与 `ChatAiCopilotService`；**仅在 `messageMapper.insert(entity)` 成功后**再以原子 CAS 将 `sys_media_file` 由 `PENDING_BIND -> BOUND` 并写入 `owner_ref_type = "CHAT_MESSAGE"`、`owner_ref_id = entity.getId()`；
     - `toMessageVOs` 读取非撤回 `IMAGE`/`AUDIO` 时实时注入新鲜 15 分钟签名 `url`；撤回后 `payload` 已置空且代理端点即时拒访。
   - **转发策略（`ChatForwardPolicy`）**：允许登录用户转发 `IMAGE`（经 `insertForwardedCard` 复用已校验 `fileId` 元数据，不被上传者归属校验误杀），**显式禁止转发 `AUDIO`**（返回 `403: "语音消息暂不支持转发"`）。
   - **前端零依赖交互**：`ChatComposer.vue` 新增图片上传与原生 `MediaRecorder` 语音录制（最长 60 秒、实时计时、自动优先 `audio/webm;codecs=opus` → `audio/ogg` → `audio/mp4`，不支持或无麦克风权限时优雅降级为选择本地音频文件上传）；`ChatMessageStream.vue` 渲染图片缩略图 + `<Teleport to="body">` 灯箱大图预览，以及语音气泡 + 原生 `<audio controls preload="none">` 播放条。

### 3.4 基础设施配置（Compose + Nginx）
- `deploy/docker-compose.yml`：新增可选 `minio` 服务（`profiles: ["storage"]`，默认启动不占内存，通过 `docker compose --profile storage up -d` 一键拉起，端口 `127.0.0.1:9000` / `9001`，持久化卷 `minio-data`）；`backend` 挂载持久化卷 `uploads-data:/app/data/uploads` 并透传 `APP_STORAGE_*` 环境变量。
- `deploy/nginx.conf` 与 `deploy/host-nginx.conf`：在保留 1 WS + 5 SSE 与全部安全头前提下，新增 `location /api/files/`（`proxy_request_buffering off;`、`proxy_read_timeout 120s;`、`deploy/nginx.conf` 同步保留 4 条安全响应头防覆盖丢失）。

---

## 4. 模块二：公安部 162 号令完整闭环

### 4.1 核心规则与配置开关（`app.exam.*`）
- `app.exam.decree162-enforcement-enabled: ${APP_EXAM_DECREE162_ENFORCEMENT_ENABLED:true}`（回退开关，设为 `false` 时报考提交仅做既有基础校验）；
- `app.exam.permit-validity-years: 3`、`app.exam.max-practical-attempts: 5`、`app.exam.permit-warn-days: 90`、`app.exam.permit-urgent-days: 30`；
- `app.exam.default-min-hours-subject2: 16.0`、`app.exam.default-min-hours-subject3: 24.0`。

### 4.2 学习驾驶证明 3 年有效期 & 5 次上限 & 可配置学时门槛
1. **科目一通过自动签发（`ExamRegistrationCommandService.advanceLearningStageIfNeeded`）**：
   - 仅在 `SUBJECT1` 录入 `PASSED` 且 **`currentStage < targetStage`**（严守 `ExamRegistrationCommandServiceTest` 单调不回退契约）且 `student.learningPermitIssueDate == null` 时，自动写入 `learningPermitIssueDate = COALESCE(examDate, today)`、`learningPermitExpireDate = issueDate.plusYears(3)`。
   - 新增人工校准端点 `PUT /api/exam-registrations/students/{studentId}/learning-permit`（`SCHOOL` 仅限本校 / `ADMIN` 全平台，`@AuditLog(module="EXAM", action="LEARNING_PERMIT_UPDATE")`），用于线下转入学员补录证明日期。
2. **考前资格自检扩展（`ExamReadinessService`）**：
   - 保留 4 参 `@Autowired` 兼容及 5 参 `(..., Clock)` 构造器，通过 `ObjectProvider<SysSchoolMapper>` + `ObjectProvider<ExamPolicyProperties>` 注入新依赖；
   - `ExamReadinessDto` 保留既有 12 字段构造器并加性新增：`learningPermitExpireDate`、`permitDaysRemaining`、`subjectAttemptsUsed`、`subjectAttemptsLimit`、`requiredHours`、`completedHours`、`strictHoursEnforced`；
   - `checks` 由 4 项扩展为 **6 项**：
     1. `ENROLLMENT_AND_STAGE`（既有，额外检测 `WITHDRAWN` 状态 → `BLOCK`）；
     2. `PERMIT_VALIDITY`（新增，162 号令学习驾驶证明 3 年有效期）：科目一免校验 `PASS`；已签发且已过期 → `BLOCK`；剩余 `<= 90` 天 → `WARN`；有效或历史未补录 → `PASS`；
     3. `FIVE_ATTEMPT_LIMIT`（新增，162 号令 5 次约考上限）：理论科目（`SUBJECT1`/`SUBJECT4`）→ `PASS`；实操科目（`SUBJECT2`/`SUBJECT3`）统计 `FAILED` 次数，`>= 5` → `BLOCK`，`== 4` → `WARN`（末次机会预警），`<= 3` → `PASS`；
     4. `RETEST_COOLDOWN`（既有 10 日挂科冷却）；
     5. `ACTIVE_REGISTRATION`（既有同科目进行中报考去重）；
     6. `PREPARATION_EVIDENCE`（升级）：实操科目优先读取 `sys_school.min_hours_subject2/3`（空则取平台默认 16.0 / 24.0）；达标 → `PASS`，未达标时按 `sys_school.strict_hours_enforcement` 决定返回 `WARN`（默认 `0`，兼容既有 `ADVISORY` 契约）或 `BLOCK`（`1`，严格学时阻断）。
3. **报考提交服务端硬守卫（`ExamRegistrationCommandService.create`）**：
   - 当 `decree162EnforcementEnabled == true` 时，提交报考前服务端二次校验：退学禁报、3 年有效期到期阻断、科二/三 5 次上限阻断、驾校开启 `strictHoursEnforcement == 1` 时学时不足阻断，彻底杜绝绕过前端自检直接调接口提交。
4. **驾校学时策略配置接口（`SchoolExamPolicyController`）**：
   - `GET /api/schools/my/exam-policy`、`PUT /api/schools/my/exam-policy`（`SCHOOL` 本校 / `ADMIN` 传 `schoolId`，`@AuditLog(module="SCHOOL", action="EXAM_POLICY_UPDATE")`）。
5. **定时预警巡检（`AlertScheduledMonitor`）**：
   - 在 `runScheduledScan()`（受 `AlertProperties.scheduledScanEnabled` 保护，Java 默认 `false` 不污染单测）中挂接：
     - `scanLearningPermitExpirations()`：扫描在训未结业（`learning_stage < 5` 且 `withdraw_status IS NULL`）且 `learning_permit_expire_date <= today + 90d` 学员，按档位（已过期 / 30 天内 `HIGH` / 90 天内 `MEDIUM`）通过 `AlertNotificationService.emitSystemAlert` 推送学员与绑定教练，使用 `dedupKey = "PERMIT_EXPIRE:S{id}:{tier}"` 防重；
     - `scanVehicleExpirations()`：扫描 `AVAILABLE`/`MAINTENANCE` 车辆中 30 天内年检或保险到期记录，推送驾校端提醒（`actionPath = "/app/teaching-ops"`，`dedupKey = "VEHICLE_EXPIRE:V{id}:{kind}:{date}"`）。

---

## 5. 模块三：预约区间防重叠、教练周排班请假与教练车资产台账

### 5.1 预约时段区间防重叠与并发锁（`AppointmentCommandService`）
1. **入参向后兼容（`AppointmentController.ApptBody`）**：
   - 原有 `coachId`、`subjectType`、`appointmentTime`、`remark` 全部保持不变；加性新增可空 `durationMinutes`（白名单 `{60, 90, 120, 180}`，缺省默认 `120`）与可空 `vehicleId`。
2. **SQL 级区间防重叠 + 防幻读锁**：
   - 校验学员未退学、目标教练同校且启用；
   - 先对教练记录加行锁（`sysCoachMapper.selectByIdForUpdate(coachId)`，串行化同一教练并发预约避免无存量行时的幻读双约）；
   - 再在 `appointmentMapper.selectList(...)` 上执行 SQL 半开区间重叠条件 + `FOR UPDATE`：
     - `status IN ('BOOKED', 'CHECKED_IN')`
     - `appointment_time < endTime`
     - `COALESCE(appointment_end_time, DATE_ADD(appointment_time, INTERVAL COALESCE(duration_minutes, 120) MINUTE)) > startTime`
     - `(coach_id = coachId OR student_id = studentId OR (vehicleId != null AND vehicle_id = vehicleId))`
   - 任意冲突即抛出 `BusinessException(400, "预约时间冲突，请选择其他时间")`（既兼容 `AppointmentCommandServiceTest` 既有 mock，又实现精准毫秒/分钟级区间重叠防护）。
3. **完课自动培训时长对齐**：
   - `updateStatus(COMPLETED)` 自动生成 `BizTraining` 时，将 `durationHours` 按 `durationMinutes / 60.0`（保留 1 位小数，默认 120 分钟 = `2.0` 学时）写入，确保预约时长与 162 号令实操学时账本 100% 对齐。

### 5.2 教练周排班、请假调休与空闲时段推荐
1. **周排班模板（`CoachScheduleService` / `TeachingOpsController`）**：
   - `GET /api/teaching-ops/schedules?coachId=`（`COACH` 本人、`SCHOOL` 本校、`STUDENT` 本校活跃教练、`ADMIN` 全平台）；
   - `PUT /api/teaching-ops/schedules`（`COACH` 本人、`SCHOOL` 本校、`ADMIN` 全平台，`@AuditLog(module="TEACHING", action="COACH_SCHEDULE_UPDATE")`）：校验 `dayOfWeek ∈ 1..7`、`startTime < endTime`、同星期无区间重叠、`slotMinutes ∈ {60, 90, 120, 180}`。
   - **平滑兼容策略**：若某教练尚未配置任何启用排班行，预约校验默认放行（不阻断存量教练）；一旦配置至少 1 条启用排班，则强校验预约 `[start, end)` 落在对应星期排班窗口内。
2. **教练请假调休**：
   - `POST /api/teaching-ops/leaves`（`COACH` 提交 `PENDING`，`SCHOOL` 代建可直接 `APPROVED`，单次最长 30 天）；
   - `GET /api/teaching-ops/leaves?status=&coachId=`；
   - `PUT /api/teaching-ops/leaves/{id}/review`（`SCHOOL` 本校 / `ADMIN`，`@AuditLog(module="TEACHING", action="COACH_LEAVE_REVIEW")`）：审批 `APPROVE` 时自动统计重叠的 `BOOKED`/`CHECKED_IN` 预约数量返回 `affectedAppointmentCount`，并向受影响学员发送站内改约提醒；
   - `PUT /api/teaching-ops/leaves/{id}/cancel`（`COACH` 撤销本人未开始请假）；
   - `AppointmentCommandService.create` 强拦截与已批准请假 `[leaveStart, leaveEnd)` 重叠的新预约。
3. **空闲时段接口与 AI Copilot 联动**：
   - `GET /api/appointments/available-slots?coachId=&date=YYYY-MM-DD&durationMinutes=120`（登录学员/教练/驾校）：综合周排班（未配置则默认 08:00–20:00）、已批准请假、教练与当前学员已有活跃预约，输出每个可选时段及不可约原因（`已约满`/`教练请假`/`非排班时段`）。
   - `HomeChatActionCardDeriver`（保留 8 参构造器，可选注入 `CoachScheduleService`）：`APPOINTMENT_PREFILL` 推荐的 3 个候选空闲时段同步避开教练已批请假与区间重叠预约。

### 5.3 教练车资产台账（`VehicleService` / `TeachingOpsController`）
- `GET /api/teaching-ops/vehicles?status=&transmissionType=&keyword=`（`SCHOOL`/`COACH`/`STUDENT` 仅限本校，其中 `STUDENT` 仅返 `AVAILABLE` 车辆供约车选车；`ADMIN` 全平台）；
- `POST /api/teaching-ops/vehicles`（`SCHOOL`/`ADMIN`，`@AuditLog(module="VEHICLE", action="VEHICLE_CREATE")`）：校验 `(schoolId, plateNo)` 唯一、`transmissionType ∈ {C1, C2}`、默认教练归属同校；
- `PUT /api/teaching-ops/vehicles/{id}`（`SCHOOL` 本校 / `ADMIN`，`@AuditLog(module="VEHICLE", action="VEHICLE_UPDATE")`）；
- `PUT /api/teaching-ops/vehicles/{id}/status`（`SCHOOL` 本校 / `ADMIN`，`@AuditLog(module="VEHICLE", action="VEHICLE_STATUS_CHANGE")`）；
- `DELETE /api/teaching-ops/vehicles/{id}`（`SCHOOL` 本校 / `ADMIN`，`@AuditLog(module="VEHICLE", action="VEHICLE_DELETE")`）：若存在 `BOOKED`/`CHECKED_IN` 预约则拒绝删除；
- 预约联动：显式指定 `vehicleId` 时强校同校、`AVAILABLE` 及无时间重叠；未指定时自动尝试匹配该教练绑定的可用且无冲突默认教练车（无空闲则留空不阻塞约车）；`UserDisplayService.fillAppointmentParties` 填充非库字段 `vehiclePlateNo`。

### 5.4 前端页面归位（严守 4 组菜单）
- 新增 `/app/teaching-ops`（「排班与车队」，图标 `CalendarRange`，角色 `['ADMIN', 'SCHOOL', 'COACH']`，挂入 `教学与招生` 连续区末尾、`trainings` 之后、`venues` 之前；同步注册 `MainLayout.vue` `KEEP_ALIVE_VIEWS` 与 `ICON_COMPONENTS`）。
- `AppointmentList.vue` 预约弹窗增加可选时长选择器、空闲时段快选条与可用教练车下拉（调用独立模块 `@/api/teachingOps.js`，保持 `form` 既有 4 字段结构与 `WsStatusBadge` 数量零破坏）。

---

## 6. 模块四：学员换教练/退学流转、分阶段评价与驾校回复/申诉

### 6.1 学员换教练与退学审批闭环（`StudentTransferService` & `StudentTransferController`）
- **接口**：
  - `POST /api/student-transfers`（`STUDENT`）：提交 `CHANGE_COACH`（须传同校启用 `toCoachId != currentCoachId`）或 `WITHDRAW`（限 `learningStage < 5`）；禁止重复提交 `PENDING` 申请；提交后向所属驾校发站内提醒。
  - `GET /api/student-transfers?status=&requestType=&current=1&size=10`（`STUDENT` 本人、`SCHOOL` 本校、`COACH` 涉及本人转入/转出只读、`ADMIN` 全平台）。
  - `PUT /api/student-transfers/{id}/cancel`（`STUDENT` 本人撤销 `PENDING` 申请）。
  - `PUT /api/student-transfers/{id}/handle`（`SCHOOL` 本校 / `ADMIN`，`@AuditLog(module="STUDENT_OPS", action="STUDENT_TRANSFER_HANDLE")`）：行锁防重复审批，支持 `APPROVE` / `REJECT`。
- **审批通过副作用与 IM 自动同步（事务提交后 `REQUIRES_NEW`）**：
  - 在 `ChatRelationshipEvent` 新增 `STUDENT_COACH_CHANGED` 与 `STUDENT_WITHDRAWN` 事件类型，在 `ChatGroupSyncService` 新增 `@Transactional(propagation = Propagation.REQUIRES_NEW)` 方法 `onStudentCoachChanged(...)` 与 `onStudentWithdrawn(...)`（严格满足 `ChatCodeReviewRegressionTest` 注解契约）：
  - **换教练通过**：更新 `sys_student.coach_id = toCoachId` → 触发 `onStudentCoachChanged`：旧教练练车群置 `READ_ONLY_LEFT` 并记录 `leftAtMsgId` 写系统提示；若与旧教练无进行中预约则冻结旧 1v1 私聊为 `READ_ONLY`；加入新教练练车群并刷新 `joinedAtMsgId` 水位线；向学员与新旧教练发站内通知。
  - **退学通过**：
    1. 自动取消该学员所有 `BOOKED`/`CHECKED_IN` 练车预约并关闭所有 `SUBMITTED` 考场报考；
    2. 通过 `LambdaUpdateWrapper` 显式将 `sys_student.school_id = NULL`、`coach_id = NULL`、`withdraw_status = 'WITHDRAWN'`、`withdrawn_at = now` 及 `sys_user.school_id = NULL`（解决 MyBatis-Plus `updateById` 默认忽略 `null` 的经典坑！）；若该学员日后重新报名，`StudentPortalService.enroll` 在保留原有 `studentMapper.updateById(st)` 的同时，当原 `withdrawStatus != null` 时追加 `LambdaUpdateWrapper` 显式置 `withdraw_status = NULL, withdrawn_at = NULL`；
    3. 触发 `onStudentWithdrawn`：退出原教练练车群（`READ_ONLY_LEFT` + `leftAtMsgId`）并冻结该学员与原驾校/原教练的所有活跃 `DIRECT` 会话为 `READ_ONLY` + 系统提示；向学员与原教练发站内通知。
- **前端入口**：学员端在 `StudentDriving.vue` 新增「换教练 / 退学申请」弹窗与记录查看；驾校/管理员端在 `EnrollmentList.vue`（`教学与招生` 组）新增顶部双 Tab（「招生线索」/「换教练与退学审批」，切 Tab 时懒加载 `@/api/reviewOps.js`，勿在 `onMounted` 发起额外请求以保护 `EnrollmentList.test.js`），免增多余侧栏项。

### 6.2 分阶段评价、驾校回复与申诉治理（`ReviewOpsService` & `ReviewOpsController`）
1. **分阶段评价（`biz_stage_review`，零改动 `biz_review.uk_student_user`）**：
   - `POST /api/reviews/stage`（`STUDENT`）：支持 `stageCode ∈ {SUBJECT2, SUBJECT3, GRADUATION}`（分别要求 `learningStage >= 2 / 3 / 5`），每学员每阶段限评 1 次（唯一键 `uk_stage_review_student_stage`），正文强制经过 `ContentModerationService.assertAllowed(ModerationScene.REVIEW, content)`。
   - `GET /api/reviews/stage/mine`（`STUDENT`）：返回本人已提交阶段评价及各阶段可评状态。
   - `GET /api/reviews/public/stages?schoolId=&coachId=&stageCode=&limit=20`（`permitAll`）：返回公开未屏蔽（`hidden = 0`）阶段评价（脱敏昵称 + 驾校回复）。
2. **驾校官方回复（支持总评 `biz_review` 与阶段评 `biz_stage_review`）**：
   - `POST /api/reviews/{reviewId}/reply`、`POST /api/reviews/stage/{stageReviewId}/reply`（`SCHOOL` 仅限本校未屏蔽评价，`@AuditLog(module="REVIEW", action="SCHOOL_REVIEW_REPLY")`）：
     - 每条评价限回复 1 次（防反复篡改），长度 2–500 字，强制经 `ContentModerationService.assertAllowed(ModerationScene.REVIEW, reply)` 过滤违规引流与辱骂；
     - 驱逐 `REVIEWS_PUBLIC_RECENT` 缓存；`ReviewPublicVO` 与 `ReviewQueryService.recentPublic` 加性透出 `schoolReply`、`schoolReplyAt`，`SchoolDiscoverySection.vue` 纯展示渲染驾校官方回复（不增加 API 导入，不破坏既有走马灯 CSS 选择器）。
   - `GET /api/reviews/school/manage?reviewType=FINAL_REVIEW|STAGE_REVIEW&current=1&size=10`（`SCHOOL` 本校 / `ADMIN` 全平台）：供驾校在 `Dashboard.vue` 管理回复与申诉。
3. **评价申诉与管理员裁决（`biz_review_appeal`）**：
   - **治理铁律**：严禁驾校端自行隐藏评价，只能提交申诉由平台 `ADMIN` 裁决！
   - `POST /api/reviews/appeals`（`SCHOOL` 本校，`@AuditLog(module="REVIEW", action="REVIEW_APPEAL_CREATE")`）：入参 `{ reviewType, reviewId, reason(10..512), evidenceFileId(可选) }`，防重复 `PENDING` 申诉；若传 `evidenceFileId`，强校 `sys_media_file.biz_scope == "APPEAL_EVIDENCE"` 且 `school_id == operator.schoolId`（防跨校 IDOR）并原子 CAS 绑定 `REVIEW_APPEAL`；
   - `GET /api/reviews/appeals?status=&current=1&size=10`（`ADMIN` 全量，`SCHOOL` 仅本校）；
   - `PUT /api/reviews/appeals/{id}/handle`（`ADMIN`，`@AuditLog(module="MODERATION", action="REVIEW_APPEAL_HANDLE")`）：裁决 `UPHELD_HIDDEN`（成立并屏蔽目标评价，同步驱逐公开榜单/详情/评价缓存并在事务提交后异步调用 `reviewInsightService.refreshAfterModeration`）或 `REJECTED`（驳回维持展示），通知申诉驾校；
   - `AuditAndModeration.vue`（`/app/audit-logs`，已在 `平台与治理` 组）新增第 3 Tab「评价申诉复核」（切 Tab 懒加载 `@/api/reviewOps.js`，不破坏 `AuditAndModeration.test.js`；`ADMIN` 可裁决并预览签名佐证图，`SCHOOL` 仅只读追踪进度、不渲染任何裁决按钮）。

---

## 7. 关键设计决策摘要

1. **零重型依赖对象存储**：采用纯 JDK 17 `HttpClient` 实现 AWS SigV4，避免 MinIO/AWS SDK 与 Spring Boot 3.5 / Spring AI / Milvus 的 OkHttp/Netty/Guava 依赖地狱，同时默认本地磁盘零配置即跑通单测与开发态。
2. **短时 HMAC 签名 URL 代理访问私密媒体**：彻底杜绝 JWT 进 URL，同时完美兼容浏览器原生 `<img>` 与 `<audio>`（含 `Range` 拖拽），且消息撤回/风控屏蔽后签名 URL 毫秒级失效。
3. **严守 `biz_review.uk_student_user` 不可破坏**：分阶段评价独立建表 `biz_stage_review`，既实现科目二/三/结业全周期口碑沉淀，又对包 1 全口径 `hidden=0` 聚合查询、缓存与 `R20261231` 回滚实现零风险隔离。
4. **预约重叠 SQL 下推 + 教练行锁**：既彻底堵死并发幻读双约与历史 `NULL` 结束时间遗漏，又天然兼容存量 Mockito 单元测试。
5. **前端新 API 独立分模块**：新增 `storage.js`、`teachingOps.js`、`reviewOps.js`，避免触发 6 份既有 Vitest 测试的静态 `vi.mock` 缺导出雪崩。

---

## 8. 包 2 验收标准（AC 清单：`AC-S2-01`–`AC-S2-12`）

| 编号 | 验收维度 | 通过条件 |
| --- | --- | --- |
| `AC-S2-01` | 对象存储 SPI 与安全边界 | `ObjectStorageService` 交付本地安全磁盘（防 `../` 路径穿越、原子写）与纯 JDK 17 SigV4 S3/MinIO 适配器（0 新增 Maven 依赖）；Magic Byte 魔数校验拒绝 SVG/伪造后缀；短时 HMAC 签名 URL 支持私密校验与 `<audio>` `Range` 播放；`deploy/docker-compose.yml` 增 `storage` Profile MinIO、`deploy/nginx.conf` 与 `deploy/host-nginx.conf` 增 `/api/files/` 且不破坏既有 1 WS + 5 SSE 契约 |
| `AC-S2-02` | 全站图片上传管道 | 支持个人头像、入驻营业执照/教练证（含匿名限流 `PENDING_BIND` 绑定与审核签发签名预览）、题库配图与考场线路图上传；超限文件由 `GlobalExceptionHandler` 返回 HTTP 200 + `R.fail(400)`；删除文件标注 `@AuditLog` 且强校归属 |
| `AC-S2-03` | IM 图片与语音闭环 | 支持发送 `IMAGE`（服务端 `fileId` 归属与 MIME 校验、前端灯箱大图预览）与 `AUDIO`（登录用户原生 `MediaRecorder` 录播/文件降级上传、60 秒上限、`Range` 播放）；撤回或风控屏蔽后私密签名 URL 即时失效；转发允许 `IMAGE`、拒绝 `AUDIO`；游客仅限发图片（≤ 3 MB）且独立限流 |
| `AC-S2-04` | 162 号令有效期与 5 次上限 | 科目一通过自动签发 3 年学习驾驶证明（单调守卫不降级/不覆写高阶段）并支持驾校/管理员校准；考前自检（6 项）与提交报考服务端双层校验 3 年过期阻断、科二/三 5 次上限阻断与第 4 次预警 |
| `AC-S2-05` | 162 号令学时门槛与定时预警 | 驾校可配置科二/科三最低学时与软/硬阻断开关（默认 `WARN` 兼容既有契约，开启硬阻断则 `BLOCK`）；`AlertScheduledMonitor` 扫描 90/30 天证明到期与 30 天车辆年检/保险到期，防重推送站内预警 |
| `AC-S2-06` | 预约区间防重叠与时长对齐 | 预约支持 `durationMinutes`（60/90/120/180，默认 120）与 `appointmentEndTime`，SQL 级半开区间 `FOR UPDATE` + 教练行锁阻断教练/学员/车辆三维度任意部分重叠（兼容历史 `NULL` 结束时间行）；完课自动培训学时与预约时长精准对齐 |
| `AC-S2-07` | 教练周排班、请假与 Copilot 联动 | 教练/驾校可维护周排班与请假审批，已配置排班外与已批请假区间阻断预约，请假审批提示并通知受影响学员；空闲时段接口与首页 AI Copilot `APPOINTMENT_PREFILL` 避开请假与区间冲突 |
| `AC-S2-08` | 教练车台账与预约联动 | 驾校/管理员可管理本校教练车（唯一车牌、启停/维修/退役、绑定默认教练、有未完预约禁删、全程 `@AuditLog`）；预约可选车或自动匹配默认可用车并防同车时间重叠；`/app/teaching-ops` 挂入 `教学与招生` 连续区保持 4 组菜单契约 |
| `AC-S2-09` | 换教练/退学流转与 IM 自动同步 | 学员可发起换教练/退学申请、驾校审批留痕 `@AuditLog`；换教练切换新教练群并归档旧群/冻结无约车旧私聊；退学取消活跃预约、关闭待审报考、显式置空归属并离群冻结原校/原教练会话，IM 监听器全用 `REQUIRES_NEW` |
| `AC-S2-10` | 分阶段评价与驾校回复 | `biz_review.uk_student_user` 零改动；学员按阶段在 `biz_stage_review` 提交科二/科三/结业评价；驾校仅可对本校未屏蔽评价回复 1 次且经 `ContentModerationService` 审核，公开页实时展示回复且不破坏 `SchoolDiscoverySection` 纯展示与走马灯选择器 |
| `AC-S2-11` | 评价申诉与治理闭环 | 驾校仅可带佐证图提起评价申诉、严禁自删差评；平台管理员在 `/app/audit-logs`「评价申诉复核」Tab 裁决 `UPHELD_HIDDEN`/`REJECTED`，成立后屏蔽目标评价、驱逐缓存并刷新口碑洞察，全程 `@AuditLog` |
| `AC-S2-12` | 迁移零漂移与全量回归 | `V20261231`/`R20261231` 在真实 MySQL 8 隔离库通过 22 版本全链与正反向回滚重放零漂移验证；后端 0 新增依赖、前端 0 新增依赖；全量后端测试、JAR 打包（22 `V*.sql`/0 `R*.sql`）、前端 Vitest 与 Vite 构建全绿 |
