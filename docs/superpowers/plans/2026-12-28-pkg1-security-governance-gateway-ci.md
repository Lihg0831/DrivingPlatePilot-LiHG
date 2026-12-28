# 商用 SaaS 演进 · 包 1（安全准入、全站风控、生产网关修复与 CI 门禁）实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 完成商用 SaaS 演进包 1 全部五项能力交付——生产 Nginx 网关（1 WS + 5 SSE + gzip/缓存/安全头）与前端 404 路由、驾校/教练入驻审核与邀请码机制、主动登出/Refresh Token 轮换/SVG 图形验证码/防爆破/QQ 邮箱 SMTP 找回密码/公共限流、身份证 AES-256-GCM 密文落库/`sys_audit_log` 编程式审计/内容安全与举报闭环，以及 GitHub Actions CI 自动门禁。

**Architecture:** 先由 Wave 1 冻结加性迁移（`V20261230`/`R20261230`）、实体/Mapper 与三大共享安全底座（`SecurityStateStore`、`PublicRateLimitGuard`、基于类路径已有 `spring-aop` 编程式 `DefaultPointcutAdvisor` 的 `@AuditLog` 基础设施）并落地生产网关/404/CI；随后 Wave 2 按严格文件所有权并行推进「认证与邮件重置」「入驻审核与邀请码」「PII 加密、审计接入与内容风控」三条业务线及对应前端视图；最终在真库 MySQL 8 隔离环境完成 21 版本全链正反向零漂移验证与全量回归。

**Tech Stack:** Java 17, Spring Boot 3.5.16, Spring Security, Spring AOP (`DefaultPointcutAdvisor` + `MethodInterceptor`, 无 AspectJ), `spring-boot-starter-mail` (Boot BOM), MyBatis-Plus 3.5.6, Flyway 11.7.2, MySQL 8, Optional Redis (`StringRedisTemplate`), Vue 3, Vite, Pinia, Vue Router, Element Plus, Vitest, GitHub Actions, Nginx.

**Spec:** [2026-12-28-pkg1-security-governance-gateway-ci-design.md](../specs/2026-12-28-pkg1-security-governance-gateway-ci-design.md)（总路线图：[2026-12-28-saas-commercial-evolution-roadmap.md](../specs/2026-12-28-saas-commercial-evolution-roadmap.md)）

---

## Global Constraints

- **依赖红线**：后端 `springboot/pom.xml` 严格**仅新增** 1 项 `org.springframework.boot:spring-boot-starter-mail`（Boot 3.5.16 BOM 托管，不引入 `spring-boot-starter-aop` / AspectJ）；前端 `vue/package.json` **0 新增依赖**。
- **零成本启动**：本地无 `MAIL_USERNAME`/`MAIL_PASSWORD`、无 `APP_PII_MASTER_KEY`、无 Redis 均可平滑启动并跑通全部单测（邮件自动回落 `DevLogVerificationChannel`，`management.health.mail.enabled=false` 避免离线环境 `/actuator/health` 超时或 DOWN）。
- **ADR-0002 信封与状态码**：除 Actuator、SSE、二进制导出外，全部业务接口维持 HTTP 200 + `R<T>`；错误响应保持 `data == null`，新增 `CAPTCHA_REQUIRED(4011, "请输入图形验证码")` 与 `ACCOUNT_LOCKED(423, "登录失败次数过多，请稍后再试")` 且不触发 401 登出跳转。
- **数据库迁移 Additive-Only**：仅追加 `database/migrations/V20261230__saas_pkg1_security_audit_and_onboarding.sql` 与配对回滚 `R20261230__saas_pkg1_security_audit_and_onboarding.sql`；所有新表统一 `ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci`；不改写历史 `V*.sql` 与 `database/jiakao_yidiantong.sql`。
- **菜单与既有锁定契约不变**：`vue/src/router/routes.js` 的 `appChildRoutes` 严守 4 组连续顺序 `['概览与智能', '教学与招生', '考试与题库', '平台与治理']` 且每项带 `meta.icon`；`/app/audit-logs` 只能挂入 `平台与治理` 连续区（`roles: ['ADMIN', 'SCHOOL']`），`NotFound` 只能挂在顶层 `routes` 数组末尾；`HomeChatToolCatalog`（13 工具）、`BizAiMessage` 锁定字段、`golden/v1/`、`agent-graphs.yml` 零改动；`RedisCacheBehaviorTest` 反射校验的 `AuthService.registerSchool(RegisterSchoolRequest)` 与 `StudentPortalService.submitReview(Long, StudentReviewRequest)` 签名与 `@Caching` 驱逐集合不得破坏。
- **PII 与机密零泄露**：身份证号统一沿用 `AuthService.maskIdCard` 前 4 后 4 脱敏规则（如 `1101**********123X`）；`idCardCipher` / `idCardHash` / `tokenHash` 标注 `@JsonIgnore` 禁止进入接口 JSON；审计摘要与错误信息统一经 `RoleAgentSensitiveDataPolicy.redactModelText` 脱敏；禁止在 Git、日志、响应中泄露真实密钥、邮箱授权码或明文身份证。
- **测试纪律**：先写失败测试（RED）再实现（GREEN），严禁删测试换绿；对于明确断言旧不安全行为的存量测试（`AuthRegisterSecurityTest`、`UserProfileCommandServiceTest`、`StudentPortalServiceTest`），同步更新为断言新安全契约并保留既有构造器兼容重载。
- **本机命令约定**：后端 Maven 在 `springboot/` 下执行 `mvn -s ../.tools/maven-settings.xml ...`（勿写入脚本/CI）；前端 Vitest 在 Windows PowerShell 中使用 `npx.cmd vitest` / `npm.cmd run build`。

---

## Review Focus

1. **Axios 请求拦截器同步契约与并发 401 单飞刷新风暴**：既有 `vue/src/api/request.test.js` 同步调用请求拦截器读取 `config.headers`，且页面并发发多个请求同时 401 若各自刷新会触发后端 Refresh Token 重放检测误踢全家族。**期望**：有效令牌同步返回 `config`，仅「Access Token 过期且存在 `ydt_refresh_token`」分支走 `authSession.ensureFreshAccessToken()` 单飞 Promise；`4011`/`423` 不触发 `handleUnauthorized`；无 `ydt_refresh_token` 时保持既有立即清令牌行为。*（落点：Task 7）*
2. **待审核教练暴露于公开榜单与未审越权进教练群**：`SysCoachMapper.selectCoachPublicRankings` 与 `selectCoachesBySchool` 仅过滤 `sch.status = 1` 而未过滤 `u.status = 1`，会导致 `PENDING_REVIEW` 教练泄漏到首页榜单和学员报名选教练页；路径 B 无邀请码注册若误发 `ChatRelationshipEvent.coachCreated` 会使未审用户直接进群。**期望**：两处 SQL 同步增加 `AND u.status = 1`；无邀请码注册不发群同步事件，仅审核通过或有效邀请码激活时发布。*（落点：Task 4）*
3. **跨 IP 恶意爆破管理员 DoS 与登录用户名枚举**：若按单一 `username` 锁账号，公网攻击者可永久锁死 `admin`；若在验密前区分 `status == 0` 的 `PENDING_REVIEW`/`REJECTED` 会暴露账号存在性与审批状态。**期望**：`AuthService.login` 严格先校验 BCrypt 密码（错则统一 `401: "用户名或密码错误"`），验密通过后再返回待审/驳回原因；连续失败 3 次按 `username` 强制 SVG 验证码（`4011`），5 次严格按 `(username, clientIp)` 锁 15 分钟（`423`）。*（落点：Task 5、Task 6）*
4. **高并发邀请码超发与编程式 `@AuditLog` 切面静默失效/事务吞回滚**：无 AspectJ 时 `InfrastructureAdvisorAutoProxyCreator` 会静默忽略非 `ROLE_INFRASTRUCTURE` 的 `Advisor` Bean；若 `@AuditLog` 位于 `@Transactional` 内层，业务回滚会连带回滚 `FAILED` 审计行；并发注册同邀请码若先查后改会超发 `max_uses`。**期望**：`AuditLogAdvisorConfig` 与 `DefaultPointcutAdvisor` 标注 `@Role(BeanDefinition.ROLE_INFRASTRUCTURE)` 且 `order = Ordered.LOWEST_PRECEDENCE - 100`，落库 `REQUIRES_NEW` 且异常吞并；邀请码消费使用 `SELECT ... FOR UPDATE` + 条件 `UPDATE used_count = used_count + 1 WHERE used_count < max_uses`。*（落点：Task 2、Task 4）*
5. **历史明文身份证兼容、无主密钥启动与改密旧 Refresh Token 劫持**：历史 `sys_student`/`biz_enrollment` 行的 `id_card_masked` 为 `NULL` 且旧列是明文，空更新不可覆盖旧值；未配置 `APP_PII_MASTER_KEY` 时本地开发环境须平滑降级只落脱敏值；`changeMyPassword` 若只递增 `token_version` 而不吊销旧 Refresh Token，已窃取 Refresh Token 仍可换取新 Access Token。**期望**：读路径实时脱敏兜底，空更新保留原值，无主密钥仅记警告（`pii-require-master-key=true` 时启动 fail-fast），`changeMyPassword` 事务内吊销全部旧 Refresh Token 并返回新 `(token, refreshToken)`。*（落点：Task 5、Task 8）*
6. **评价屏蔽全口径遗漏与防违规删评重刷矛盾**：管理员处置举报屏蔽违规评价（`biz_review.hidden = 1`）后，公开评价、驾校/教练榜单、评价趋势、口碑洞察与角色 Agent 统计必须全部剔除该记录；但 `BizReviewMapper.countByStudentUserId` 严禁过滤 `hidden`，防止学员因违规被藏后重新提交刷评。**期望**：8 处 10 条展示/统计查询全量加 `hidden = 0`（`RoleAgentFactMapper.selectSchoolCoachReviews` 置于 `LEFT JOIN ... ON` 中避免丢无评价教练），`countByStudentUserId` 保持原样。*（落点：Task 9）*

