# 商用 SaaS 演进 · 包 1 详细设计：安全准入、全站风控、生产网关修复与 CI 门禁

- **日期**：2026-12-28
- **所属总路线图**：[2026-12-28-saas-commercial-evolution-roadmap.md](2026-12-28-saas-commercial-evolution-roadmap.md)
- **规划实现分支**：`feat/pkg1-security-governance-gateway-ci`（合入后锚点标签 `post-saas-pkg1`）
- **规划数据库迁移**：`V20261230__saas_pkg1_security_audit_and_onboarding.sql` + `R20261230__saas_pkg1_security_audit_and_onboarding.sql`
- **新增依赖**：后端严格仅新增 1 项 `org.springframework.boot:spring-boot-starter-mail`（Boot 3.5.16 BOM 托管，用于 QQ/163/企业邮箱真实 SMTP 发信；`@AuditLog` 采用类路径已有的编程式 `spring-aop`，不引入 `spring-boot-starter-aop` / AspectJ）；前端 **0 新增依赖**。
- **状态**：已通过独立工程审校，待负责人终审批准

---

## 1. 目标、范围与非目标

### 1.1 目标（Why & What）
包 1 是整个 6 包商用演进的安全基座与保护网，一次解决当前最紧迫的 5 类生产与安全硬伤：
1. **生产网关与前端路由止血**：修复 [deploy/nginx.conf](../../../deploy/nginx.conf) 与 [deploy/host-nginx.conf](../../../deploy/host-nginx.conf) 漏配 WebSocket 与 4 条 SSE 长连接的问题，补齐 gzip、静态资源缓存与安全响应头；补齐前端 404 兜底页。
2. **驾校/教练准入审核与邀请码机制**：彻底封堵任意互联网用户自助注册为某校活跃教练自动进教练群、以及驾校未经审批直接上架首页榜单的高危漏洞。
3. **认证完整生命周期与全站防爆破**：补齐主动登出吊销（递增 `token_version` + 吊销 Refresh Token）、Refresh Token 轮换无感续签、纯 SVG 无字体依赖图形验证码、连续登录失败锁定、基于 `VerificationChannel` SPI 的 **QQ 邮箱真实 SMTP 找回密码**，以及非 AI 公共接口统一限流。
4. **敏感 PII 加密、操作审计与内容安全风控**：身份证号复用 AES-256-GCM + AAD 密文落库与 HMAC-SHA256 盲索引（完全兼容历史明文行）；新增全站通用操作审计表 `sys_audit_log` 与 `@AuditLog` 切面；新增内容安全审核中间件与评论/消息举报处理闭环。
5. **GitHub Actions CI 自动化门禁**：为后端单测/打包、前端 Vitest/Vite Build 与迁移脚本成对检查建立 PR/Push 自动门禁，护航后续包 2–6。

### 1.2 非目标（明确推迟到后续包）
- 营业执照/教练证图片文件上传（依赖包 2 对象存储；包 1 先校验并留存 `licenseNo` / 真实资质编号 + 可选 `licenseAttachmentUrl` 字段，包 2 无缝接入上传组件）。
- 短信通道实接（包 1 落地 `VerificationChannel` SPI 与真实 SMTP 邮件通道 + 控制台开发兜底通道，预留 `AliyunSmsVerificationChannel` 扩展点）。
- 分布式 Redis Lua 限流（包 1 沿用单机兼容存储并在接口层抽象 `PublicRateLimitStore`，包 6 统一切换 Redis Lua）。

---

## 2. 模块一：生产网关（Nginx）与前端 404 兜底

### 2.1 Nginx 统一修复（`deploy/nginx.conf` 与 `deploy/host-nginx.conf`）
现状核查：系统共有 **1 条 WebSocket**（`/api/ws/chat`）与 **5 条 SSE** 端点：
- `POST /api/ai/chat/stream`
- `GET /api/ai/agent-runs/{id}/events`
- `GET /api/alerts/stream`
- `POST /api/ai/exam-tutor/stream`
- `POST /api/ai/exam-tutor/public/stream`

此前 `deploy/nginx.conf` 漏配了后 4 条 SSE，`deploy/host-nginx.conf` 更是漏配了 `/api/ws/chat` 和后 4 条 SSE。

**改造设计**：
1. 在 `deploy/nginx.conf` 与 `deploy/host-nginx.conf` 中统一配置：
   - **WebSocket**：`location = /api/ws/chat`（`proxy_http_version 1.1`、`Upgrade`/`Connection "upgrade"`、`proxy_read_timeout 3600s`）。
   - **全部 SSE 路径**（使用精确正则 `location ~ ^/api/(ai/chat/stream|ai/agent-runs/[0-9]+/events|alerts/stream|ai/exam-tutor(/public)?/stream)$`）：
     - `proxy_http_version 1.1;`
     - `proxy_set_header Connection "";`
     - `proxy_buffering off;`
     - `proxy_cache off;`
     - `chunked_transfer_encoding on;`
     - `add_header X-Accel-Buffering no always;`
     - `proxy_read_timeout 300s;`（覆盖 120s Agent 异步流与 15s 心跳窗口，防止网关提前掐断）
2. 在 `deploy/nginx.conf` 补充静态交付与安全响应头：
   - 开启 `gzip on; gzip_min_length 1024; gzip_types text/plain text/css application/json application/javascript image/svg+xml;`；
   - `/assets/` 目录设置 `expires 365d; add_header Cache-Control "public, immutable";`；
   - `index.html` 设置 `add_header Cache-Control "no-cache";`；
   - 统一注入安全头：`X-Content-Type-Options: nosniff`、`X-Frame-Options: SAMEORIGIN`、`Referrer-Policy: strict-origin-when-cross-origin`、`Permissions-Policy: camera=(), geolocation=()`（不禁用 microphone 以保留语音相关扩展，且不影响高德地图）。
