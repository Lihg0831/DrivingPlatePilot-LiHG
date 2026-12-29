# 商用 SaaS 演进 · 包 1（安全准入、全站风控、生产网关修复与 CI 门禁）验收证据

| 项目 | 记录 |
|---|---|
| 验收日期 | 2026-12-29（设计规格定稿 2026-12-28，实现与真库全门禁验收 2026-12-29） |
| 总路线图 | `docs/superpowers/specs/2026-12-28-saas-commercial-evolution-roadmap.md` |
| 设计规格 | `docs/superpowers/specs/2026-12-28-pkg1-security-governance-gateway-ci-design.md` |
| 实施计划 | `docs/superpowers/plans/2026-12-28-pkg1-security-governance-gateway-ci.md` |
| 开发分支 | `feat/pkg1-security-governance-gateway-ci`（终审 `--no-ff` 合入 `main` 后打锚点标签 `post-saas-pkg1`） |
| 数据库迁移 | **1 份加性迁移**：`database/migrations/V20261230__saas_pkg1_security_audit_and_onboarding.sql` 与配对回滚 `R20261230__saas_pkg1_security_audit_and_onboarding.sql`（新建 `sys_school_invite_code`、`sys_refresh_token`、`sys_audit_log`、`biz_content_report` 4 张 `utf8mb4_unicode_ci` 表；为 `sys_school`、`sys_coach`、`sys_student`、`biz_enrollment`、`biz_review` 追加加性列与盲索引；Flyway 链扩展至 **21 份 `V*.sql`**，本地 `jiakao_yidiantong` 已同步至 `v20261230`） |
| 依赖变更 | `springboot/pom.xml` 严格仅新增 1 项 `org.springframework.boot:spring-boot-starter-mail`（Boot 3.5.16 BOM 托管；`@AuditLog` 基于类路径既有 `spring-aop` 编程式实现，零 AspectJ 依赖）；`vue/package.json` **零新增依赖**（0 diff） |
| **最终验收结论** | **PASS（`AC-S1-01`–`AC-S1-12` 全 12 项验收通过；后端全量 1853 tests 0F/0E/21 外部跳过；MySQL 8.0.46 隔离库 21 版本全链、本地零漂移与 `V20261230`/`R20261230` 正反向重放 12/12 PASS；打包 JAR 精确含 21 份 `V*.sql` 与 0 份 `R*.sql`；前端全量 120 文件 / 1362 tests 与 Vite 4889 模块生产构建全绿）** |

---

## 1. 验收标准逐项核对（`AC-S1-01`–`AC-S1-12`）