---

## File Structure

### Wave 1A：生产网关、404 与 CI（`gateway-ci`，AC-S1-01 / AC-S1-12）
- Modify: `deploy/nginx.conf`, `deploy/host-nginx.conf`, `vue/src/router/routes.js`
- Create: `.github/workflows/ci.yml`, `vue/src/views/NotFound.vue`, `vue/src/views/NotFound.test.js`, `vue/src/router/routes.test.js`, `springboot/src/test/java/com/jiakao/ydt/config/NginxGatewayConfigContractTest.java`

### Wave 1B：共享底座与迁移（`plan-foundation`，AC-S1-07 / AC-S1-09 / AC-S1-11）
- Create:
  - `database/migrations/V20261230__saas_pkg1_security_audit_and_onboarding.sql`
  - `database/migrations/R20261230__saas_pkg1_security_audit_and_onboarding.sql`
  - `springboot/src/main/java/com/jiakao/ydt/entity/SysSchoolInviteCode.java`
  - `springboot/src/main/java/com/jiakao/ydt/entity/SysRefreshToken.java`
  - `springboot/src/main/java/com/jiakao/ydt/entity/SysAuditLog.java`
  - `springboot/src/main/java/com/jiakao/ydt/entity/BizContentReport.java`
  - `springboot/src/main/java/com/jiakao/ydt/mapper/SysSchoolInviteCodeMapper.java`
  - `springboot/src/main/java/com/jiakao/ydt/mapper/SysRefreshTokenMapper.java`
  - `springboot/src/main/java/com/jiakao/ydt/mapper/SysAuditLogMapper.java`
  - `springboot/src/main/java/com/jiakao/ydt/mapper/BizContentReportMapper.java`
  - `springboot/src/main/java/com/jiakao/ydt/security/state/SecurityStateStore.java`
  - `springboot/src/main/java/com/jiakao/ydt/security/ratelimit/RateLimitCounterStore.java`
  - `springboot/src/main/java/com/jiakao/ydt/security/ratelimit/InMemoryRateLimitCounterStore.java`
  - `springboot/src/main/java/com/jiakao/ydt/security/ratelimit/PublicRateLimitProperties.java`
  - `springboot/src/main/java/com/jiakao/ydt/security/ratelimit/PublicRateLimitGuard.java`
  - `springboot/src/main/java/com/jiakao/ydt/security/audit/AuditLog.java`
  - `springboot/src/main/java/com/jiakao/ydt/security/audit/AuditLogService.java`
  - `springboot/src/main/java/com/jiakao/ydt/security/audit/AuditLogMethodInterceptor.java`
  - `springboot/src/main/java/com/jiakao/ydt/security/audit/AuditLogAdvisorConfig.java`
  - `springboot/src/test/java/com/jiakao/ydt/security/state/SecurityStateStoreTest.java`
  - `springboot/src/test/java/com/jiakao/ydt/security/ratelimit/PublicRateLimitGuardTest.java`
  - `springboot/src/test/java/com/jiakao/ydt/security/audit/AuditLogAdvisorTest.java`
- Modify:
  - `springboot/pom.xml`, `springboot/src/main/java/com/jiakao/ydt/common/ResultCode.java`, `springboot/src/main/resources/application.yml`, `.env.example`
  - `springboot/src/main/java/com/jiakao/ydt/entity/SysSchool.java`, `SysCoach.java`, `SysStudent.java`, `BizEnrollment.java`, `BizReview.java`

### Wave 2A：驾校/教练入驻审核与邀请码（AC-S1-02 / AC-S1-03）
- Create:
  - `springboot/src/main/java/com/jiakao/ydt/dto/RegisterResultVO.java`
  - `springboot/src/main/java/com/jiakao/ydt/dto/OnboardingAuditRequest.java`
  - `springboot/src/main/java/com/jiakao/ydt/dto/CreateInviteCodeRequest.java`
  - `springboot/src/main/java/com/jiakao/ydt/service/SchoolInviteCodeService.java`
  - `springboot/src/main/java/com/jiakao/ydt/service/OnboardingAuditService.java`
  - `springboot/src/main/java/com/jiakao/ydt/controller/SchoolInviteCodeController.java`
  - `springboot/src/test/java/com/jiakao/ydt/service/OnboardingAuditAndInviteCodeTest.java`
- Modify:
  - `RegisterSchoolRequest.java`, `RegisterCoachRequest.java`, `RegisterStudentRequest.java`, `UserListVO.java`
  - `SchoolController.java`, `SchoolCommandService.java`, `UserController.java`, `SysCoachMapper.java`
  - `vue/src/api/school.js`, `vue/src/api/user.js`, `vue/src/views/RegisterSchool.vue`, `vue/src/views/RegisterCoach.vue`, `vue/src/views/admin/SchoolList.vue`, `vue/src/views/admin/UserList.vue`

### Wave 2B：认证全生命周期、SVG 验证码、QQ 邮箱 SMTP 重置与前端无感续签（AC-S1-04 / AC-S1-05 / AC-S1-06 / AC-S1-07）
- Create:
  - `springboot/src/main/java/com/jiakao/ydt/security/captcha/SvgCaptchaService.java`
  - `springboot/src/main/java/com/jiakao/ydt/security/captcha/CaptchaVO.java`
  - `springboot/src/main/java/com/jiakao/ydt/security/auth/LoginProtectionService.java`
  - `springboot/src/main/java/com/jiakao/ydt/security/auth/RefreshTokenService.java`
  - `springboot/src/main/java/com/jiakao/ydt/security/verify/VerificationMessage.java`
  - `springboot/src/main/java/com/jiakao/ydt/security/verify/VerificationChannel.java`
  - `springboot/src/main/java/com/jiakao/ydt/security/verify/SmtpEmailVerificationChannel.java`
  - `springboot/src/main/java/com/jiakao/ydt/security/verify/DevLogVerificationChannel.java`
  - `springboot/src/main/java/com/jiakao/ydt/security/verify/AliyunSmsVerificationChannel.java`
  - `springboot/src/main/java/com/jiakao/ydt/security/verify/VerificationChannelRouter.java`
  - `springboot/src/main/java/com/jiakao/ydt/service/PasswordResetService.java`
  - `springboot/src/main/java/com/jiakao/ydt/dto/RefreshTokenRequest.java`, `LogoutRequest.java`, `PasswordResetCodeRequest.java`, `PasswordResetRequest.java`
  - `springboot/src/test/java/com/jiakao/ydt/security/captcha/SvgCaptchaServiceTest.java`
  - `springboot/src/test/java/com/jiakao/ydt/security/auth/AuthLifecycleAndProtectionTest.java`
  - `springboot/src/test/java/com/jiakao/ydt/security/verify/PasswordResetAndMailChannelTest.java`
  - `vue/src/api/authSession.js`, `vue/src/api/authSession.test.js`
- Modify:
  - `SecurityConfig.java`, `LoginRequest.java`, `LoginResponse.java`, `AuthService.java`, `AuthController.java`, `UserProfileCommandService.java`, `ChatGuestController.java`, `ChatConversationController.java`, `PlatformFeedbackController.java`
  - `AuthRegisterSecurityTest.java`
  - `vue/src/api/auth.js`, `vue/src/api/request.js`, `vue/src/api/ai.js`, `vue/src/api/alerts.js`, `vue/src/stores/user.js`, `vue/src/router/index.js`, `vue/src/layout/MainLayout.vue`, `vue/src/views/Login.vue`, `vue/src/stores/user.test.js`, `vue/src/api/request.test.js`