3. 后端在 [SecurityConfig.java](../../../springboot/src/main/java/com/jiakao/ydt/config/SecurityConfig.java) 同步显式开启 Spring Security 默认安全头（`X-Content-Type-Options`、`X-Frame-Options: SAMEORIGIN`、`Cache-Control`），确保开发态直连后端也有基础防护。

### 2.2 前端 404 兜底路由
- 新增轻量无依赖视图 `vue/src/views/NotFound.vue`（适配当前工作台浅/深色主题，提供「返回首页」与「返回我的工作台」按钮）。
- 在 [vue/src/router/routes.js](../../../vue/src/router/routes.js) 顶层路由末尾追加 `{ path: '/:pathMatch(.*)*', name: 'NotFound', component: () => import('@/views/NotFound.vue'), meta: { public: true } }`；**不改动 `appChildRoutes` 的 4 组连续顺序**。

---

## 3. 模块二：驾校/教练入驻审核与邀请码机制

### 3.1 数据库设计（Additive-Only）
在 `V20261230` 中：
1. `sys_school` 追加可空列：
   - `audit_status varchar(24) NULL DEFAULT NULL COMMENT '入驻审核状态：PENDING_REVIEW/APPROVED/REJECTED，历史NULL视为APPROVED'`
   - `audit_remark varchar(255) NULL DEFAULT NULL COMMENT '审核备注或驳回原因'`
   - `audited_by bigint NULL DEFAULT NULL COMMENT '审核管理员userId'`
   - `audited_at datetime NULL DEFAULT NULL COMMENT '审核时间'`
2. `sys_coach` 追加可空列：
   - `audit_status varchar(24) NULL DEFAULT NULL COMMENT '入驻审核状态：PENDING_REVIEW/APPROVED/REJECTED，历史NULL视为APPROVED'`
   - `audit_remark varchar(255) NULL DEFAULT NULL`
   - `audited_by bigint NULL DEFAULT NULL`
   - `audited_at datetime NULL DEFAULT NULL`
   - `invited_by_code varchar(32) NULL DEFAULT NULL COMMENT '注册时使用的驾校邀请码'`
3. 新建 `sys_school_invite_code` 表（驾校教练邀请码）：
   - `id bigint PK AUTO_INCREMENT`
   - `school_id bigint NOT NULL`
   - `code varchar(32) NOT NULL`（`UNIQUE KEY uk_invite_code (code)`，如 8 位无歧义大写字母+数字，去除 `0/O/1/I`）
   - `max_uses int NOT NULL DEFAULT 20`
   - `used_count int NOT NULL DEFAULT 0`
   - `expires_at datetime NULL DEFAULT NULL`
   - `status tinyint NOT NULL DEFAULT 1`（`1=有效, 0=已作废`）
   - `created_by bigint NOT NULL`
   - `create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP`
   - 索引：`idx_school_status (school_id, status)`

### 3.2 注册与审批状态机
配置开关：`app.security.onboarding-audit-enabled: ${APP_SECURITY_ONBOARDING_AUDIT_ENABLED:true}`（默认开启）。

1. **驾校自助注册（`POST /api/auth/register/school`）**：
   - `RegisterSchoolRequest` 新增字段：`licenseNo`（经营许可证/统一社会信用代码，必填且长度 6–64，**不再用 `req.getName()` 填充**）、`contactName`（可选，默认 `shortName`）、`contactPhone`（可选，格式校验）、`email`（可选，非空时 `@Email` 校验，写入 `sys_user.email` 与 `sys_school.contact_email` 供审核通知与找回密码）。
   - 开启审核开关时：写入 `sys_user.status = 0`、`sys_school.status = 0`、`sys_school.audit_status = 'PENDING_REVIEW'`；**不发布 `ChatRelationshipEvent.schoolCreated`**，且不出现在任何公开驾校列表/榜单中。
   - 响应返回明确中文提示结构 `RegisterResultVO(boolean pendingReview, String message)`（返回 `R<RegisterResultVO>`，`data.pendingReview=true`、`data.message="驾校入驻申请已提交，请等待平台管理员审核通过后登录"`）。
   - **平台管理员审批**：
     - `GET /api/schools?auditStatus=PENDING_REVIEW`（扩展既有 `SchoolController.page` 可选筛选参数）；
     - `PUT /api/schools/{id}/audit`（`@PreAuthorize("hasRole('ADMIN')")`，入参 `{ decision: "APPROVE"|"REJECT", remark }`）：
       - 允许状态流转：`PENDING_REVIEW → APPROVED | REJECTED`，并允许误操作或线下复核后 `REJECTED → APPROVED`；
       - `APPROVE`：事务内将 `sys_school.status = 1`、`audit_status = 'APPROVED'`，关联 `sys_user.status = 1`，驱逐驾校公开缓存，并发布 `ChatRelationshipEvent.schoolCreated(schoolId)`；记录 `@AuditLog`；若已填邮箱则异步/静默尝试发送审核通过邮件（发信失败不回滚审批事务）。
       - `REJECT`：保持 `status = 0`，设 `audit_status = 'REJECTED'`、`audit_remark = remark`，记录 `@AuditLog`。
   - 管理员后台直接新建驾校（`POST /api/schools`）默认 `status = 1, audit_status = 'APPROVED'`（人工代建无需自审）。