| AC 编号 | 交付内容与核验要点 | 关键文件与测试 | 结论 |
|---|---|---|---|
| **AC-S1-01** | `deploy/nginx.conf` 与 `deploy/host-nginx.conf` 统一覆盖 1 条 WebSocket（`location = /api/ws/chat`，`3600s`）与全部 5 条 SSE 路由（正则匹配 `/api/ai/chat/stream`、`/api/ai/agent-runs/{id}/events`、`/api/alerts/stream`、`/api/ai/exam-tutor(/public)?/stream`，禁用缓冲/缓存/gzip、`X-Accel-Buffering: no`、`300s`）；`deploy/nginx.conf` 补齐 gzip、`/assets/` `immutable` 缓存、`index.html` `no-cache` 与 4 项安全响应头；`SecurityConfig` 显式开启基础安全头；新增 `NotFound.vue` 挂入顶层通配路由末尾，严守 `MainLayout` 4 组菜单契约。 | `deploy/nginx.conf`、`deploy/host-nginx.conf`、`SecurityConfig.java`、`vue/src/views/NotFound.vue`、`vue/src/router/routes.js`、`NginxGatewayConfigContractTest`（3/3）、`NotFound.test.js`（8/8）、`routes.test.js`（8/8）、`MainLayout.test.js`（34/34） | **PASS** |
| **AC-S1-02** | `RegisterSchoolRequest` 强制校验 `licenseNo`（6–64 位，不再回退填名称）并支持可选 `email`；开启审核开关时自助注册落库 `sys_user.status=0`、`sys_school.status=0`、`audit_status=PENDING_REVIEW`，不发布 `schoolCreated` 建群且不入公开榜；`GET /api/schools?auditStatus=...` 与 `PUT /api/schools/{id}/audit` 支持 `PENDING_REVIEW → APPROVED/REJECTED` 及 `REJECTED → APPROVED` 人工复核并挂 `@AuditLog`；`AuthService.login` 先验 BCrypt 再区分审核中/驳回原因提示；前端 `RegisterSchool.vue` 与 `SchoolList.vue` 闭环落地。 | `AuthService.java`、`OnboardingAuditService.java`、`SchoolController.java`、`SchoolCommandService.java`、`RegisterSchoolRequest.java`、`RegisterSchool.vue`、`SchoolList.vue`、`OnboardingAuditAndInviteCodeTest`（7/7）、`AuthRegisterSecurityTest`（4/4）、`RegisterOnboarding.test.js`（3/3）、`SchoolList.test.js`（11/11） | **PASS** |
| **AC-S1-03** | `RegisterCoachRequest` 支持可选 `inviteCode`/`licenseNo`/`email`；无邀请码注册进入 `PENDING_REVIEW`（`status=0`）且绝不触发教练群同步；提供有效邀请码时经 `SELECT ... FOR UPDATE` 行锁 + 条件自增原子扣减次数，直接激活入群并驱逐 `SCHOOLS_PUBLIC_DETAIL` 缓存；过期/作废/超次/跨校邀请码被拒；落地邀请码 CRUD（`SchoolInviteCodeController`/`Service`）与教练审核接口（`GET /api/users?roleCode=COACH&auditStatus=...`、`PUT /api/users/coaches/{coachId}/audit`）；前端 `RegisterCoach.vue` 与 `UserList.vue`（待审筛选 + 邀请码抽屉）全绿。 | `SchoolInviteCodeController.java`、`SchoolInviteCodeService.java`、`SysSchoolInviteCodeMapper.java`、`OnboardingAuditService.java`、`UserController.java`、`RegisterCoach.vue`、`UserList.vue`、`OnboardingAuditAndInviteCodeTest`（7/7）、`UserList.test.js`（11/11） | **PASS** |
| **AC-S1-04** | 新增 `sys_refresh_token`（SHA-256 哈希 + `family_id`）与 `RefreshTokenService`；`POST /api/auth/logout` 递增 `sys_user.token_version`、吊销 Refresh Token 并触发 `ChatSessionEvictor` 即时踢线；`POST /api/auth/refresh` 执行单次轮换，`noRollbackFor = RefreshTokenReplayException` 确保重放检测吊销整条家族、`token_version++` 与踢线持久化不回滚；`changeMyPassword` 与 `updateStatus(0)` 同步吊销旧 Refresh Token；前端共享 `authSession.js` 单飞续签贯通 `request.js`、冷启动 `router/index.js` 与 `ai.js`/`alerts.js` SSE 客户端。 | `RefreshTokenService.java`、`AuthController.java`、`AuthService.java`、`UserProfileCommandService.java`、`UserCommandService.java`、`vue/src/api/authSession.js`、`request.js`、`router/index.js`、`ai.js`、`alerts.js`、`stores/user.js`、`AuthLifecycleAndProtectionTest`（5/5）、`authSession.test.js`（5/5）、`request.test.js`（17/17）、`user.test.js`（6/6）、`ai.test.js`（8/8）、`alerts.test.js`（2/2） | **PASS** |
| **AC-S1-05** | 新增零 AWT 字体依赖纯矢量 `SvgCaptchaService`（`GET /api/auth/captcha`）与 `SecurityStateStore`（Redis 可选 + 有界内存 TTL 回退，一次消费即销毁）；`LoginProtectionService` 严格按 `username` 连续失败 `>=3` 次返 `4011` (`CAPTCHA_REQUIRED`)、按 `(username, clientIp)` 联合键连续失败 `>=5` 次锁 15 分钟返 `423` (`ACCOUNT_LOCKED`，防跨 IP DoS 锁死管理员），保持 ADR-0002 `R.data == null` 契约，登录成功清零计数；`Login.vue` 收到 `4011`/`423` 自动展开刷新验证码或提示锁定且不误触登出跳转。 | `SvgCaptchaService.java`、`LoginProtectionService.java`、`SecurityStateStore.java`、`ResultCode.java`、`Login.vue`、`SvgCaptchaServiceTest`（2/2）、`SecurityStateStoreTest`（5/5）、`AuthLifecycleAndProtectionTest`（5/5）、`Login.test.js`（6/6） | **PASS** |
| **AC-S1-06** | 落地 `VerificationChannel` SPI、`SmtpEmailVerificationChannel`（真实 `JavaMailSender` + 中文 HTML 防钓鱼模板，支持 QQ 邮箱 SSL 465）、`DevLogVerificationChannel`（未配置 SMTP 时安全脱敏日志兜底，`app.mail.allow-dev-fallback=false` 可禁）与 `AliyunSmsVerificationChannel` 预留骨架；`PasswordResetService` 先按 IP 防爆破 → 校验并消费图形验证码（错返 `4011` 不耗邮箱冷却）→ 再扣 60 秒邮箱冷却与小时配额 → 发 6 位 5 分钟 TTL 哈希码（最多试错 5 次）；重置密码强制 `>=8` 位含字母数字，完成后递增 `token_version`、吊销全部 Refresh Token 并写 `@AuditLog`；`Login.vue` 集成「忘记密码？」完整流程。 | `VerificationChannel.java`、`VerificationChannelRouter.java`、`SmtpEmailVerificationChannel.java`、`DevLogVerificationChannel.java`、`AliyunSmsVerificationChannel.java`、`PasswordResetService.java`、`Login.vue`、`PasswordResetAndMailChannelTest`（3/3）、`Login.test.js`（6/6） | **PASS** |
| **AC-S1-07** | 新增 `PublicRateLimitGuard`、`RateLimitCounterStore`/`InMemoryRateLimitCounterStore` 与 `PublicRateLimitProperties`，复用 `ChatIdentityResolver.extractClientIp` 可信代理 IP 提取，覆盖 `/auth/login`、`/auth/register/*`、`/auth/captcha`、`/auth/password/reset-code`、`/auth/password/reset`、`/auth/refresh`、`/chat/guest/session`、`/chat/conversations/guest-inquiry`、`/feedback` 全部非 AI 公共入口，超限抛出明确中文 429 提示。 | `PublicRateLimitGuard.java`、`InMemoryRateLimitCounterStore.java`、`AuthController.java`、`ChatGuestController.java`、`ChatConversationController.java`、`PlatformFeedbackController.java`、`PublicRateLimitGuardTest`（3/3） | **PASS** |
| **AC-S1-08** | 新增 `PiiCryptoService`（AES-256-GCM + AAD `ENC:v1:<iv>:<cipher>` + HMAC-SHA256 盲索引 + 前 4 后 4 脱敏；密钥按 `app.security.pii-master-key → ai.agent.model.master-key` 回落，无密钥开发环境安全降级且 `pii-require-master-key=true` 启动 fail-fast）与 `PiiBackfillService` / `AdminSecurityController`（`POST /api/admin/security/backfill-pii` 单批上限 500 行幂等回填 + `@AuditLog`）；4 处身份证写入口（`EnrollmentController.create`、`StudentPortalService.enroll`、`UserProfileCommandService.updateMyProfile`、`UserCommandService.createStudent`）全部密文化并将旧列覆写为脱敏值；兼容读取历史明文行。 | `PiiCryptoService.java`、`PiiBackfillService.java`、`AdminSecurityController.java`、`EnrollmentController.java`、`StudentPortalService.java`、`UserProfileCommandService.java`、`UserCommandService.java`、`PiiCryptoServiceTest`（5/5）、`StudentPortalServiceTest`（3/3）、`UserProfileCommandServiceTest`（5/5） | **PASS** |
| **AC-S1-09** | 新增 `sys_audit_log`、`@AuditLog`、`AuditLogService`（独立 `REQUIRES_NEW` 事务 + `RoleAgentSensitiveDataPolicy.redactModelText` 脱敏 + 异常不反拖主流程）及基于既有 `spring-aop` 的 `AuditLogMethodInterceptor`/`AuditLogAdvisorConfig`（位于 `@Transactional` 外层）；全站 10 类敏感写入口（驾校审核、教练审核、邀请码创建/作废、用户启停、报考结果修改、题库改删/导入、Agent 模型配置、报表导出、密码重置、内容举报处置 + PII 回填）全覆盖；`GET /api/audit-logs` 强制 `SCHOOL` 仅查本校，`ADMIN` 查全平台；前端新增 `/app/audit-logs`（挂入 `平台与治理` 组末尾，`ShieldCheck` 图标）。 | `AuditLog.java`、`AuditLogService.java`、`AuditLogMethodInterceptor.java`、`AuditLogAdvisorConfig.java`、`AuditLogController.java`、`AuditAndModeration.vue`、`AuditLogAdvisorTest`（1/1）、`AuditLogControllerTest`（3/3）、`AuditAndModeration.test.js`（3/3） | **PASS** |
| **AC-S1-10** | 新增 `ContentModerationService` 拦截“包过费/代考/买卖驾照/内部关系免考/加微信私下转账/卖答案”及自定义扩展词与公开评价外露微信/手机号，接入评价/IM/平台反馈 3 条写路径；新增 `biz_content_report` 与 `ContentModerationReportService`/`ContentModerationController`（IM 举报防非成员 IDOR、`SCHOOL` 仅只读查看本校举报且禁止处置）；管理员处置 `REVIEW` 为 `RESOLVED_HIDDEN` 置 `biz_review.hidden=1`、驱逐 4 组公开缓存并 `afterCommit` 刷新口碑洞察；处置 `CHAT_MESSAGE` 置 `recalled=1`、清精华并 WS 广播 `MSG_RECALLED`；8 处 10 条评价展示/聚合/趋势/Agent 查询全口径过滤 `hidden = 0`（保留 `countByStudentUserId` 防重复刷评），`SysCoachMapper` 同步补 `AND u.status = 1`。 | `ContentModerationService.java`、`ContentModerationReportService.java`、`ContentModerationController.java`、`BizReviewMapper.java`、`SysSchoolMapper.java`、`SysCoachMapper.java`、`RoleAgentFactMapper.java`、`SchoolCoachQualityMapper.java`、`ReviewQueryService.java`、`ReviewTrendService.java`、`ReviewInsightService.java`、`ContentReportDialog.vue`、`AuditAndModeration.vue`、`ContentModerationAndReportTest`（7/7）、`ContentReportDialog.test.js`（1/1）、`AuditAndModeration.test.js`（3/3） | **PASS** |
| **AC-S1-11** | `V20261230` 与 `R20261230` 在真实 MySQL 8.0.46 隔离库完成 21 版本全链正向迁移、4 张新表 `utf8mb4_unicode_ci` 与 5 张表加性列/索引核验、`R20261230` 回滚零漂移及重放零漂移演练；本地开发库 `jiakao_yidiantong` 同步至 `v20261230` 且与全新空库 21 版本全链零模式漂移。 | `V20261230__saas_pkg1_security_audit_and_onboarding.sql`、`R20261230__saas_pkg1_security_audit_and_onboarding.sql`、`FlywayBaselineSchemaContractTest`（4/4）、`FlywayMySqlIntegrationTest`（8/8） | **PASS** |
| **AC-S1-12** | 新增 `.github/workflows/ci.yml` 三段门禁（`backend-test`、`frontend-test-build`、`migration-hygiene`）；本地全量后端单测、JAR 打包（21 `V*.sql` / 0 `R*.sql`）、全量前端 Vitest、Vite 生产构建、依赖边界与 10 份 `V202612*.sql` 成对 `R*.sql` 校验全绿，既有锁定契约 0 回归。 | `.github/workflows/ci.yml`、`NginxGatewayConfigContractTest`（3/3）、全量后端/前端门禁 | **PASS** |

---

## 2. 真实命令验证记录

| 验证项 | 命令与范围 | 退出码 | 实测结果 |
|---|---|---:|---|
| 后端全量单测 | `springboot/`：`mvn -s ../.tools/maven-settings.xml test` | `0` | **Tests run: 1853, Failures: 0, Errors: 0, Skipped: 21**（`01:07 min`；21 项跳过为受控 MySQL / 真实模型 Key 环境门禁；跨分支集成零失败） |
| 本地 MySQL 8.0.46 迁移同步 | 基于 `springboot/target/classes/db/migration`（21 份 `V*.sql`）增量迁移 `jiakao_yidiantong` | `0` | **`Successfully validated 22 migrations`，`Successfully applied 1 migration to schema jiakao_yidiantong, now at version v20261230 (00:00.585s)`，`FLYWAY_LOCAL_SUCCESS=true EXECUTED=1 TARGET=20261230`** |
| MySQL 8.0.46 21 版本隔离库与正反向演练 | `RUN_MYSQL_FLYWAY_TESTS=true` 下执行 `mvn -s ../.tools/maven-settings.xml test "-Dtest=FlywayBaselineSchemaContractTest,FlywayMySqlIntegrationTest"` | `0` | **Tests run: 12, Failures: 0, Errors: 0, Skipped: 0**（`34.384 s`；`FlywayBaselineSchemaContractTest` 4/4 + `FlywayMySqlIntegrationTest` 8/8：空库 21 版本全链与本地 `jiakao_yidiantong` 零漂移、`20261230` 基线+模拟 `V20261231`、`V20261225`/`20261227`/`20261228`/`20261229`/`20261230` 全系列正向→回滚零漂移→重放全绿、checksum/broken SQL fail-fast 全绿） |
| 后端 JAR 打包与迁移包核验 | `mvn -s ../.tools/maven-settings.xml package -DskipTests` + `jar tf springboot/target/jiakao-ydt-server-1.0.0.jar` | `0` | **BUILD SUCCESS（`6.168 s`）**；JAR 内精确包含 **21 份 `V*.sql`**（`V20260101` 至 `V20261230`）与 **0 份 `R*.sql`** |
| 前端全量单测 | `vue/`：`npx.cmd vitest run` | `0` | **Test Files 120 passed (120) \| Tests 1362 passed (1362)**（`91.69 s`，0 失败 / 0 跳过） |
| 前端生产构建 | `vue/`：`npm.cmd run build`（`vite build`） | `0` | **✓ 4889 modules transformed, built in 13.31s**（零错误） |
| 依赖边界与成对回滚核验 | `git diff main -- springboot/pom.xml vue/package.json` + 核对 `database/migrations/V202612*.sql` 配对 `R*.sql` | `0` | `springboot/pom.xml` 仅增 `spring-boot-starter-mail`（+4 行）；`vue/package.json` 0 diff；全部 **10/10** 份 `V202612*.sql` 均具配对 `R*.sql` |

---

## 3. 独立工程审校闭环摘要

Wave 2 三条并行开发线（`auth-onboarding`、`pii-audit-mod`、`frontend-pkg1`）在合入前均经独立审校角色（`verifier`）逐项核验（三分支零文件交叉：`OV_AB=0, OV_AC=0, OV_BC=0`），并闭环修复全部审校意见：

1. **[P1 修复 — `9d7cd9f`] `PasswordResetService.sendResetCode` 顺序加固**：调整为先 IP 维度图形验证码防爆破（`checkCaptchaByIp`）→ 校验并消费 SVG 图形码（错误即返 `4011`，不误扣邮箱 60 秒冷却）→ 通过后再执行 `checkPasswordResetCode` 扣减邮箱 60 秒冷却与小时 IP 配额，并补回归断言验证同邮箱先输错图形码后立即用正确图形码仍可发码、紧接二次请求触发 `429`。
2. **[P2 修复 — `9d7cd9f`] `AuthService.registerCoach` 缓存一致性**：使用有效驾校邀请码免审激活教练时同步驱逐 `RedisCacheConfig.SCHOOLS_PUBLIC_DETAIL` 缓存（待审路径保持不驱逐），补全回归断言。

---

## 4. QQ 邮箱 SMTP 真实发信本地配置指南摘要（`AC-S1-06`）

系统默认内置 `VerificationChannelRouter` 双通道机制：未配置邮箱账号/授权码时自动回落 `DevLogVerificationChannel`（在服务端日志输出脱敏邮箱与验证码，保障本地零成本开箱可跑与 CI 离线全绿）；需要开启真实 QQ 邮箱发信时仅需 3 步：

1. **开启 QQ 邮箱 SMTP 并获取 16 位授权码**：登录 QQ 邮箱网页版 →「设置」→「账号」→ 找到「POP3/IMAP/SMTP/Exchange/CardDAV/CalDAV 服务」→ 开启「POP3/SMTP 服务」→ 按提示验证并复制生成的 **16 位授权码**（切勿填写 QQ 登录密码）。
2. **在本地 `.env` 或 `.env.local.ps1` 注入环境变量**（**严禁将真实授权码提交至 Git 或写入日志**）：
   ```properties
   MAIL_HOST=smtp.qq.com
   MAIL_PORT=465
   MAIL_SSL_ENABLED=true
   MAIL_USERNAME=<你的QQ号>@qq.com
   MAIL_PASSWORD=<16位QQ邮箱授权码>
   MAIL_FROM=<你的QQ号>@qq.com
   # 开发环境保留 true 允许回落日志；生产环境可设为 false 强制要求 SMTP 就绪
   APP_MAIL_ALLOW_DEV_FALLBACK=true
   # 如需开启身份证真实 AES-256-GCM 密文存储（可选，未设时自动回落 AI_AGENT_CONFIG_MASTER_KEY）
   APP_PII_MASTER_KEY=<32字节Base64主密钥>
   ```
3. **验证链路**：在前端登录页点击「忘记密码？」→ 输入账号、该账号已绑定邮箱及 SVG 图形验证码 → 点击获取验证码，QQ 邮箱即可收到 `SmtpEmailVerificationChannel` 发出的中文 HTML 安全验证码邮件（5 分钟有效、防钓鱼提示），重置成功后旧会话与全部 Refresh Token 立即失效。

---

## 5. 下一阶段衔接指向

商用 SaaS 演进包 1 合并至 `main` 并打锚点 `post-saas-pkg1` 后，下一阶段按总路线图 [2026-12-28-saas-commercial-evolution-roadmap.md](../specs/2026-12-28-saas-commercial-evolution-roadmap.md) 启动 **包 2｜统一对象存储、富媒体 IM 与核心教务闭环**（规划分支 `feat/pkg2-storage-media-im-and-teaching-ops`、锚点 `post-saas-pkg2`、迁移 `V20261231`/`R20261231`）：交付 `ObjectStorageService`（MinIO/本地/S3-OSS）+ 证件/头像/题库图/IM 图片与语音消息、162 号令 3 年有效期/5 次上限/可配学时、预约区间防重叠、教练周排班请假与教练车资产台账、换教练/退学流转及分阶段评价与申诉。