### Wave 2C：PII 加密、审计接入、内容风控与治理台（AC-S1-08 / AC-S1-09 / AC-S1-10）
- Create:
  - `springboot/src/main/java/com/jiakao/ydt/security/crypto/PiiCryptoService.java`
  - `springboot/src/main/java/com/jiakao/ydt/security/crypto/PiiBackfillService.java`
  - `springboot/src/main/java/com/jiakao/ydt/security/moderation/ContentModerationService.java`
  - `springboot/src/main/java/com/jiakao/ydt/security/moderation/ContentModerationReportService.java`
  - `springboot/src/main/java/com/jiakao/ydt/controller/AuditLogController.java`
  - `springboot/src/main/java/com/jiakao/ydt/controller/ContentModerationController.java`
  - `springboot/src/main/java/com/jiakao/ydt/controller/AdminSecurityController.java`
  - `springboot/src/test/java/com/jiakao/ydt/security/crypto/PiiCryptoServiceTest.java`
  - `springboot/src/test/java/com/jiakao/ydt/security/moderation/ContentModerationAndReportTest.java`
  - `springboot/src/test/java/com/jiakao/ydt/controller/AuditLogControllerTest.java`
  - `vue/src/api/security.js`, `vue/src/views/admin/AuditAndModeration.vue`, `vue/src/views/admin/AuditAndModeration.test.js`
- Modify:
  - `EnrollmentController.java`, `StudentPortalService.java`, `UserProfileCommandService.java`, `UserCommandService.java`, `AuthService.java`（只读脱敏兜底）
  - `ChatMessageService.java`, `PlatformFeedbackService.java`
  - `BizReviewMapper.java`, `SysSchoolMapper.java`, `SysCoachMapper.java`, `RoleAgentFactMapper.java`, `SchoolCoachQualityMapper.java`, `ReviewQueryService.java`, `ReviewTrendService.java`, `ReviewInsightService.java`, `ReviewLexiconAnalyzer.java`
  - `ExamRegistrationCommandService.java`, `QuestionController.java`, `AgentModelConfigService.java`, `ReportController.java`（标注 `@AuditLog`）
  - `UserProfileCommandServiceTest.java`, `StudentPortalServiceTest.java`
  - `vue/src/router/routes.js`（在 `平台与治理` 连续区末尾追加 `/app/audit-logs`）

### Wave 3：Flyway 真库零漂移、全量回归与交接证据（AC-S1-11 / AC-S1-12）
- Modify: `springboot/src/test/java/com/jiakao/ydt/database/FlywayMySqlIntegrationTest.java`, `AGENTS.md`, `CODEBUDDY.md`
- Create: `docs/superpowers/evidence/2026-12-28-pkg1-security-governance-gateway-ci-verification.md`

---

## Tasks

### Task 1: 生产 Nginx 网关修复、前端 404 路由与 GitHub Actions CI（AC-S1-01, AC-S1-12）

**Files:**
- Modify: `deploy/nginx.conf`, `deploy/host-nginx.conf`, `vue/src/router/routes.js`
- Create: `.github/workflows/ci.yml`, `vue/src/views/NotFound.vue`
- Test: `vue/src/views/NotFound.test.js`, `vue/src/router/routes.test.js`, `springboot/src/test/java/com/jiakao/ydt/config/NginxGatewayConfigContractTest.java`

**Interfaces:**
- Consumes: `vue/src/router/routes.js`（`appChildRoutes` 4 组连续顺序、`routes` 顶层导出）
- Produces:
  - 顶层通配路由 `{ path: '/:pathMatch(.*)*', name: 'NotFound', component: () => import('@/views/NotFound.vue'), meta: { public: true } }`
  - Nginx 精确匹配 `location = /api/ws/chat` 与正则 `location ~ ^/api/(ai/chat/stream|ai/agent-runs/[0-9]+/events|alerts/stream|ai/exam-tutor(/public)?/stream)$`
  - `.github/workflows/ci.yml`（3 Jobs：`backend-test`、`frontend-test-build`、`migration-hygiene`）

- [ ] **Step 1: Write failing contract tests for Nginx, CI workflow, and NotFound route**
  - Create `NginxGatewayConfigContractTest.java` asserting both `deploy/nginx.conf` and `deploy/host-nginx.conf` define `location = /api/ws/chat` (`proxy_read_timeout 3600s`, `Upgrade`, `Connection "upgrade"`), SSE regex covering all 5 SSE paths (`ai/chat/stream`, `ai/agent-runs/[0-9]+/events`, `alerts/stream`, `ai/exam-tutor(/public)?/stream`) with `proxy_buffering off`, `proxy_cache off`, `X-Accel-Buffering no`, `proxy_read_timeout 300s`, plus `deploy/nginx.conf` gzip/assets cache/security headers, and `.github/workflows/ci.yml` containing `backend-test`, `frontend-test-build`, `migration-hygiene`.
  - Create `vue/src/views/NotFound.test.js` asserting `NotFound.vue` renders 404 heading and navigation buttons to `/` and workspace.
  - Create `vue/src/router/routes.test.js` asserting unknown path `/no-such-page` resolves to route `NotFound` while `appChildRoutes` keeps 4 contiguous groups.

- [ ] **Step 2: Run tests to verify RED**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=NginxGatewayConfigContractTest`
  - Run: `cd vue; npx.cmd vitest run src/views/NotFound.test.js src/router/routes.test.js`
  - Expected: FAIL (`NotFound.vue` / `ci.yml` missing, nginx locations missing).

- [ ] **Step 3: Implement Nginx configs, `ci.yml`, `NotFound.vue`, and 404 catch-all route**
  - Update `deploy/nginx.conf` and `deploy/host-nginx.conf` per spec §2.1 (WS + 5 SSE regex + gzip + `/assets/` `expires 365d; Cache-Control "public, immutable"` + `index.html` `no-cache` + `X-Content-Type-Options: nosniff`, `X-Frame-Options: SAMEORIGIN`, `Referrer-Policy: strict-origin-when-cross-origin`, `Permissions-Policy: camera=(), geolocation=()`).
  - Create `.github/workflows/ci.yml` per spec §6 (`backend-test` JDK 17 `mvn -B test` + `mvn -B package -DskipTests` + JAR `V*.sql`/`0 R*.sql` check; `frontend-test-build` Node 20 `npm ci`/`npm test`/`npm run build`; `migration-hygiene` checking paired `V202612*.sql`/`R*.sql` and Nginx WS/SSE blocks).
  - Create `vue/src/views/NotFound.vue` (light/dark token compatible, zero new deps) and append `NotFound` route at the very end of `routes` in `vue/src/router/routes.js`.

- [ ] **Step 4: Run tests to verify GREEN**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=NginxGatewayConfigContractTest`
  - Run: `cd vue; npx.cmd vitest run src/views/NotFound.test.js src/router/routes.test.js src/layout/MainLayout.test.js`
  - Expected: ALL PASS.

- [ ] **Step 5: Commit**
  - Commit in Chinese: `feat(gateway-ci): 修复生产Nginx长连接与安全头、补齐404路由与GitHub Actions CI门禁`

---

### Task 2: Flyway `V20261230`/`R20261230`、实体/Mapper、配置与三大共享安全底座（Wave 1B）

**Files:**
- Create:
  - `database/migrations/V20261230__saas_pkg1_security_audit_and_onboarding.sql`
  - `database/migrations/R20261230__saas_pkg1_security_audit_and_onboarding.sql`
  - `springboot/src/main/java/com/jiakao/ydt/entity/SysSchoolInviteCode.java`, `SysRefreshToken.java`, `SysAuditLog.java`, `BizContentReport.java`
  - `springboot/src/main/java/com/jiakao/ydt/mapper/SysSchoolInviteCodeMapper.java`, `SysRefreshTokenMapper.java`, `SysAuditLogMapper.java`, `BizContentReportMapper.java`
  - `springboot/src/main/java/com/jiakao/ydt/security/state/SecurityStateStore.java`
  - `springboot/src/main/java/com/jiakao/ydt/security/ratelimit/RateLimitCounterStore.java`, `InMemoryRateLimitCounterStore.java`, `PublicRateLimitProperties.java`, `PublicRateLimitGuard.java`
  - `springboot/src/main/java/com/jiakao/ydt/security/audit/AuditLog.java`, `AuditLogService.java`, `AuditLogMethodInterceptor.java`, `AuditLogAdvisorConfig.java`
- Modify:
  - `springboot/pom.xml`, `springboot/src/main/java/com/jiakao/ydt/common/ResultCode.java`, `springboot/src/main/resources/application.yml`, `.env.example`
  - `springboot/src/main/java/com/jiakao/ydt/entity/SysSchool.java`, `SysCoach.java`, `SysStudent.java`, `BizEnrollment.java`, `BizReview.java`
- Test:
  - `springboot/src/test/java/com/jiakao/ydt/security/state/SecurityStateStoreTest.java`
  - `springboot/src/test/java/com/jiakao/ydt/security/ratelimit/PublicRateLimitGuardTest.java`
  - `springboot/src/test/java/com/jiakao/ydt/security/audit/AuditLogAdvisorTest.java`