2. **教练自助注册（`POST /api/auth/register/coach`）**：
   - `RegisterCoachRequest` 新增可选字段：`inviteCode`（驾校邀请码）、`licenseNo`（教练证号，可选）、`email`（可选，`@Email` 校验写入 `sys_user.email`）；`RegisterStudentRequest` 同步支持可选 `email` 字段，让三端新注册账号均可直接绑定找回密码邮箱。
   - **路径 A（提供有效邀请码）**：在事务内以 `SELECT ... FOR UPDATE` 锁定 `sys_school_invite_code` 行校验 `school_id` 匹配、`status == 1`、未过期且 `used_count < max_uses`；原子 `used_count + 1`，创建教练 `sys_user.status = 1`、`sys_coach.audit_status = 'APPROVED'`、`invited_by_code = code`，立即发布 `ChatRelationshipEvent.coachCreated(...)` 加入教练群；返回 `pendingReview = false`（前端可继续执行自动登录）。
   - **路径 B（未提供邀请码且审核开关开启）**：创建教练 `sys_user.status = 0`、`sys_coach.audit_status = 'PENDING_REVIEW'`，**绝不发布 `ChatRelationshipEvent.coachCreated`**（彻底杜绝未审核越权进群）；返回 `pendingReview = true` 与提示“教练入驻申请已提交，等待所属驾校或管理员审核通过后登录”。
   - **邀请码管理与教练审批接口**：
     - `GET /api/schools/invite-codes`、`POST /api/schools/invite-codes`、`PUT /api/schools/invite-codes/{id}/revoke`（`SCHOOL` 仅管理本校、`ADMIN` 可传 `schoolId`）；
     - `GET /api/users?roleCode=COACH&auditStatus=PENDING_REVIEW`（扩展既有 `UserController.page` 可选 `auditStatus` 过滤与展示字段，`SCHOOL` 仅看本校、`ADMIN` 看全平台）；
     - `PUT /api/users/coaches/{coachId}/audit`（`SCHOOL` 校验本校归属、`ADMIN` 全平台，入参 `{ decision: "APPROVE"|"REJECT", remark }`，允许 `PENDING_REVIEW → APPROVED | REJECTED` 及 `REJECTED → APPROVED`）：通过时将 `sys_user.status = 1`、`sys_coach.audit_status = 'APPROVED'` 并发布 `ChatRelationshipEvent.coachCreated(...)` 自动同步进教练群；驳回时记录原因。
   - **登录友好提示**：在 `AuthService.login` 中，**先校验密码匹配再区分审核状态**（防用户名枚举；密码错误统一返回 `401: "用户名或密码错误"`）。密码正确且 `status == 0` 时：查关联驾校/教练记录的 `audit_status`，为 `PENDING_REVIEW` 返回 `"您的入驻申请正在审核中，审核通过后即可登录"`；为 `REJECTED` 返回 `"您的入驻申请未通过审核" + (remark != null ? "：" + remark : "")`；否则返回 `"账号已被禁用，请联系管理员"`。

### 3.3 前端改造（严守 4 组菜单契约）
- `RegisterSchool.vue`：增加「经营许可证号 / 统一社会信用代码」输入框；提交后若 `pendingReview === true`，展示清晰的「提交成功，等待平台审核」状态卡，不再强制跳转自动登录。
- `RegisterCoach.vue`：增加可选「驾校邀请码（填写后可免审直接激活）」与「教练证号」输入框；填有效码仍自动登录，未填码展示「待驾校审核」状态卡。
- `views/admin/SchoolList.vue`（已在 `平台与治理` 组）：顶部增加状态筛选 Tab（全部 / 待审核 / 已驳回），对 `PENDING_REVIEW` 驾校显示「通过 / 驳回」按钮与审核备注弹窗。
- `views/admin/UserList.vue`（已在 `平台与治理` 组）：为 `SCHOOL` 与 `ADMIN` 增加「待审教练」筛选与「审核通过 / 驳回」操作，以及「驾校教练邀请码管理」抽屉（一键生成/复制/作废）。

---

## 4. 模块三：认证完整生命周期、QQ 邮箱 SMTP 找回密码与全站防爆破

### 4.1 主动登出与 Refresh Token 轮换机制
1. **数据库表 `sys_refresh_token`**（`V20261230`）：
   - `id bigint PK AUTO_INCREMENT`
   - `user_id bigint NOT NULL`
   - `family_id char(36) NOT NULL`（同一次登录的轮换家族，检测盗用重放）
   - `token_hash char(64) NOT NULL`（Opaque 32 字节随机串的 SHA-256，数据库永不存明文）
   - `expires_at datetime NOT NULL`（默认 `jwt.refresh-expire-days: 7`）
   - `revoked tinyint NOT NULL DEFAULT 0`
   - `replaced_by_hash char(64) NULL DEFAULT NULL`
   - `client_ip varchar(64) NULL DEFAULT NULL`
   - `create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP`
   - 唯一索引 `uk_refresh_token_hash (token_hash)`，索引 `idx_refresh_user_family (user_id, family_id)`、`idx_refresh_expires (expires_at)`。
2. **登录响应扩展（向后兼容）**：
   - `LoginResponse` 加性追加 `refreshToken`（可空），原 `token` 与 `user` 字段不变。
3. **新接口（`AuthController`）**：
   - `POST /api/auth/refresh`（`permitAll`，限流保护）：入参 `{ refreshToken }`。
     - 校验 `token_hash` 存在、未过期且所属 `sys_user.status == 1`；
     - **重放检测**：若命中已 `revoked = 1` 的旧 Refresh Token，立即将该 `family_id` 全部记录置为 `revoked = 1` 并递增用户 `token_version`，返回 `401`（防窃取重放）；
     - 合法则在同一事务内将旧 token 置 `revoked = 1`，签发新 `accessToken` + 新 `refreshToken`（同 `family_id`）。
   - `POST /api/auth/logout`（`@PreAuthorize("isAuthenticated()")`，入参可选 `{ refreshToken }`）：
     - 原子递增 `sys_user.token_version = COALESCE(token_version, 0) + 1`（立刻使所有在途 Access Token 在下一次 `JwtAuthFilter` 校验时失效）；
     - 若带 `refreshToken` 则吊销其 `family_id`，否则吊销该用户全部未吊销 Refresh Token；
     - 触发 IM WebSocket 立即踢线（复用已有 `ChatSessionEvictor`）。
   - **既有 `refreshLogin` 调用方闭环**：
     - `UserProfileCommandService.changeMyPassword`（递增 `token_version` 后）：必须同步吊销该用户全部既有 Refresh Token 并签发全新 `(accessToken, refreshToken)`，堵住改密前被窃取 Refresh Token 仍可换新令牌的缺口；
     - `StudentPortalService.enroll`（绑定驾校变更 `schoolId` 后）：同步签发含新 `schoolId` 的 `(accessToken, refreshToken)`。
   - **前端全链路无感续签（共享 `vue/src/api/authSession.js` + `request.js` + `router/index.js` + SSE）**：
     - `userStore` 同时持久化 `ydt_refresh_token`（旧客户端无 `ydt_refresh_token` 时保持原有 `user.test.js` 行为：过期 JWT 立即清理不发无效请求）；
     - 抽取共享单飞模块 `vue/src/api/authSession.js` 提供 `ensureFreshAccessToken()`：
       1. **`request.js`**：发请求前若 Access Token 过期但存在 `refreshToken`，或收到 `code === 401` 且存在 `refreshToken`（排除 `/auth/refresh`、`/auth/login`），走单飞刷新后重放原请求；刷新失败再统一 `clearAuth()` 并跳转登录页；
       2. **`router/index.js` 冷启动恢复**：进入需鉴权路由时，若 `store.token` 缺失/过期但本地存在 `ydt_refresh_token`，先调用 `ensureFreshAccessToken()` 静默恢复后再加载 profile，实现真正的 7 天冷刷新不掉线；
       3. **直连 `fetch` 的 SSE 客户端**（`vue/src/api/ai.js`、`vue/src/api/alerts.js`）：发起流式请求前先经 `ensureFreshAccessToken()` 保障令牌有效，再携带 `Bearer` 发起连接；
     - 主动退出时先调用 `POST /auth/logout`（携带 `refreshToken`，网络异常静默容错），再清理本地双令牌与状态。

### 4.2 纯 SVG 无字体图形验证码 & 登录防爆破锁定
1. **为什么不用 `java.awt`**：生产镜像 `eclipse-temurin:17-jre` 精简容器中可能缺少系统字体库导致 `FontConfiguration` NPE。采用**纯 Java 生成带随机旋转/噪点/干扰线的内联 SVG 算术验证码**（如 `7 + 5 = ?` 或 4 位矢量数字），零外部依赖、Windows/Linux 100% 一致。
2. **接口**：`GET /api/auth/captcha`（`permitAll`，IP 限流），返回 `{ captchaId, svgDataUri, expireSeconds: 180 }`；答案存入 `SecurityStateStore`（Redis 可用走 Redis TTL，否则走有界内存 TTL Map，消费一次即销毁防重放）。
3. **渐进式防爆破策略与严格 ADR-0002 错误码契约**：
   - 配置开关：`app.security.login-protection-enabled: ${APP_SECURITY_LOGIN_PROTECTION_ENABLED:true}`；
   - 保持 ADR-0002 严格信封形态（错误响应 `R.data == null`），在 `ResultCode` 中新增两个明确业务状态码：
     - **`4011` (`CAPTCHA_REQUIRED`)**：需要填写或重新输入图形验证码；
     - **`423` (`ACCOUNT_LOCKED`)**：连续登录失败过多触发临时锁定；
     （均不占用 `401`，避免触发 `request.js` 的 3 秒登出跳转与 `UNAUTHORIZED_TOAST_COOLDOWN_MS` 副作用！）
   - **计数与锁定维度**：
     - 验证码触发维度：按 `username` 累计连续失败 **>= 3 次**后，后续登录（不论来源 IP）必须携带有效 `captchaId` + `captchaCode`，未携带或错误即返回 `4011`（`Login.vue` 收到 `code === 4011` 自动展开并刷新 SVG 验证码）；
     - 临时锁定维度：严格按 **`(username, clientIp)`** 联合键统计连续失败 **>= 5 次**，锁定 **15 分钟**并返回 `423`（防止远程攻击者跨 IP 恶意 DoS 锁死 `admin` 账号）；登录成功自动清零对应计数。