**Interfaces:**
- Consumes: `ChatIdentityResolver.extractClientIp(HttpServletRequest)`, `RoleAgentSensitiveDataPolicy.redactModelText(String)`, `SecurityUtils.currentUser()`
- Produces (供 Wave 2 全部作者直接复用):
  - `ResultCode.CAPTCHA_REQUIRED(4011, "请输入图形验证码")`, `ResultCode.ACCOUNT_LOCKED(423, "登录失败次数过多，请稍后再试")`
  - 实体字段：
    - `SysSchool`: `auditStatus`, `auditRemark`, `auditedBy`, `auditedAt`
    - `SysCoach`: `auditStatus`, `auditRemark`, `auditedBy`, `auditedAt`, `invitedByCode`
    - `SysStudent` / `BizEnrollment`: `@JsonIgnore idCardCipher`, `@JsonIgnore idCardHash`, `idCardMasked`
    - `BizReview`: `hidden` (`Integer`, default 0)
    - `SysSchoolInviteCode` / `SysSchoolInviteCodeMapper`（含 `selectByCodeForUpdate(String code)` 与 `incrementUsedCountIfAvailable(Long id, LocalDateTime now)`）
    - `SysRefreshToken` / `SysRefreshTokenMapper`（含 `selectByTokenHashForUpdate(String tokenHash)`、`revokeByFamilyId(String familyId)`、`revokeAllByUserId(Long userId)`）
    - `SysAuditLog` / `SysAuditLogMapper`
    - `BizContentReport` / `BizContentReportMapper`
  - `SecurityStateStore`:
    - `void put(String key, String value, Duration ttl)`
    - `Optional<String> get(String key)`
    - `void delete(String key)`
    - `Optional<String> consumeOnce(String key)`
    - `long incrementWithWindow(String key, Duration window)`
    - `long getCount(String key)`
  - `RateLimitCounterStore`: `boolean tryAcquire(String key, int maxRequests, Duration window)`
  - `PublicRateLimitGuard`:
    - `String resolveClientIp(HttpServletRequest request)`
    - `void checkLogin(HttpServletRequest)` / `checkLoginByIp(String)`
    - `void checkRegister(HttpServletRequest)` / `checkRegisterByIp(String)`
    - `void checkCaptcha(HttpServletRequest)` / `checkCaptchaByIp(String)`
    - `void checkPasswordResetCode(HttpServletRequest, String email)` / `checkPasswordResetCode(String ip, String email)`
    - `void checkPasswordReset(HttpServletRequest)` / `checkPasswordResetByIp(String)`
    - `void checkRefresh(HttpServletRequest)` / `checkRefreshByIp(String)`
    - `void checkGuestChat(HttpServletRequest)` / `checkGuestChatByIp(String)`
    - `void checkFeedbackSubmit(Long userId)`
    - `void checkCustom(String scope, String subjectKey, int maxRequests, Duration window, String rejectedMessage)`
  - `@AuditLog(module, action, resourceType="", resourceIdSpel="", summary="", summarySpel="")`
  - `AuditLogService`:
    - `void record(SysAuditLog entry)` (`REQUIRES_NEW`)
    - `void recordEvent(String module, String action, String resourceType, String resourceId, String summary, boolean success, String errorMessage)` (`REQUIRES_NEW`)
    - `static String resolveCurrentClientIp()`

- [ ] **Step 1: Write failing unit tests for `SecurityStateStore`, `PublicRateLimitGuard`, and `AuditLogAdvisor`**
  - `SecurityStateStoreTest`: tests `put`/`get` TTL expiry, `consumeOnce` single-use atomicity, `incrementWithWindow`/`getCount`/`delete` fixed window reset, bounded local capacity eviction, and Redis-failure automatic fallback + 30s cooldown.
  - `PublicRateLimitGuardTest`: tests all 8 endpoint limiters (30/min login, 10/10m register, 30/min captcha, 60s email cooldown + 10/h IP reset-code, 30/min refresh, 20/min guest chat, 10/10m feedback), `BusinessException(429, ...)`, trusted-proxy vs untrusted `X-Forwarded-For` IP extraction, and `enabled=false` bypass.
  - `AuditLogAdvisorTest`: boots a real Spring `AnnotationConfigApplicationContext` with `@EnableTransactionManagement` + `AuditLogAdvisorConfig` (zero AspectJ!) verifying: (a) `@AuditLog` intercepts proxy method without AspectJ and populates operator/IP/SpEL `resourceId`/`summary`; (b) sensitive tokens/ID cards/passwords in summary & errorMessage are redacted via `RoleAgentSensitiveDataPolicy.redactModelText`; (c) when a `@Transactional` business method throws, business TX rolls back while `FAILED` audit row still commits via `REQUIRES_NEW` (verifying `order < TransactionInterceptor`); (d) audit mapper failure never breaks or masks business return value or business exception.

- [ ] **Step 2: Run tests to verify RED**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=SecurityStateStoreTest,PublicRateLimitGuardTest,AuditLogAdvisorTest`
  - Expected: FAIL (compilation error — classes do not exist yet).

- [ ] **Step 3: Implement migrations, `pom.xml`, `ResultCode`, `application.yml`, `.env.example`, entities/mappers, and the 3 shared security components**
  - Author `V20261230` & `R20261230` covering spec §3.1, §4.1, §5.1, §5.2, §5.3 with `utf8mb4_unicode_ci`.
  - Add only `spring-boot-starter-mail` in `springboot/pom.xml`.
  - Add `CAPTCHA_REQUIRED(4011)` and `ACCOUNT_LOCKED(423)` to `ResultCode.java`.
  - Add `spring.mail.*`, `management.health.mail.enabled: false`, `jwt.refresh-expire-days`, `app.security.*`, `app.mail.*`, `app.moderation.*` to `application.yml` and `.env.example`.
  - Add additive fields to the 5 existing entities (`@JsonIgnore` on `idCardCipher`/`idCardHash`) and create the 4 new entities + 4 mappers.
  - Implement `SecurityStateStore`, `RateLimitCounterStore`, `InMemoryRateLimitCounterStore`, `PublicRateLimitProperties`, `PublicRateLimitGuard`, `@AuditLog`, `AuditLogService`, `AuditLogMethodInterceptor`, `AuditLogAdvisorConfig` (with `@Role(BeanDefinition.ROLE_INFRASTRUCTURE)` and `order = Ordered.LOWEST_PRECEDENCE - 100`).

- [ ] **Step 4: Run unit tests and full `test-compile` to verify GREEN**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=SecurityStateStoreTest,PublicRateLimitGuardTest,AuditLogAdvisorTest`
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test-compile`
  - Expected: ALL PASS, 0 compile errors.

- [ ] **Step 5: Commit**
  - Commit in Chinese: `feat(security-foundation): 落地包1加性迁移V20261230、实体Mapper与共享安全风控审计底座`

---

### Task 3: `SecurityConfig` 安全头与公开路径放行收口（AC-S1-01, AC-S1-04, AC-S1-05, AC-S1-06）

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/config/SecurityConfig.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/config/AuthRegisterSecurityTest.java`

**Interfaces:**
- Consumes: `SecurityConfig` existing `filterChain(HttpSecurity)`
- Produces:
  - `permitAll` 新增精确路径：`/auth/captcha`, `/auth/refresh`, `/auth/password/reset-code`, `/auth/password/reset`（严禁放宽 `/auth/register`）
  - 显式启用安全响应头：`X-Content-Type-Options: nosniff`、`X-Frame-Options: SAMEORIGIN`、`Cache-Control`