### 4.3 `VerificationChannel` SPI 与 QQ 邮箱真实 SMTP 找回密码
1. **SPI 抽象**（位于 `com.jiakao.ydt.security.verify`）：
   - 接口 `VerificationChannel`：`String channelType()`、`boolean isReady()`、`void sendCode(VerificationMessage msg)`。
   - **默认真实通道 `SmtpEmailVerificationChannel`**：基于 `spring-boot-starter-mail` 的 `JavaMailSender`，内置清晰中文 HTML 邮件模板（含验证码、5 分钟有效期与防钓鱼提示）；支持 QQ 邮箱（`smtp.qq.com:465` SSL）、163 邮箱或任意企业 SMTP。
   - **零配置安全兜底 `DevLogVerificationChannel`**：当 `spring.mail.username` / `spring.mail.password` 未配置时自动启用，在服务端日志输出脱敏目标邮箱与验证码（生产可通过 `app.mail.allow-dev-fallback=false` 强制禁用兜底），保证未配密钥时本地与 CI 完整可跑。
   - **预留短信扩展 `AliyunSmsVerificationChannel`**：定义完整 SPI 配置类与骨架，商用采购企业短信签名后直接启用。
2. **找回密码业务流（`AuthController` + `PasswordResetService`）**：
   - `POST /api/auth/password/reset-code`（`permitAll`，严格限流：同一邮箱 60 秒 1 次冷却、同一 IP 每小时上限 10 次）：
     - 入参：`{ username, email, captchaId, captchaCode }`（发验证码前必须通过图形验证码，防恶意刷邮件接口！）；
     - 校验用户存在、账号未禁用且该用户绑定邮箱与入参一致；不匹配时返回明确中文业务错误 `400: "账号或绑定邮箱不匹配，请核对后重试"`（不泄露真实绑定邮箱地址；前置 SVG 验证码 + 严格频控已阻断枚举探测）；
     - 生成 6 位 `SecureRandom` 数字验证码，仅存 SHA-256 哈希到 `SecurityStateStore`（5 分钟 TTL，最多错误尝试 5 次即作废），调用 `VerificationChannel.sendCode(...)`。
   - `POST /api/auth/password/reset`（`permitAll`，IP 限流）：
     - 入参：`{ username, email, code, newPassword }`（本新增重置入口强制密码强度 **≥ 8 位且同时包含字母与数字**；既有注册与改密接口继续兼容原有 ≥ 6 位规则以保既有大量测试不回归，前端 UI 提示建议 8 位以上强密码）；
     - 校验验证码哈希无误后立即销毁验证码，BCrypt 更新密码，原子递增 `sys_user.token_version + 1` 并吊销全部 Refresh Token，记录 `@AuditLog`。
3. **前端页面**：
   - 在 `Login.vue` 增加「忘记密码？」入口，弹窗/抽屉内完成「账号 + 绑定邮箱 + SVG 图形验证码 → 获取邮箱验证码（60 秒倒计时）→ 设置新密码」，并提示用户如未绑定邮箱可先在左下角个人资料中绑定或联系驾校/管理员重置。
4. **QQ 邮箱配置文档**：
   - 在 `.env.example` 与 `application.yml` 中清晰列出 `MAIL_HOST=smtp.qq.com`、`MAIL_PORT=465`、`MAIL_USERNAME`、`MAIL_PASSWORD`（16 位授权码）、`MAIL_SSL_ENABLED=true`。

### 4.4 非 AI 公共接口统一限流（`PublicRateLimitGuard`）
补齐之前只有 `AiRequestGuard` 的盲区：
- 新增 `com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard`（内部依赖可替换的 `RateLimitCounterStore` 接口，包 1 默认有界内存实现、包 6 无缝换 Redis Lua），覆盖：
  - `/auth/login`（IP 维度 30 次/分）
  - `/auth/register/*`（IP 维度 10 次/10 分）
  - `/auth/captcha`（IP 维度 30 次/分）
  - `/auth/password/reset-code`（IP 10 次/时 + 邮箱 1 次/60 秒）
  - `/auth/refresh`（IP 30 次/分）
  - `/chat/guest/session` & `/chat/conversations/guest-inquiry`（IP 20 次/分）
  - `/feedback` 提交（用户 10 次/10 分）
- 客户端 IP 提取统一复用 `ChatIdentityResolver.extractClientIp`（仅信任私网反向代理头，不盲信伪造 `X-Forwarded-For`）。

---

## 5. 模块四：敏感 PII 加密存储、通用操作审计与内容安全风控

### 5.1 身份证号 AES-256-GCM 密文落库（100% 向后兼容）
现状陷阱：`sys_student.id_card_no` 与 `biz_enrollment.id_card` 均为 `varchar(32)`，无法直接容纳 Base64 密文（~90 字符）。

**Additive-Only 方案（零破坏、零数据丢失）**：
1. 在 `V20261230` 中为 `sys_student` 与 `biz_enrollment` 各自追加 3 个可空列：
   - `id_card_cipher varchar(255) NULL DEFAULT NULL COMMENT 'AES-256-GCM 密文（ENC:v1:<iv>:<cipher>）'`
   - `id_card_hash char(64) NULL DEFAULT NULL COMMENT 'HMAC-SHA256 盲索引（供精确查重）'`
   - `id_card_masked varchar(32) NULL DEFAULT NULL COMMENT '脱敏展示串（沿用 AuthService.maskIdCard 既有前4后4规则，如 1101**********123X）'`
   - 追加非唯一索引 `idx_student_id_card_hash (id_card_hash)` 与 `idx_enrollment_id_card_hash (id_card_hash)`。
2. 新增 `com.jiakao.ydt.security.crypto.PiiCryptoService`（复用与 `AgentModelConfigCrypto` 相同的 AES-256-GCM + AAD + HMAC-SHA256 实现，脱敏规则与 `AuthService.maskIdCard` 统一为**前 4 后 4**）：
   - 密钥解析顺序：`app.security.pii-master-key`（环境变量 `APP_PII_MASTER_KEY`）→ 回退 `ai.agent.model.master-key`（`AI_AGENT_CONFIG_MASTER_KEY`）；若两者皆空，开发环境仅存 `id_card_masked` 与警告日志（生产可通过 `app.security.pii-require-master-key=true` fail-fast）。
   - **写入行为**：所有涉及身份证写入的入口（`EnrollmentController.create`、`StudentPortalService.enroll`、`UserProfileCommandService.updateMyProfile`、`UserCommandService.createStudent`）统一调用 `PiiCryptoService`：写入 `id_card_cipher`、`id_card_hash`、`id_card_masked`，同时将旧列 `id_card` / `id_card_no` 写为 `id_card_masked`（确保数据库与历史只读查询均不再暴露明文身份证！）。
   - **读取行为**：接口返回统一输出脱敏值 `idCardMasked`（如 `1101**********123X`），兼容历史明文行（若 `id_card_masked` 为空则实时对旧列脱敏返回）。
   - **存量安全测试同步更新规则**：`UserProfileCommandServiceTest`、`StudentPortalServiceTest` 与 `AuthRegisterSecurityTest` 中明确断言旧不安全行为（旧列落明文身份证、注册驾校不填 `licenseNo`）的断言，须在包 1 中同步更新为验证新安全契约（严禁删除测试）。
   - **历史数据平滑迁移接口**：为管理员提供受保护的幂等批处理工具方法/端点 `POST /api/admin/security/backfill-pii`（单次最多处理 500 行，将存量明文身份证加密迁移到 `id_card_cipher` 并将旧列覆写为脱敏值，记录审计日志）。

### 5.2 通用操作审计日志（`sys_audit_log`）
1. **建表 `sys_audit_log`**（`V20261230`）：
   - `id bigint PK AUTO_INCREMENT`
   - `operator_user_id bigint NULL`、`operator_username varchar(64) NULL`、`operator_role varchar(32) NULL`、`operator_school_id bigint NULL`
   - `module varchar(32) NOT NULL`（`AUTH / SCHOOL / USER / EXAM / QUESTION / MODEL_CONFIG / REPORT / MODERATION`）
   - `action varchar(64) NOT NULL`（如 `SCHOOL_AUDIT_APPROVE`、`COACH_AUDIT_APPROVE`、`USER_STATUS_CHANGE`、`EXAM_RESULT_UPDATE`、`QUESTION_DELETE`、`REPORT_EXPORT`、`PASSWORD_RESET`）
   - `resource_type varchar(32) NULL`、`resource_id varchar(64) NULL`
   - `summary varchar(512) NULL`（写入前强制经 `RoleAgentSensitiveDataPolicy.redactModelText` 脱敏，严禁密码/密钥/完整身份证进入审计日志）
   - `result varchar(16) NOT NULL`（`SUCCESS / FAILED`）
   - `error_message varchar(255) NULL`
   - `client_ip varchar(64) NULL`
   - `create_time datetime NOT NULL DEFAULT CURRENT_TIMESTAMP`
   - 索引：`idx_audit_time (create_time DESC)`、`idx_audit_module_action (module, action, create_time DESC)`、`idx_audit_operator (operator_user_id, create_time DESC)`、`idx_audit_school (operator_school_id, create_time DESC)`。
2. **采集方式（零新增 AspectJ 依赖）**：定义 `@AuditLog(module = ..., action = ..., resourceType = ...)` 注解，利用类路径已有的 `spring-aop` 编程式装配 `DefaultPointcutAdvisor` + `AnnotationMatchingPointcut(null, AuditLog.class, true)` + `AuditLogMethodInterceptor`（顺序置于 `@Transactional` 外层，落库采用独立 `REQUIRES_NEW` 事务，保证业务异常回滚时失败审计仍留痕，且审计落库异常绝不反拖业务主流程）。
3. **必须覆盖的 10 个敏感写入口**：驾校审核、教练审核、教练邀请码创建/作废、用户启停/改角色、报考结果修改（尤其是改为 `PASSED`/`FAILED`）、题库删除/批量修改、Agent 模型配置变更、报表 Excel 导出、密码重置、内容举报处置。
4. **查询与前端入口**：
   - `GET /api/audit-logs`（`ADMIN` 看全平台、`SCHOOL` 仅看本校 `operator_school_id = su.schoolId`；支持按模块、操作人、时间范围、结果分页筛选）；
   - 前端新增 `/app/audit-logs`（「审计与风控」，图标 `ShieldCheck`，归入 **`平台与治理`** 组，角色 `['ADMIN', 'SCHOOL']`，严格保持 4 组菜单契约）：
     - `ADMIN` 可见双 Tab：**「操作审计日志」** + **「内容举报处理」**（全量可处置）；
     - `SCHOOL` 可见双 Tab：**「操作审计日志」**（仅本校）+ **「本校内容举报」**（仅只读查看 `target_school_id = su.schoolId` 的举报与平台处置进展，**禁止驾校端自行隐藏评价**以防刷评删差评）。

### 5.3 内容安全审核中间件与举报闭环
1. **统一内容审核服务 `ContentModerationService`**（位于 `com.jiakao.ydt.security.moderation`）：
   - 内置驾培行业风险词典与正则引擎（可配置扩展 `app.moderation.extra-blocked-words`）：
     - **反欺诈/违规引流类（默认硬拦截 `BLOCK`）**：“包过费”、“代考”、“买卖驾照”、“内部关系免考”、“加微信私下转账”、“卖答案”；
     - **辱骂/涉黄涉暴敏感词（默认 `BLOCK`）**；
     - **联系方式防私下引流提示（在公开评价中拦截外露微信号/手机号，IM 内允许正常联系但拦截诈骗话术）**。
   - 接入 3 个写路径：`StudentPortalService.submitReview`（评价内容）、`ChatMessageService.sendMessage`（IM 文本消息）、`PlatformFeedbackService.create`（平台反馈正文）。
   - 被拦截时抛出明确中文 `BusinessException(400, "内容包含违规或风险词汇（如包过/代考/违规引流等），请修改后重新提交")`，并在必要时写 `sys_audit_log`。