- [ ] **Step 1: Write failing security tests in `AuthRegisterSecurityTest.java`**
  - Assert responses include `X-Content-Type-Options: nosniff` and `X-Frame-Options: SAMEORIGIN`.
  - Assert `/auth/captcha`, `/auth/refresh`, `/auth/password/reset-code`, `/auth/password/reset` are permitted anonymously while `POST /auth/register` still returns 401/403.
  - Update `POST /auth/register/school` test JSON payload to include `"licenseNo":"91420100MA4K12345X"` (per Review Focus & #5).

- [ ] **Step 2: Run test to verify RED**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=AuthRegisterSecurityTest`
  - Expected: FAIL (new `/auth/*` endpoints return 401 or headers not configured as `SAMEORIGIN`).

- [ ] **Step 3: Update `SecurityConfig.filterChain`**
  - Add `.headers(h -> h.contentTypeOptions(Customizer.withDefaults()).frameOptions(HeadersConfigurer.FrameOptionsConfig::sameOrigin).cacheControl(Customizer.withDefaults()))`.
  - Permit `GET /auth/captcha`, `POST /auth/refresh`, `POST /auth/password/reset-code`, `POST /auth/password/reset` without touching `/auth/register` denial.

- [ ] **Step 4: Run test to verify GREEN**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=AuthRegisterSecurityTest`
  - Expected: PASS.

- [ ] **Step 5: Commit**
  - Commit in Chinese: `feat(security): 启用SecurityConfig显式安全响应头并放行验证码与令牌刷新公开端点`

---

### Task 4: 驾校/教练入驻审核状态机与驾校教练邀请码（AC-S1-02, AC-S1-03）

**Files:**
- Create:
  - `springboot/src/main/java/com/jiakao/ydt/dto/RegisterResultVO.java`
  - `springboot/src/main/java/com/jiakao/ydt/dto/OnboardingAuditRequest.java`
  - `springboot/src/main/java/com/jiakao/ydt/dto/CreateInviteCodeRequest.java`
  - `springboot/src/main/java/com/jiakao/ydt/service/SchoolInviteCodeService.java`
  - `springboot/src/main/java/com/jiakao/ydt/service/OnboardingAuditService.java`
  - `springboot/src/main/java/com/jiakao/ydt/controller/SchoolInviteCodeController.java`
- Modify:
  - `RegisterSchoolRequest.java`, `RegisterCoachRequest.java`, `RegisterStudentRequest.java`, `UserListVO.java`
  - `SchoolController.java`, `SchoolCommandService.java`, `UserController.java`, `SysCoachMapper.java`
  - `AuthService.java`, `AuthController.java`（注册返回 `RegisterResultVO`、审核状态机与登录友好提示）
- Test:
  - `springboot/src/test/java/com/jiakao/ydt/service/OnboardingAuditAndInviteCodeTest.java`

**Interfaces:**
- Consumes: `SysSchoolInviteCodeMapper.selectByCodeForUpdate`, `SysSchoolInviteCodeMapper.incrementUsedCountIfAvailable`, `@AuditLog`, `VerificationChannelRouter`（可选静默发审核通过邮件）
- Produces:
  - `RegisterResultVO(boolean pendingReview, String message)`
  - `SchoolInviteCodeService`: `listCodes(SecurityUser, Long schoolId)`, `createCode(SecurityUser, CreateInviteCodeRequest)`, `revokeCode(SecurityUser, Long id)`, `consumeValidCode(Long schoolId, String rawCode)`
  - `OnboardingAuditService`: `auditSchool(SecurityUser, Long schoolId, OnboardingAuditRequest)`, `auditCoach(SecurityUser, Long coachId, OnboardingAuditRequest)`
  - REST: `GET /api/schools?auditStatus=`, `PUT /api/schools/{id}/audit`, `GET /api/schools/invite-codes`, `POST /api/schools/invite-codes`, `PUT /api/schools/invite-codes/{id}/revoke`, `GET /api/users?roleCode=COACH&auditStatus=`, `PUT /api/users/coaches/{coachId}/audit`

- [ ] **Step 1: Write failing tests in `OnboardingAuditAndInviteCodeTest.java`**
  - School self-registration without `licenseNo` (or length < 6 / > 64) fails validation; valid registration creates `sys_user.status=0`, `sys_school.status=0`, `audit_status="PENDING_REVIEW"`, does NOT publish `ChatRelationshipEvent.schoolCreated`, returns `RegisterResultVO(true, ...)`.
  - Admin `auditSchool(APPROVE)` activates both `sys_school` & `sys_user`, evicts public school caches, publishes `schoolCreated`, and allows `REJECTED -> APPROVED` re-approval; admin `SchoolCommandService.create` defaults to `status=1, audit_status="APPROVED"`.
  - Coach self-registration Path B (no invite code) creates `status=0`, `audit_status="PENDING_REVIEW"`, does NOT publish `coachCreated`, returns `pendingReview=true`.
  - Coach self-registration Path A (valid invite code) locks row via `selectByCodeForUpdate`, atomically increments `used_count`, sets `status=1`, `audit_status="APPROVED"`, `invited_by_code=code`, publishes `coachCreated`, returns `pendingReview=false`; expired / revoked / wrong-school / maxed-out invite codes throw `BusinessException(400, ...)`.
  - `SCHOOL` user can only audit coaches and manage invite codes of own `schoolId` (cross-school throws 403); `SysCoachMapper` SQL contract test asserts both `selectCoachPublicRankings` and `selectCoachesBySchool` include `u.status = 1` (Review Focus #2).
  - Login with wrong password on a `PENDING_REVIEW` account returns `401: "用户名或密码错误"` (no enumeration — Review Focus #3); login with right password on `PENDING_REVIEW` returns `"您的入驻申请正在审核中，审核通过后即可登录"`, on `REJECTED` includes `auditRemark`.

- [ ] **Step 2: Run test to verify RED**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=OnboardingAuditAndInviteCodeTest`
  - Expected: FAIL.

- [ ] **Step 3: Implement onboarding audit, invite codes, and `SysCoachMapper` active-user filter**
  - Extend `RegisterSchoolRequest` (`@NotBlank @Size(min=6,max=64) licenseNo`, optional `contactName`, `contactPhone`, `@Email email`), `RegisterCoachRequest` (optional `inviteCode`, `licenseNo`, `@Email email`), `RegisterStudentRequest` (optional `@Email email`).
  - Keep `AuthService.registerSchool(RegisterSchoolRequest)` signature and `@Caching` evictions intact for `RedisCacheBehaviorTest`; return `RegisterResultVO` from `registerSchool`/`registerCoach` (or overload cleanly — note `RedisCacheBehaviorTest` only checks method name + param types + `@Caching`, returning `RegisterResultVO` is fully compatible!).
  - Implement `SchoolInviteCodeService` (8-char unambiguous alphabet `ABCDEFGHJKLMNPQRSTUVWXYZ23456789`, `@AuditLog` on `createCode`/`revokeCode`), `OnboardingAuditService` (`@AuditLog` on `auditSchool`/`auditCoach`, cache eviction, `ChatRelationshipEvent`, optional non-rolling-back mail notification).
  - Update `SchoolController` (`auditStatus` query param + `PUT /{id}/audit`), `UserController` (`auditStatus` filter on `COACH` + `UserListVO` `coachId`/`auditStatus`/`auditRemark`/`invitedByCode` + `PUT /coaches/{coachId}/audit`), `SchoolCommandService.create` (`auditStatus = "APPROVED"`), and `SysCoachMapper` (`AND u.status = 1`).

- [ ] **Step 4: Run tests to verify GREEN**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=OnboardingAuditAndInviteCodeTest,RedisCacheBehaviorTest,AuthRegisterSecurityTest`
  - Expected: ALL PASS.

- [ ] **Step 5: Commit**
  - Commit in Chinese: `feat(onboarding): 落地驾校与教练入驻审核状态机、防超发邀请码与公开榜活跃过滤`

---

### Task 5: 主动登出、Refresh Token 轮换与防重放、SVG 图形验证码与防爆破（AC-S1-04, AC-S1-05, AC-S1-07）

**Files:**
- Create:
  - `springboot/src/main/java/com/jiakao/ydt/security/captcha/CaptchaVO.java`, `SvgCaptchaService.java`
  - `springboot/src/main/java/com/jiakao/ydt/security/auth/LoginProtectionService.java`, `RefreshTokenService.java`
  - `springboot/src/main/java/com/jiakao/ydt/dto/RefreshTokenRequest.java`, `LogoutRequest.java`
- Modify:
  - `LoginRequest.java`, `LoginResponse.java`, `AuthService.java`, `AuthController.java`, `UserProfileCommandService.java`, `ChatGuestController.java`, `ChatConversationController.java`, `PlatformFeedbackController.java`
- Test:
  - `springboot/src/test/java/com/jiakao/ydt/security/captcha/SvgCaptchaServiceTest.java`
  - `springboot/src/test/java/com/jiakao/ydt/security/auth/AuthLifecycleAndProtectionTest.java`

**Interfaces:**
- Consumes: `SecurityStateStore`, `PublicRateLimitGuard`, `SysRefreshTokenMapper`, `ChatSessionEvictor`, `JwtUtils`, `ResultCode.CAPTCHA_REQUIRED(4011)`, `ResultCode.ACCOUNT_LOCKED(423)`
- Produces:
  - `SvgCaptchaService`: `CaptchaVO generate()`, `boolean verifyAndConsume(String captchaId, String code)`
  - `LoginProtectionService`: `void assertAllowedAndVerifyCaptcha(String username, String clientIp, String captchaId, String captchaCode)`, `void recordFailure(String username, String clientIp)`, `void clearFailures(String username, String clientIp)`
  - `RefreshTokenService`: `String issueFamily(Long userId, String clientIp)`, `RotatedToken rotate(String rawRefreshToken, String clientIp)`, `void revokeFamilyByRawToken(Long userId, String rawRefreshToken)`, `void revokeAllForUser(Long userId)`
  - `LoginResponse`: keeps 2-arg constructor `(String token, UserProfileVO user)` and adds `String refreshToken` + 3-arg constructor
  - `AuthService.refreshLogin(Long userId)`: 同步签发全新 `(accessToken, refreshToken)`，使 `StudentPortalService.enroll` 绑定驾校后自动获得含新 `schoolId` 的双令牌
  - REST: `GET /api/auth/captcha`, `POST /api/auth/refresh`, `POST /api/auth/logout`

- [ ] **Step 1: Write failing tests in `SvgCaptchaServiceTest` and `AuthLifecycleAndProtectionTest`**
  - `SvgCaptchaServiceTest`: verifies `generate()` returns `data:image/svg+xml;base64,...` decoding to valid `<svg` with zero `java.awt` usage, `expireSeconds == 180`, valid code succeeds once and second reuse fails (`consumeOnce`).
  - `AuthLifecycleAndProtectionTest`:
    - Login returns both `token` and `refreshToken`, DB stores only SHA-256 `token_hash` (never plaintext).
    - `POST /auth/refresh` rotates token once (old marked `revoked=1`, `replaced_by_hash=newHash`, same `family_id`); replaying revoked old token revokes entire family, increments `sys_user.token_version`, calls `ChatSessionEvictor.evictIdentity("USER:" + uid, ...)`, and throws 401.
    - `POST /auth/logout` increments `token_version`, revokes refresh token/family, evicts IM WS session, and old Access Token is immediately rejected by `JwtAuthFilter`.
    - `UserProfileCommandService.changeMyPassword` revokes all old Refresh Tokens and issues new `(token, refreshToken)` (Review Focus #5).
    - Brute-force protection: 3 failures for `username` -> 4th attempt without valid captcha throws `4011` (`CAPTCHA_REQUIRED`) even from another IP; 5 failures for `(username, ipA)` locks `(username, ipA)` for 15 min with `423` (`ACCOUNT_LOCKED`) while `(username, ipB)` with valid captcha is NOT DoS-locked (Review Focus #3); successful login clears failure counters.
    - `PublicRateLimitGuard` invoked on `/auth/login`, `/auth/register/*`, `/auth/captcha`, `/auth/refresh`, `/chat/guest/session`, `/chat/conversations/guest-inquiry`, `/feedback`.

- [ ] **Step 2: Run tests to verify RED**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=SvgCaptchaServiceTest,AuthLifecycleAndProtectionTest`
  - Expected: FAIL.

- [ ] **Step 3: Implement SVG captcha, login protection, refresh token rotation/logout, and public rate-limit wiring**
  - Implement `SvgCaptchaService` (pure SVG arithmetic expression `a + b = ?` or vector paths, zero AWT).
  - Implement `LoginProtectionService` (`SecurityStateStore` keys `sec:login:user:<u_lower>` & `sec:login:pair:<u_lower>:<ip>` & `sec:login:lock:<u_lower>:<ip>`).
  - Implement `RefreshTokenService` (32-byte `SecureRandom` Base64URL opaque token, SHA-256 hex hash, `selectByTokenHashForUpdate` atomic rotation + replay detection).
  - Update `AuthService` (keep existing 7-arg constructor overload for unit tests!), `AuthController` (keep existing 1-arg and 2-arg constructors!), `UserProfileCommandService.changeMyPassword`, `ChatGuestController`, `ChatConversationController`, `PlatformFeedbackController`.

- [ ] **Step 4: Run tests to verify GREEN**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=SvgCaptchaServiceTest,AuthLifecycleAndProtectionTest,UserProfileCommandServiceTest,AuthRegisterSecurityTest`
  - Expected: ALL PASS.

- [ ] **Step 5: Commit**
  - Commit in Chinese: `feat(auth): 落地主动登出吊销、RefreshToken轮换防重放、纯SVG验证码与防爆破限流`

---

### Task 6: `VerificationChannel` SPI 与 QQ 邮箱真实 SMTP 找回密码（AC-S1-06, AC-S1-09）

**Files:**
- Create:
  - `springboot/src/main/java/com/jiakao/ydt/security/verify/VerificationMessage.java`, `VerificationChannel.java`, `SmtpEmailVerificationChannel.java`, `DevLogVerificationChannel.java`, `AliyunSmsVerificationChannel.java`, `VerificationChannelRouter.java`
  - `springboot/src/main/java/com/jiakao/ydt/dto/PasswordResetCodeRequest.java`, `PasswordResetRequest.java`
  - `springboot/src/main/java/com/jiakao/ydt/service/PasswordResetService.java`
- Modify:
  - `springboot/src/main/java/com/jiakao/ydt/controller/AuthController.java`
- Test:
  - `springboot/src/test/java/com/jiakao/ydt/security/verify/PasswordResetAndMailChannelTest.java`

**Interfaces:**
- Consumes: `JavaMailSender` (optional `ObjectProvider`), `SecurityStateStore`, `SvgCaptchaService`, `PublicRateLimitGuard`, `RefreshTokenService`, `ChatSessionEvictor`, `@AuditLog`
- Produces:
  - `VerificationChannel`: `String channelType()`, `boolean isReady()`, `void sendCode(VerificationMessage msg)`
  - `VerificationChannelRouter`: `VerificationChannel resolveEmailChannel()`, `void sendEmailCode(VerificationMessage msg)`
  - `PasswordResetService`: `void sendResetCode(PasswordResetCodeRequest req, String clientIp)`, `void resetPassword(PasswordResetRequest req, String clientIp)` (`@AuditLog(module="AUTH", action="PASSWORD_RESET")`)
  - REST: `POST /api/auth/password/reset-code`, `POST /api/auth/password/reset`

- [ ] **Step 1: Write failing tests in `PasswordResetAndMailChannelTest.java`**
  - When `spring.mail.username` & `password` configured + `JavaMailSender` present, `SmtpEmailVerificationChannel.isReady()` is `true` and `sendCode` sends UTF-8 HTML `MimeMessage` via `JavaMailSender`.
  - When mail credentials blank + `allowDevFallback=true`, router selects `DevLogVerificationChannel` (no network call); when `allowDevFallback=false`, throws clear Chinese `BusinessException(500, ...)`.
  - `sendResetCode`: enforces rate limit + SVG captcha first; mismatches username/email returns `400: "账号或绑定邮箱不匹配，请核对后重试"` without leaking real email; stores only SHA-256 hash of 6-digit code in `SecurityStateStore` with 300s TTL.
  - `resetPassword`: enforces `>= 8` chars containing both letter and digit; 5 wrong code attempts invalidate code; valid code destroys code, updates BCrypt password, increments `token_version`, revokes all refresh tokens, evicts WS session.

- [ ] **Step 2: Run test to verify RED**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=PasswordResetAndMailChannelTest`
  - Expected: FAIL.

- [ ] **Step 3: Implement `VerificationChannel` SPI, SMTP/DevLog/AliyunSms channels, `PasswordResetService`, and endpoints**
  - Implement Chinese HTML email template (verification code, 5-min expiry, anti-phishing notice) in `SmtpEmailVerificationChannel`.
  - Implement `PasswordResetService` with `@AuditLog(module = "AUTH", action = "PASSWORD_RESET", resourceType = "USER", resourceIdSpel = "#req.username")` and wire `POST /auth/password/reset-code` + `POST /auth/password/reset` in `AuthController`.

- [ ] **Step 4: Run test to verify GREEN**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=PasswordResetAndMailChannelTest`
  - Expected: ALL PASS.

- [ ] **Step 5: Commit**
  - Commit in Chinese: `feat(mail-reset): 实现VerificationChannel SPI、QQ邮箱SMTP通道与验证码找回密码闭环`

---

### Task 7: 前端无感续签全链路、SVG 验证码登录、忘记密码与入驻审核/邀请码界面（AC-S1-02..06）

**Files:**
- Create: `vue/src/api/authSession.js`, `vue/src/api/authSession.test.js`
- Modify:
  - `vue/src/api/auth.js`, `vue/src/api/request.js`, `vue/src/api/ai.js`, `vue/src/api/alerts.js`
  - `vue/src/stores/user.js`, `vue/src/router/index.js`, `vue/src/layout/MainLayout.vue`
  - `vue/src/views/Login.vue`, `vue/src/views/RegisterSchool.vue`, `vue/src/views/RegisterCoach.vue`
  - `vue/src/api/school.js`, `vue/src/api/user.js`, `vue/src/views/admin/SchoolList.vue`, `vue/src/views/admin/UserList.vue`
- Test: `vue/src/api/authSession.test.js`, `vue/src/api/request.test.js`, `vue/src/stores/user.test.js`, `vue/src/layout/MainLayout.test.js`

**Interfaces:**
- Consumes: `/auth/captcha`, `/auth/refresh`, `/auth/logout`, `/auth/password/reset-code`, `/auth/password/reset`, `/schools/{id}/audit`, `/schools/invite-codes*`, `/users/coaches/{id}/audit`
- Produces:
  - `vue/src/api/authSession.js`: `ensureFreshAccessToken()`, `refreshAccessTokenSingleFlight()`, `resetAuthSessionState()`
  - `useUserStore`: adds `refreshToken`, `setAuth(t, u, rt)`, `logout()` (calls `/auth/logout` with graceful fallback, clears both `ydt_token` & `ydt_refresh_token`)

- [ ] **Step 1: Write failing frontend tests**
  - `authSession.test.js`: 5 concurrent calls to `ensureFreshAccessToken()` when JWT expired + `ydt_refresh_token` present fire only ONE `POST /auth/refresh` request and all resolve with new token; refresh failure clears auth.
  - `request.test.js`: keep sync `requestInterceptor()(...)` tests passing; add assertions that `4011` and `423` do NOT call `clearAuth()` or redirect to `Login`, `/auth/captcha`/`/auth/refresh`/`/auth/password/` are in `STRICTLY_PUBLIC_PREFIXES`, and 401 with `refreshToken` triggers single-flight refresh + replays original request once.
  - `user.test.js`: keep existing no-`refreshToken` expired-JWT purge tests passing; add test that `ydt_refresh_token` is persisted and cleared on `clearAuth`/`logout`.

- [ ] **Step 2: Run tests to verify RED**
  - Run: `cd vue; npx.cmd vitest run src/api/authSession.test.js src/api/request.test.js src/stores/user.test.js`
  - Expected: FAIL.

- [ ] **Step 3: Implement `authSession.js`, Axios/Router/SSE silent refresh, Login captcha+reset UI, and Onboarding/Invite UI**
  - `request.js`: keep request interceptor synchronous unless `isJwtExpired(store.token) && Boolean(store.refreshToken)` (Review Focus #1); handle `401` single-flight retry once (`_retriedAfterRefresh`); never run `handleUnauthorized` for `4011`/`423`.
  - `router/index.js`: on cold start to protected route with missing/expired `token` + present `refreshToken`, await `ensureFreshAccessToken()` before `loadProfile()`.
  - `ai.js` & `alerts.js`: call `await ensureFreshAccessToken()` before `fetch` SSE when authenticated.
  - `MainLayout.vue`: 主动退出兼容调用 `typeof store.logout === 'function' ? await store.logout() : store.clearAuth()`（兼容 `MainLayout.test.js` 既有 `mocks.store`）。
  - `Login.vue`: display inline SVG captcha automatically on `code === 4011` (click to refresh); show `423` lockout banner cleanly; add「忘记密码？」dialog (username + email + SVG captcha -> 60s countdown -> reset password).
  - `RegisterSchool.vue` (add `licenseNo` + optional `email`, render「提交成功，等待平台审核」card when `res?.pendingReview`), `RegisterCoach.vue` (add optional `inviteCode` + `licenseNo` + `email`, auto-login when `!res?.pendingReview`, pending card otherwise).
  - `SchoolList.vue` (status filter tabs: 全部/待审核/已驳回 + 通过/驳回 modal) & `UserList.vue` (待审教练 filter + 通过/驳回 + 驾校教练邀请码抽屉).

- [ ] **Step 4: Run tests to verify GREEN**
  - Run: `cd vue; npx.cmd vitest run src/api/authSession.test.js src/api/request.test.js src/stores/user.test.js src/layout/MainLayout.test.js`
  - Expected: ALL PASS.

- [ ] **Step 5: Commit**
  - Commit in Chinese: `feat(frontend-auth-onboarding): 落地前端单飞无感续签、SVG验证码找回密码与入驻审核邀请码界面`

---

### Task 8: 身份证 AES-256-GCM 密文落库、历史兼容与管理员幂等回填（AC-S1-08）

**Files:**
- Create:
  - `springboot/src/main/java/com/jiakao/ydt/security/crypto/PiiCryptoService.java`
  - `springboot/src/main/java/com/jiakao/ydt/security/crypto/PiiBackfillService.java`
  - `springboot/src/main/java/com/jiakao/ydt/controller/AdminSecurityController.java`
- Modify:
  - `EnrollmentController.java`, `StudentPortalService.java`, `UserProfileCommandService.java`, `UserCommandService.java`, `AuthService.java`
  - `UserProfileCommandServiceTest.java`, `StudentPortalServiceTest.java`
- Test:
  - `springboot/src/test/java/com/jiakao/ydt/security/crypto/PiiCryptoServiceTest.java`

**Interfaces:**
- Consumes: `AgentModelConfigProperties.getMasterKey()` (fallback key), `AuthService.maskIdCard(String)`, `@AuditLog`
- Produces:
  - `PiiCryptoService`:
    - `record ProtectedIdCard(String cipher, String hash, String masked)`
    - `boolean isMasterKeyConfigured()`
    - `ProtectedIdCard protectIdCard(String rawIdCard, String aadContext)`
    - `String decryptIdCard(String cipher, String aadContext)`
    - `String blindIndex(String rawIdCard)`
    - `String resolveMasked(String idCardMasked, String legacyPlainOrMasked)`
  - `PiiBackfillService`: `PiiBackfillResultVO backfillBatch(int limit)` (cap 500, idempotent, `@AuditLog`)
  - REST: `POST /api/admin/security/backfill-pii` (`@PreAuthorize("hasRole('ADMIN')")`)

- [ ] **Step 1: Write failing tests in `PiiCryptoServiceTest.java` and update PII assertions**
  - `PiiCryptoServiceTest`: AES-256-GCM round-trip with `ENC:v1:<iv>:<cipher>` format + AAD tamper rejection + deterministic HMAC-SHA256 blind index + 4+4 mask (`1101**********123X`); key fallback `app.security.pii-master-key -> ai.agent.model.master-key`; no-key dev mode returns `cipher=null, hash=null, masked="1101**********123X"` without throwing; `pii-require-master-key=true` throws `IllegalStateException` on startup; `backfillBatch` encrypts legacy plaintext rows, overwrites legacy columns with masked value, skips already-migrated rows idempotently.
  - Update `UserProfileCommandServiceTest.java` (L174) & `StudentPortalServiceTest.java` (L103) per #5 to assert `idCardNo`/`idCard` store masked `"1101**********123X"` / `"4201**********1234"` and `idCardCipher`/`idCardHash`/`idCardMasked` are populated, while keeping legacy blank-update compatibility test intact.

- [ ] **Step 2: Run tests to verify RED**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=PiiCryptoServiceTest,UserProfileCommandServiceTest,StudentPortalServiceTest`
  - Expected: FAIL.

- [ ] **Step 3: Implement `PiiCryptoService`, `PiiBackfillService`, `AdminSecurityController`, and wire all 4 ID-card write paths**
  - Wire `EnrollmentController.create`, `StudentPortalService.enroll` (keep 7-arg & 8-arg constructor overloads!), `UserProfileCommandService.updateMyProfile` (keep 7-arg constructor overload!), `UserCommandService.createStudent` (keep 4-arg & 5-arg constructor overloads!).
  - Update `AuthService.buildProfile` to use `st.getIdCardMasked() != null ? st.getIdCardMasked() : maskIdCard(st.getIdCardNo())`.

- [ ] **Step 4: Run tests to verify GREEN**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=PiiCryptoServiceTest,UserProfileCommandServiceTest,StudentPortalServiceTest`
  - Expected: ALL PASS.

- [ ] **Step 5: Commit**
  - Commit in Chinese: `feat(pii): 落地身份证AES-256-GCM密文与盲索引落库、历史兼容与管理员幂等回填`

---

### Task 9: 内容安全审核、举报处置闭环与评价屏蔽全口径过滤（AC-S1-10）

**Files:**
- Create:
  - `springboot/src/main/java/com/jiakao/ydt/security/moderation/ContentModerationService.java`
  - `springboot/src/main/java/com/jiakao/ydt/security/moderation/ContentModerationReportService.java`
  - `springboot/src/main/java/com/jiakao/ydt/controller/ContentModerationController.java`
- Modify:
  - `StudentPortalService.java`, `ChatMessageService.java`, `PlatformFeedbackService.java`
  - `BizReviewMapper.java`, `SysSchoolMapper.java`, `SysCoachMapper.java`, `RoleAgentFactMapper.java`, `SchoolCoachQualityMapper.java`, `ReviewQueryService.java`, `ReviewTrendService.java`, `ReviewInsightService.java`, `ReviewLexiconAnalyzer.java`
- Test:
  - `springboot/src/test/java/com/jiakao/ydt/security/moderation/ContentModerationAndReportTest.java`

**Interfaces:**
- Consumes: `BizContentReportMapper`, `BizReviewMapper`, `BizChatMessageMapper`, `ChatRealtimeBroadcaster.broadcastToActiveMembers`, `ReviewInsightService.refreshAfterModeration(Long schoolId, Long coachId)`, `CacheManager`, `@AuditLog`
- Produces:
  - `ContentModerationService`: `void assertAllowed(ModerationScene scene, String content)`（`REVIEW` / `CHAT_MESSAGE` / `FEEDBACK`）
  - `ContentModerationReportService`: `BizContentReport submitReport(SecurityUser, CreateContentReportRequest)`, `Page<ContentReportVO> listReports(SecurityUser, String status, String targetType, long current, long size)`, `BizContentReport handleReport(SecurityUser, Long reportId, HandleContentReportRequest)`
  - REST: `POST /api/moderation/reports`, `GET /api/moderation/reports`, `PUT /api/moderation/reports/{id}/handle`（仅 `ADMIN`）

- [ ] **Step 1: Write failing tests in `ContentModerationAndReportTest.java`**
  - Blocks fraud/solicitation keywords（“包过费”、“代考”、“买卖驾照”、“内部关系免考”、“加微信私下转账”、“卖答案”）and extra configured words across `REVIEW`/`CHAT_MESSAGE`/`FEEDBACK` with `BusinessException(400, "内容包含违规或风险词汇...")`; blocks exposed phone/WeChat ID in `REVIEW` while allowing normal contact in `CHAT_MESSAGE` (still blocking scam phrases).
  - Submitting report snapshots original `content_snapshot` and resolves `target_school_id`; `SCHOOL` calling `GET /moderation/reports` sees only own `target_school_id` and calling `PUT /handle` is forbidden (403).
  - Admin handling `REVIEW` as `RESOLVED_HIDDEN` sets `biz_review.hidden = 1`, evicts `REVIEWS_PUBLIC_RECENT`/`SCHOOLS_PUBLIC_RANKINGS`/`SCHOOLS_PUBLIC_DETAIL`, invokes `ReviewInsightService.refreshAfterModeration(schoolId, coachId)`, and logs `@AuditLog`.
  - Admin handling `CHAT_MESSAGE` as `RESOLVED_HIDDEN` sets `recalled = 1`, `is_pinned_essence = 0` and broadcasts `MSG_RECALLED` via `ChatRealtimeBroadcaster.broadcastToActiveMembers`.
  - SQL/service contract test verifies all 8 review-query locations filter `hidden = 0` (`RoleAgentFactMapper` in `LEFT JOIN ... ON`) while `BizReviewMapper.countByStudentUserId` does NOT filter `hidden` (Review Focus #6).

- [ ] **Step 2: Run test to verify RED**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=ContentModerationAndReportTest`
  - Expected: FAIL.

- [ ] **Step 3: Implement `ContentModerationService`, `ContentModerationReportService`, `ContentModerationController`, and full-scope `hidden = 0` filtering**
  - Wire `ContentModerationService.assertAllowed(...)` into `StudentPortalService.submitReview`, `ChatMessageService.sendMessage`, `PlatformFeedbackService.submit` (all optional `@Autowired(required = false)` / overloaded constructors to keep existing tests green!).
  - Add `hidden = 0` to all 8 locations (10 queries) itemized in #5; leave `BizReviewMapper.countByStudentUserId` untouched.

- [ ] **Step 4: Run tests to verify GREEN**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=ContentModerationAndReportTest,StudentPortalServiceTest,ReviewTrendServiceTest,ReviewInsightServiceTest`
  - Expected: ALL PASS.

- [ ] **Step 5: Commit**
  - Commit in Chinese: `feat(moderation): 落地内容安全审核、违规举报处置与评价屏蔽全口径过滤`

---

### Task 10: 全站 10 类敏感写入口 `@AuditLog` 接入与审计风控管理页（AC-S1-09, AC-S1-10）

**Files:**
- Create:
  - `springboot/src/main/java/com/jiakao/ydt/controller/AuditLogController.java`
  - `springboot/src/test/java/com/jiakao/ydt/controller/AuditLogControllerTest.java`
  - `vue/src/api/security.js`, `vue/src/views/admin/AuditAndModeration.vue`, `vue/src/views/admin/AuditAndModeration.test.js`
- Modify:
  - `UserCommandService.java`, `ExamRegistrationCommandService.java`, `QuestionController.java`, `AgentModelConfigService.java`, `ReportController.java`（补齐剩余敏感写入口 `@AuditLog` 标注，与 Task 4/6/8/9 合共覆盖全部 10 类入口）
  - `vue/src/router/routes.js`（在 `平台与治理` 连续区末尾新增 `/app/audit-logs`）

**Interfaces:**
- Consumes: `@AuditLog`, `SysAuditLogMapper`, `ContentModerationController`
- Produces:
  - REST: `GET /api/audit-logs`（`ADMIN` 全平台、`SCHOOL` 强制 `operator_school_id = su.schoolId`；支持 `module`/`operatorUsername`/`result`/`startTime`/`endTime`/`current`/`size`）
  - Route: `{ path: 'audit-logs', name: 'AuditLogs', component: () => import('@/views/admin/AuditAndModeration.vue'), meta: { title: '审计与风控', roles: ['ADMIN', 'SCHOOL'], group: '平台与治理', icon: 'ShieldCheck' } }`

- [ ] **Step 1: Write failing backend & frontend tests**
  - `AuditLogControllerTest`: verifies `ADMIN` queries global logs with module/result/time filters; `SCHOOL` is forced to `operatorSchoolId == su.schoolId`; `STUDENT`/`COACH` denied; reflection contract test asserts all 10 required sensitive write methods carry `@AuditLog`.
  - `AuditAndModeration.test.js`: verifies `ADMIN` sees both「操作审计日志」and「内容举报处理」tabs with「屏蔽违规内容 / 驳回举报」actions; `SCHOOL` sees only own-school audit logs and read-only「本校内容举报」tab with ZERO hide/reject action buttons.

- [ ] **Step 2: Run tests to verify RED**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=AuditLogControllerTest`
  - Run: `cd vue; npx.cmd vitest run src/views/admin/AuditAndModeration.test.js`
  - Expected: FAIL.

- [ ] **Step 3: Implement `AuditLogController`, wire remaining `@AuditLog` annotations, add `/app/audit-logs` route & view**
  - Annotate all 10 sensitive write entrypoints per spec §5.2: `OnboardingAuditService.auditSchool`, `OnboardingAuditService.auditCoach`, `SchoolInviteCodeService.createCode`/`revokeCode`, `UserCommandService.updateStatus`, `ExamRegistrationCommandService.updateStatus`, `QuestionController.delete`/`update`/`importExcel`, `AgentModelConfigService.saveRevision`, `ReportController.export*`, `PasswordResetService.resetPassword`, `ContentModerationReportService.handleReport`.
  - Implement `AuditAndModeration.vue` + `vue/src/api/security.js` and register `/app/audit-logs` inside the `平台与治理` contiguous section in `vue/src/router/routes.js`.

- [ ] **Step 4: Run tests to verify GREEN**
  - Run: `cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=AuditLogControllerTest`
  - Run: `cd vue; npx.cmd vitest run src/views/admin/AuditAndModeration.test.js src/layout/MainLayout.test.js`
  - Expected: ALL PASS.

- [ ] **Step 5: Commit**
  - Commit in Chinese: `feat(audit-ui): 补齐10类敏感操作审计接入与管理员/驾校审计风控台`

---

### Task 11: MySQL 8 实库 Flyway 21 版本零漂移演练、全量回归与交接证据（AC-S1-11, AC-S1-12）

**Files:**
- Modify:
  - `springboot/src/test/java/com/jiakao/ydt/database/FlywayMySqlIntegrationTest.java`
  - `AGENTS.md`, `CODEBUDDY.md`
- Create:
  - `docs/superpowers/evidence/2026-12-28-pkg1-security-governance-gateway-ci-verification.md`

**Interfaces:**
- Consumes: 全部包 1 前后端与数据库迁移产物
- Produces: MySQL 8 实库 21 版本全链 + `V20261230`/`R20261230` 正反向重放零漂移验收通过、本地 `jiakao_yidiantong` 同步至 `20261230`、落盘验收证据与刷新交接入口。

- [ ] **Step 1: Extend `FlywayMySqlIntegrationTest.java` for `V20261230`/`R20261230`**
  - Update full-chain assertions to `migrationsExecuted >= 21`, `targetSchemaVersion == "20261230"`, baseline followup simulation to `baselineVersion("20261230")` + `V20261231__simulated_followup.sql`.
  - Add `v20261230ForwardRollbackAndReapplyDrillOnIsolatedDatabase()` verifying all 4 new `utf8mb4_unicode_ci` tables (`sys_school_invite_code`, `sys_refresh_token`, `sys_audit_log`, `biz_content_report`), all additive columns/indexes on `sys_school`, `sys_coach`, `sys_student`, `biz_enrollment`, `biz_review`, rollback via `R20261230` with zero drift vs `20261229`, and clean reapply.

- [ ] **Step 2: Synchronize local `jiakao_yidiantong` to `20261230` and run real MySQL 8 Flyway suite**
  - Apply `V20261230` to local `jiakao_yidiantong` via Flyway (or Spring Boot migrate) and run:
    `$env:RUN_MYSQL_FLYWAY_TESTS='true'; cd springboot; mvn -s ../.tools/maven-settings.xml test -Dtest=FlywayMySqlIntegrationTest,FlywayBaselineSchemaContractTest`
  - Expected: ALL PASS, 0 schema drift.

- [ ] **Step 3: Run full backend, frontend, JAR packaging, and contract verification gates**
  - Backend full suite: `cd springboot; mvn -s ../.tools/maven-settings.xml test`
  - Backend package & JAR inspection: `cd springboot; mvn -s ../.tools/maven-settings.xml package -DskipTests` and verify `jar tf` contains exactly **21 `V*.sql` and 0 `R*.sql`**.
  - Frontend full suite & build: `cd vue; npm.cmd test; npm.cmd run build`
  - Verify `springboot/pom.xml` diff adds only `spring-boot-starter-mail` and `vue/package.json` has 0 diff.

- [ ] **Step 4: Write verification evidence and refresh `AGENTS.md` & `CODEBUDDY.md`**
  - Create `docs/superpowers/evidence/2026-12-28-pkg1-security-governance-gateway-ci-verification.md` recording `AC-S1-01`–`AC-S1-12` results, exact test counts, Flyway zero-drift output, and real-browser verification.
  - Refresh `AGENTS.md` and `CODEBUDDY.md` with package 1 anchor `post-saas-pkg1` and V20261230 (21 versions).

- [ ] **Step 5: Commit**
  - Commit in Chinese: `docs(handover): 落盘商用SaaS包1验收证据并更新交接状态`