2. **用户举报与管理员处置闭环（`biz_content_report`）**：
   - 建表 `biz_content_report`（`V20261230`）：`id`, `reporter_user_id`, `target_type`（`REVIEW / CHAT_MESSAGE`）, `target_id`, `target_school_id`, `reason_code`（`FRAUD_SOLICITATION / ABUSE / SPAM / FALSE_INFO / OTHER`）, `detail`, `content_snapshot`, `status`（`PENDING / RESOLVED_HIDDEN / REJECTED`）, `handler_user_id`, `handle_remark`, `handled_at`, `create_time`。
   - **评价屏蔽全口径一致性**：`biz_review` 追加 `hidden tinyint NOT NULL DEFAULT 0 COMMENT '是否因违规被管理员屏蔽'`；当管理员处置为 `RESOLVED_HIDDEN` 时：
     - 将 `biz_review.hidden = 1`，驱逐 `REVIEWS_PUBLIC_RECENT` / `SCHOOLS_PUBLIC_RANKINGS` / `SCHOOLS_PUBLIC_DETAIL` / `COACHES_PUBLIC_RANKINGS` 缓存并异步触发对应驾校/教练 `ReviewInsight` 刷新；
     - 所有评价展示与聚合查询统一加 `hidden = 0` 条件：`ReviewQueryService`、`ReviewInsightService`、`SysSchoolMapper.selectSchoolPublicRankings`、`SysCoachMapper.selectCoachPublicRankings`/`selectCoachesBySchool`、`BizReviewMapper.avgSchoolStars`/`countSchoolReviews`、`ReviewTrendService` 以及角色 Agent 统计 Mapper（`SchoolCoachQualityMapper`、`RoleAgentFactMapper`）；
     - 保留 `BizReviewMapper.countByStudentUserId` 与 `uk_student_user` 不变，防止违规评价被屏蔽后学员恶意重复刷评。
   - **IM 消息屏蔽处置语义（零额外 DDL）**：当 `target_type = CHAT_MESSAGE` 被管理员处置为 `RESOLVED_HIDDEN` 时，原文已固化于 `biz_content_report.content_snapshot` 留证；在事务内将 `biz_chat_message.recalled = 1`、`is_pinned_essence = 0` 并通过 `ChatRealtimeBroadcaster` 广播 `MSG_RECALLED` 事件，在线会话立即同步隐藏该违规消息。
   - 接口：`POST /api/moderation/reports`（登录用户举报评价或 IM 消息）、`GET /api/moderation/reports`（`ADMIN` 查全量、`SCHOOL` 仅只读查本校 `target_school_id`）、`PUT /api/moderation/reports/{id}/handle`（仅 `ADMIN` 可处置，同步写 `sys_audit_log`）。

---

## 6. 模块五：GitHub Actions CI 自动化门禁

新增 `.github/workflows/ci.yml`，在 `push`（`main` 及 `feat/**`、`fix/**`、`refactor/**`）与 `pull_request` 触发：
1. **Job 1 `backend-test`**：JDK 17 + Maven 缓存，执行 `mvn -B test`（不依赖本机 `.tools/maven-settings.xml`，使用标准 Maven Central）与 `mvn -B package -DskipTests`，校验打包 JAR 内包含全部 `V*.sql` 且 `0` 份 `R*.sql`。
2. **Job 2 `frontend-test-build`**：Node 20 + npm 缓存，执行 `npm ci`、`npm test`、`npm run build`。
3. **Job 3 `migration-hygiene`**：校验 `database/migrations/` 下每一份新增 `V202612*.sql` 都有对应可回滚 `R*.sql`，以及 `deploy/nginx.conf`、`deploy/host-nginx.conf` 语法与 SSE 路径配置校验。

---

## 7. 关键设计决策说明（区分负责人决策与架构师裁定）

- **已由负责人明确拍板**：
  - 采用路线一（6 包渐进式商用演进），先落地包 1；
  - 外部服务采用方案 A（SPI + 零付费真实可跑默认实现 + 云厂商即插即用），邮件验证码由系统真实对接 QQ 邮箱 SMTP（配授权码即实发，未配时安全日志兜底）；
  - 移动端采用 Vue 3 工程内深度 H5 响应式 + PWA；
  - 包 3 支付宝采用「平台统一收款 + 校级虚拟分账台账」与「双通道兼容：保留免费报名建档 + 选班下单支付回调自动建档」；
  - 全部开发与自动化测试由 AI 自主完成，负责人仅在实测真实发信/支付时填写本地环境变量。
- **架构师裁定（经独立审校收敛，请审阅确认，有异议可随时调整）**：
  1. **严守 ADR-0002 信封与防 DoS 锁定**：新增 `4011`（需图形验证码）与 `423`（登录临时锁定）业务码保持 `R.data == null`；按 `username` 连续错 3 次触发 SVG 验证码、严格按 `(username, clientIp)` 错 5 次锁 15 分钟防止远程锁死管理员；
  2. **无感续签全链路贯通**：通过共享 `authSession.js` 覆盖 Axios、冷启动路由守卫和 `fetch` SSE 客户端，并在 `changeMyPassword` 吊销旧 Refresh Token 防会话劫持；
  3. **零 AspectJ 依赖**：`@AuditLog` 使用类路径已有 `spring-aop` 编程式 `PointcutAdvisor` + `MethodInterceptor`，严控后端仅增 `spring-boot-starter-mail`；
  4. **身份证 4+4 脱敏与加性加密**：统一沿用 `AuthService.maskIdCard` 既有前 4 后 4 规则，新增 `id_card_cipher`/`id_card_hash`/`id_card_masked` 三列 + 旧列覆写脱敏值，并同步更新断言旧不安全行为的存量单测（不删测试）；
  5. **审核与举报权限边界**：允许 `REJECTED → APPROVED` 人工复核放行；注册接口增加可选 `email`；`SCHOOL` 在 `/app/audit-logs` 仅可只读查看本校举报、不可擅自删藏差评；`ADMIN` 处置 `CHAT_MESSAGE` 违规时置 `recalled = 1` + 清精华 + WS 广播即时生效，处置 `REVIEW` 违规时在全部榜单/评分/趋势/Agent 口径同步隐藏；
  6. **密码复杂度兼容边界**：`>= 8` 位含字母数字仅作用于新增的 `POST /auth/password/reset`，保留既有注册/改密 `>= 6` 位兼容以防历史测试大面积震荡。
- **留给实现阶段自主决定的细节**：
  - SVG 验证码字体矢量路径与噪点密度；
  - `AuditLogAspect` 的 SpEL 摘要提取细节；
  - 词典初始词条的组织文件位置（classpath JSON/TXT）及前端抽屉样式细节。

---

## 8. 包 1 验收标准（AC 清单）

| 编号 | 验收维度 | 通过条件 |
| --- | --- | --- |
| `AC-S1-01` | Nginx 网关与 404 | `deploy/nginx.conf` 与 `deploy/host-nginx.conf` 覆盖全部 1 条 WS + 5 条 SSE 路由（关缓冲、拉长超时）、含 gzip/缓存/安全头；访问未知前端路由展示 `NotFound.vue` 且不破坏 `MainLayout.test.js` 4 组菜单契约 |
| `AC-S1-02` | 驾校入驻审核 | 自助注册驾校强制填写 `licenseNo`，创建后 `status=0`、`audit_status=PENDING_REVIEW`、不可登录、不入公开榜、不建群；管理员审批通过后自动生效、可登录、进公开榜并触发建群；驳回后登录明确展示驳回原因 |
| `AC-S1-03` | 教练审核与邀请码 | 教练无邀请码注册进入 `PENDING_REVIEW`，绝不入教练群；驾校/管理员审批通过后激活并自动同步入群；使用有效驾校邀请码注册原子扣减可用次数并免审直接激活入群，过期/作废/超次邀请码被拒绝 |
| `AC-S1-04` | 主动登出与 Refresh 轮换 | `POST /auth/logout` 递增 `token_version` 并吊销 Refresh Token，旧 Access Token 立即被 `JwtAuthFilter` 拒绝；`POST /auth/refresh` 实现单次轮换与重放检测（重用已失效 Refresh Token 会吊销整条登录家族并踢线）；前端实现单飞无感续签 |
| `AC-S1-05` | SVG 验证码与防爆破 | `GET /auth/captcha` 返回纯 SVG 验证码（零 AWT 字体依赖）；连续输错 3 次强制校验验证码，连续输错 5 次锁定 15 分钟，登录成功清零计数 |
| `AC-S1-06` | QQ 邮箱 SMTP 找回密码 | 配置 SMTP 时真实调用 `JavaMailSender` 发信，未配置时平滑走 `DevLogVerificationChannel`；发码前强制图形验证码 + 60 秒冷却 + 5 分钟 TTL；重置密码后递增 `token_version` 并吊销旧会话 |
| `AC-S1-07` | 非 AI 公共接口限流 | 登录/注册/验证码/发码/刷新/游客 IM/反馈接口均受 `PublicRateLimitGuard` 保护，超限返回明确中文 429/400 提示且使用可信代理 IP 解析 |
| `AC-S1-08` | 身份证 AES-GCM 加密 | 新写入 `sys_student` 与 `biz_enrollment` 的身份证落入 `id_card_cipher`（AES-256-GCM+AAD）、`id_card_hash`（HMAC-SHA256）、`id_card_masked`，旧列仅存脱敏值；兼容读取历史明文行；管理员可触发幂等回填迁移 |
| `AC-S1-09` | 通用操作审计日志 | 10 类敏感写操作全部写入 `sys_audit_log`（含脱敏摘要、结果与 IP），审计失败不拖垮业务；管理员查全量、驾校仅查本校 |
| `AC-S1-10` | 内容安全与举报闭环 | 评价/IM/反馈拦截“包过/代考/私下微信转账”等违规词；支持举报评价/IM 消息、管理员处置并屏蔽违规评价（同步在公开评价列表与口碑洞察中隐藏） |
| `AC-S1-11` | 数据库迁移零漂移 | `V20261230` 与 `R20261230` 在真实 MySQL 8 隔离库通过 21 版本全链正向 + 回滚重放零漂移验证，且本地库同步至 `V20261230` |
| `AC-S1-12` | CI 与全量回归 | 新增 `.github/workflows/ci.yml`；全量后端测试、前端 Vitest、Vite Build 与 JAR 打包全绿，既有锁定契约测试 0 回归 |
