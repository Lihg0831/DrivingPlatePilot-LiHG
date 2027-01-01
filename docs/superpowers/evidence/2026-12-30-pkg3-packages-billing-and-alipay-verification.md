# 商用 SaaS 演进 · 包 3（班型套餐、学费账单与支付宝全链路支付闭环）验收证据

| 项目 | 记录 |
|---|---|
| 验收日期 | 2026-12-30（详细设计、分轨实现、Gate 2 审计与 Challenger 加固、真实 Edge E2E 与全门禁验收同日收官） |
| 总路线图 | `docs/superpowers/specs/2026-12-28-saas-commercial-evolution-roadmap.md` |
| 设计规格 | `docs/superpowers/specs/2026-12-30-pkg3-packages-billing-and-alipay-design.md` |
| 开发分支 | `feat/pkg3-packages-billing-and-alipay`（先同步 `git push origin main post-saas-pkg2`，包 3 终审 `--no-ff` 合入 `main` 后打锚点标签 `post-saas-pkg3`） |
| 数据库迁移 | **1 份加性迁移**：`database/migrations/V20261232__saas_pkg3_packages_billing_and_alipay.sql` 与配对回滚 `R20261232__saas_pkg3_packages_billing_and_alipay.sql`（新建 `biz_training_package`、`biz_agreement_template`、`biz_tuition_order`、`biz_tuition_bill`、`biz_payment_transaction`、`biz_training_agreement`、`biz_refund_request`、`biz_school_ledger` 共 **8 张 `utf8mb4_unicode_ci` 无外键表**；为 `biz_enrollment` 追加加性列 `order_id`、`package_name` 与索引 `idx_enrollment_order`；严守 `biz_review.uk_student_user` 零触碰；Flyway 链扩展至 **23 份 `V*.sql`**，本地 `jiakao_yidiantong` 已同步至 `v20261232`） |
| 依赖变更 | `springboot/pom.xml` 严格仅新增 `com.alipay.sdk:alipay-sdk-java:4.38.157.ALL`（显式排除 `commons-logging:commons-logging` 与 `com.squareup.okhttp3:okhttp`，确保零干扰 Boot 3.5.16 `spring-jcl` 与 `okhttp:4.12.0`）；`vue/package.json` 与 `vue/package-lock.json` **0 新增依赖**（0 diff） |
| **最终验收结论** | **PASS（`AC-S3-01`–`AC-S3-12` 全 12 项验收通过；后端全量 1946 tests 0F/0E/23 外部跳过；MySQL 8.0.46 隔离库 23 版本全链、本地零漂移与 `V20261232`/`R20261232` 正反向重放 14/14 PASS；打包 JAR 精确含 23 份 `V*.sql` 与 0 份 `R*.sql`；前端全量 129 文件 / 1395 tests 与 Vite 4900 模块生产构建全绿；真实 Microsoft Edge `1280×800` 五角色端到端链路 0 控制台报错 / 0 未捕获异常 / 0 HTTP 4xx/5xx 全绿）** |

---

## 1. 验收标准逐项核对（`AC-S3-01`–`AC-S3-12`）

| AC 编号 | 交付内容与核验要点 | 关键文件与测试 | 结论 |
|---|---|---|---|
| **AC-S3-01** | 包 2 已由 `git push origin main post-saas-pkg2` 同步远端；包 3 在独立分支 `feat/pkg3-packages-billing-and-alipay` 推进开发，全部门禁通过并落盘证据与更新 `AGENTS.md`/`CODEBUDDY.md` 后，`--no-ff` 合并 `main` 并打标 `post-saas-pkg3` 推送 `origin`。 | `AGENTS.md`、`CODEBUDDY.md`、`docs/superpowers/specs/2026-12-30-pkg3-packages-billing-and-alipay-design.md` | **PASS** |
| **AC-S3-02** | `V20261232` 与 `R20261232` 在真实 MySQL 8.0.46 隔离库完成 23 版本全链正向迁移、8 张新表 `utf8mb4_unicode_ci` 与 `biz_enrollment` 2 列加性扩展核验、`R20261232` 回滚零漂移及重放零漂移演练（14/14 PASS）；本地开发库 `jiakao_yidiantong` 已同步至 `v20261232` 且与全新空库 23 版本全链零模式漂移；打包 JAR 精确含 23 份 `V*.sql` / 0 份 `R*.sql`。 | `V20261232__saas_pkg3_packages_billing_and_alipay.sql`、`R20261232__saas_pkg3_packages_billing_and_alipay.sql`、`FlywayBaselineSchemaContractTest`（4/4）、`FlywayMySqlIntegrationTest`（10/10）、`Pkg3MigrationContractTest` | **PASS** |
| **AC-S3-03** | `TrainingPackageService`/`TrainingPackageController` 交付班型套餐配置（C1/C2、全款与 2–6 期分期计划比例和精确等于 `1.0000`、`RoundingMode.DOWN` 精确到分且末期吸收尾差确保账单之和 100% 等于订单总价）、状态启停与逻辑删除；各期 `biz_tuition_bill` 独立发起支付与对账且严格按期次顺序支付（`phaseNo > 1` 需前一期 `PAID`）。 | `BizTrainingPackage.java`、`TrainingPackageService.java`、`TrainingPackageController.java`、`TrainingPackageAndAgreementTest`、`TuitionOrderCheckoutTest` | **PASS** |
| **AC-S3-04** | 双通道报名完全兼容：原有 `POST /api/student/enroll` 免费门户报名（`StudentPortalService.enroll` 保留全部 4 个既有构造器）与人工线索录入 `POST /api/enrollments` 100% 保留；付费下单仅创建 `PENDING_PAY` 订单不提前改写学籍，仅在 `PaymentSettlementService.confirmPaymentSucceeded` 支付确认后幂等绑定 `sys_student`/`sys_user`、生成 `APPROVED` `biz_enrollment`（带 `order_id`/`package_name` + `PiiCryptoService` 加密脱敏）、发布 `StudentCoachAssignedEvent` 同步 IM 群并自动关闭同用户其余未付 `PENDING_PAY` 订单；支持未付取消（`paidAmount > 0` 拒绝取消）。 | `TuitionOrderService.java`、`PaymentSettlementService.java`、`StudentPortalService.java`、`BizEnrollment.java`、`TuitionOrderCheckoutTest`、`PaymentSettlementAndAutoEnrollTest`、`StudentPortalServiceTest` | **PASS** |
| **AC-S3-05** | `TrainingAgreementService`/`TrainingAgreementController` 交付结构化电子培训协议模板管理与下单不可变快照签署（版本号、签署时间、双方脱敏信息与 SHA-256 摘要）；保存与渲染剥离 `<script>`/`<iframe>`/`on*=`/`javascript:`/`data:` 并对动态字段 `HtmlUtils.htmlEscape`；归档至 `ObjectStorageService` + `sys_media_file`（`biz_scope="AGREEMENT_DOC"`、`PRIVATE`）；`MediaStorageService` 显式禁止通过 `/api/files/private/{fileId}` 内联访问 `AGREEMENT_DOC`，仅允许经 `GET /api/agreements/{id}`（`<iframe :srcdoc="..." sandbox="">` + 纯 CSS 打印）与 `GET /api/agreements/{id}/archive`（`Content-Disposition: attachment` + `nosniff`）安全下载。 | `TrainingAgreementService.java`、`TrainingAgreementController.java`、`MediaStorageService.java`、`AgreementPreviewDialog.vue`、`TrainingPackageAndAgreementTest`、`Pkg3EdgeCaseChallengerTest` | **PASS** |
| **AC-S3-06** | 交付 `PaymentGateway` SPI 与 `PaymentGatewayRouter`（`auto`/`alipay`/`mock`）：集成 `com.alipay.sdk:alipay-sdk-java:4.38.157.ALL`（排除 `commons-logging` & `okhttp`，零冲突兼容 Boot 3.5.16 与 DashScope OkHttp 4.12.0），通过 `ALIPAY_APP_ID`/`ALIPAY_PRIVATE_KEY`/`ALIPAY_PUBLIC_KEY`/`ALIPAY_GATEWAY_URL` 4 项配置实现沙箱默认与一键切生产（校验 `https://` 与禁私网 SSRF）；未配密钥时自动降级 `LocalSandboxMockPaymentGateway` 并交付签名 `/mock-cashier` 收银台（`isMockActive()` 且 `LOCAL_MOCK` 双重门禁防绕过）。 | `PaymentProperties.java`、`PaymentGateway.java`、`PaymentGatewayRouter.java`、`AlipaySdkPaymentGateway.java`、`LocalSandboxMockPaymentGateway.java`、`MockCashier.vue`、`PaymentGatewayAndAlipayTest`、`Pkg3EdgeCaseChallengerTest` | **PASS** |
| **AC-S3-07** | 支持 `PC_PAGE`（`alipay.trade.page.pay`）与 `WAP_H5`（`alipay.trade.wap.pay`）发起（`time_expire` 仅 `PENDING_PAY && phaseNo == 1` 受下单超时上限约束，分期 2+ 期使用单次 30m）；`POST /api/payments/alipay/notify` 强验 RSA2 签名与 `app_id`/实收金额，严守 `order -> bill -> tx` 规范行锁顺序防死锁/防并发双付，重放回调幂等返回不重复入账/建档，并拦截已付/关单/跨校冲突异常付款自动生成待审退款单；返回 `text/plain` `success`/`failure`。 | `PaymentController.java`、`PaymentCallbackService.java`、`PaymentSettlementService.java`、`SecurityConfig.java`、`PaymentSettlementAndAutoEnrollTest`、`Pkg3EdgeCaseChallengerTest` | **PASS** |
| **AC-S3-08** | `PaymentReconcileScheduler`（Java 默认 `reconcile-enabled=false` 保护单测纯净，`application.yml` 开启）与 `PaymentReconcileService` 定时扫描挂起交易并调用 `PaymentGateway.queryTrade` 补单（`COMPENSATED`）或关闭过期未付订单；提供 `POST /api/billing/orders/{orderNo}/sync-status` 与管理员 `POST /api/billing/admin/reconcile`；前端 `MockCashier.vue` 与 `BillingCenter.vue` 在回跳/建档后主动调用 `ensureFreshAccessToken({ forceRefresh: true })` + `store.loadProfile()` 同步含新 `schoolId` 的 JWT，彻底杜绝 `JwtAuthFilter` 401。 | `PaymentReconcileService.java`、`PaymentReconcileScheduler.java`、`BillingCenter.vue`、`MockCashier.vue`、`PaymentReconcileSchedulerTest`、`BillingCenter.test.js`、`MockCashier.test.js` | **PASS** |
| **AC-S3-09** | `RefundService`/`RefundController` 交付学员退款申请、驾校（本校）/管理员审核（`APPROVE`/`REJECT`）与支付宝原路退款（接受 `fund_change="Y"` 或幂等重试 `"N"`，失败置 `FAILED` 支持 `/retry`）；`StudentTransferService` 保留 9 参构造通过 `StudentWithdrawalBillingHook` 联动 `WithdrawalBillingHookImpl`：退学审批通过自动关闭 `PENDING_PAY` 与 `PARTIAL_PAID` 订单下的未付账单及在途交易，并对所有有剩余可退余额的已付账单（含 `PAID`/`PARTIAL_REFUNDED`）幂等生成 `PENDING` 退款单。 | `RefundService.java`、`RefundController.java`、`StudentWithdrawalBillingHook.java`、`StudentTransferService.java`、`WithdrawalBillingHookImpl.java`、`RefundAndSchoolLedgerTest`、`WithdrawalRefundHookTest`、`Pkg3EdgeCaseChallengerTest` | **PASS** |
| **AC-S3-10** | `SchoolLedgerService`/`SchoolLedgerController` 交付「平台统一收款 + 校级虚拟分账台账」：`TUITION_INCOME` 按订单锁定 `platform_fee_rate`（默认 `0.00`）计提费率并受 `uk_ledger_entry_ref` 防重；`REFUND_DEDUCT` 按比例冲减且累计退还手续费封顶不超过原收入实收手续费；驾校端强隔仅查本校汇总与流水，管理员支持按校/选定流水批量结算确认（校验净额 `> 0`，生成 `STL-...` 结算批次号）。 | `SchoolLedgerService.java`、`SchoolLedgerController.java`、`BillingCenter.vue`、`RefundAndSchoolLedgerTest`、`Pkg3EdgeCaseChallengerTest` | **PASS** |
| **AC-S3-11** | 套餐/模板 CRUD、取消订单、退款申请/审核/重试、分账结算、手动对账写入口全标 `@AuditLog(module="BILLING")`（含 SpEL 参数兜底，避免 `#req.status` 空串异常）；公共/支付/下单接口接入 `PublicRateLimitGuard`；除 `/api/payments/alipay/notify` 返回纯文本外全部 JSON 接口严格 HTTP 200 + `R<T>`；`/app/billing` 挂入 `routes.js` `教学与招生` 连续区（`teaching-ops` 后、`venues` 前）守住 4 组菜单契约，`/mock-cashier` 置于 `NotFound` 前；全部新 API 独立置于 `vue/src/api/billing.js`，`vue/package.json` 0 新增依赖，`AuditAndModeration.vue` 补齐 `BILLING` 中文审计标签。 | `routes.js`、`MainLayout.vue`、`AuditAndModeration.vue`、`vue/src/api/billing.js`、`EnrollmentSection.vue`、`HomePage.vue`、`StudentDriving.vue`、`routes.test.js`、`MainLayout.test.js`、`billing.test.js`、`PackageCheckoutAndAgreement.test.js` | **PASS** |
| **AC-S3-12** | 后端 1946 tests（含 `Pkg3EdgeCaseChallengerTest` 21/21）、JAR 打包（23 `V*.sql` / 0 `R*.sql`）、MySQL 8.0.46 23 版本全链与正反向零漂移（14/14）、前端 129 文件 / 1395 tests、Vite 4900 模块生产构建，以及真实 Microsoft Edge `1280×800` 五角色全链路（`GUEST -> SCHOOL -> STUDENT -> SCHOOL -> ADMIN`）实测 0 控制台报错 / 0 未预期 4xx/5xx 全绿。 | 全量后端 Maven、MySQL 8 Flyway、Vitest、Vite build 与 Edge E2E 实测 | **PASS** |

---

## 2. 真实命令与浏览器验证记录

| 验证项 | 命令与范围 | 退出码 | 实测结果 |
|---|---|---:|---|
| 本地 MySQL 8.0.46 迁移同步 | 基于 `classpath:db/migration`（23 份 `V*.sql`）增量迁移 `jiakao_yidiantong` | `0` | **`Successfully validated 24 migrations`，`Successfully applied 1 migration to schema jiakao_yidiantong, now at version v20261232 (00:00.744s)`** |
| MySQL 8.0.46 23 版本隔离库与正反向演练 | `RUN_MYSQL_FLYWAY_TESTS=true` 下执行 `springboot/`：`mvn -s ../.tools/maven-settings.xml test "-Dtest=FlywayBaselineSchemaContractTest,FlywayMySqlIntegrationTest"` | `0` | **Tests run: 14, Failures: 0, Errors: 0, Skipped: 0**（`01:01 min`；`FlywayBaselineSchemaContractTest` 4/4 + `FlywayMySqlIntegrationTest` 10/10：空库 23 版本全链与本地 `jiakao_yidiantong` 零漂移、`20261232` 基线+模拟 `V20261233`、`V20261232`/`R20261232` 全新 8 表 `utf8mb4_unicode_ci` 与 `biz_enrollment` 正向→回滚零漂移→重放零漂移、`biz_review.uk_student_user` 完好无损全绿） |
| 后端全量单测 | `springboot/`：`mvn -s ../.tools/maven-settings.xml test` | `0` | **Tests run: 1946, Failures: 0, Errors: 0, Skipped: 23**（`01:54 min`；高于 1,906 基线，含 `Pkg3EdgeCaseChallengerTest` 21/21；23 项跳过均为受控 MySQL / 真实模型 Key / MyBatis IT 环境门禁） |
| 后端 JAR 打包与迁移包核验 | `springboot/`：`mvn -s ../.tools/maven-settings.xml package -DskipTests` + `jar tf target/jiakao-ydt-server-1.0.0.jar` | `0` | **BUILD SUCCESS（`8.143 s`）**；JAR 内精确包含 **23 份 `V*.sql`**（`V20260101` 至 `V20261232`）与 **0 份 `R*.sql`** |
| 前端全量单测 | `vue/`：`npx.cmd vitest run` | `0` | **Test Files 129 passed (129) \| Tests 1395 passed (1395)**（`125.57 s`，高于 1,379 基线，0 失败 / 0 跳过） |
| 前端生产构建 | `vue/`：`npm.cmd run build`（`vite build`） | `0` | **✓ 4900 modules transformed, built in 15.51s**（0 错误） |
| 依赖边界核验 | `git diff -- springboot/pom.xml vue/package.json vue/package-lock.json` | `0` | `vue/package.json` 与 `vue/package-lock.json` **0 diff**；`springboot/pom.xml` 仅增 `alipay-sdk-java:4.38.157.ALL`（排除 `commons-logging` & `okhttp`） |
| 真实浏览器 `1280×800` E2E 回归 | 启动打包 JAR（`18080`，`APP_PAYMENT_PROVIDER=mock`）+ Vite 代理（`15173`），Microsoft Edge `1280×800` 实测 `GUEST → SCHOOL → STUDENT → SCHOOL → ADMIN` 全链路并清理临时测试数据 | `0` | **0 Console Errors / 0 Uncaught Page Errors / 0 HTTP 4xx/5xx**：游客首页点付费选班导流 `/login?redirect=/?checkoutSchoolId=all`；驾校创建协议模板与 2 期分期套餐（¥3,000，40%/60%）；未报名学员下单签署协议（`<iframe sandbox="">` 预览与安全附件下载）→ 1 期支付经 `/mock-cashier` 成功自动建档 + JWT 无感刷新（0 个 401）→ 2 期支付付清 → 发起退款申请；驾校审核通过退款（`REFUNDED`）；管理员在 `/app/billing` 核对台账并结算确认（`待结算 → 已结算`），在 `/app/audit-logs` 验证 `BILLING` 中文审计记录；收尾清库 `remaining_e2e_users=0, remaining_e2e_pkgs=0, remaining_e2e_orders=0` |

---

## 3. 独立审查与 Challenger 对抗加固闭环摘要

全包经历「设计规格独立审校（6 项修订：4 High + 2 Medium）→ 分轨并行开发 → Gate 2 独立代码/前端审校 + Challenger 边缘渗透测试（21/21）→ 最终全量门禁与 Edge E2E」多轮闭环：

1. **设计期 6 项高危逻辑前置封堵**：明确 `MockCashier` 与 `BillingCenter` 在付费自动建档后强制调用 `ensureFreshAccessToken({ forceRefresh: true })` + `store.loadProfile()` 避免 `JwtAuthFilter` 校验 `schoolId` 漂移报 401；锁定 `biz_tuition_order -> biz_tuition_bill -> biz_payment_transaction/biz_refund_request` 统一行锁顺序防 AB-BA 死锁，并在 `confirmPaymentSucceeded` 拦截重复/关单/跨校入账自动转待审退款；补齐 `PARTIAL_PAID` 订单退学账单关闭与按订单费率封顶冲减、正净额结算校验、`MockCashier` 双开关门禁与 `AGREEMENT_DOC` `/api/files/private/*` 阻断防 XSS。
2. **Gate 2 独立审查与 Challenger 对抗发现修复（21/21 回归测试固化）**：
   - **`WithdrawalBillingHookImpl` 补齐 `PAID`/`PARTIAL_REFUNDED` 订单覆盖**：修复此前仅扫 `PENDING_PAY`/`PARTIAL_PAID` 遗漏已全额付清订单退学退款的盲区，现完整覆盖 `PENDING_PAY`/`PARTIAL_PAID`/`PAID`/`PARTIAL_REFUNDED` 全部活跃订单状态。
   - **XSS 净化器加固（斜杠分隔属性 & HTML 实体伪协议）**：`TrainingAgreementService.sanitizeHtmlTemplate` 升级支持剥离 `<tag/onload=...>` 等斜杠分隔事件属性及解码十进制/十六进制 HTML 实体后拦截 `javascript:`/`vbscript:`/`data:text/html` 协议。
   - **网关与回跳 URL 校验升级**：在 `AlipaySdkPaymentGateway` M1 SSRF `URI` 校验基础上，`PaymentSettlementService.resolveSafeReturnUrl` 升级为解析 `URI` 的 scheme、host 与有效端口并与配置的 `returnUrl` 回退基准比对（彻底阻断开放重定向、前导空白与 `userinfo@host` 绕过）。
   - **零崩溃与类型严谨性**：`SchoolLedgerService.settle` `@AuditLog` SpEL 更新为 `#req?.schoolId ?: #result?.schoolId` 确保仅传批次 ID 结算时仍完整记录 `resourceId` 与 `summary`（同步补齐 `TrainingPackageService` 状态切换与新建 SpEL 防空安全表达）；`BillingCenter.vue` 编辑班型未显式修改状态时保留 `pkg.status || 'ACTIVE'` 不静默激活停用班型；前端 `PackageCheckoutDialog.vue` 改用整型分（cents）计算分期预览金额（`Math.floor((totalCents * Math.round(Number(phase.ratio) * 10000)) / 10000)`）消除 IEEE-754 浮点误差；同步补充后端空状态/脱敏/限流中文提示与前端表单清理。

---

## 4. 支付宝开放平台沙箱 / 生产一键切换与零密钥兜底指引（`AC-S3-06`）

系统内置 `PaymentGatewayRouter` 双通道自适应路由：

### 4.1 零付费本地开发与测试（默认自动兜底）
当未配置 `ALIPAY_APP_ID` / `ALIPAY_PRIVATE_KEY` / `ALIPAY_PUBLIC_KEY`（且 `APP_PAYMENT_PROVIDER=auto`，`APP_PAYMENT_MOCK_ENABLED=true`）时，自动启用 `LocalSandboxMockPaymentGateway`：
- 发起 PC / WAP 支付跳转签名保护的 `/mock-cashier`，支持一键模拟付款成功、模拟待支付挂起（验证对账定时任务补单）或取消返回，无需外网与任何支付宝账号即可完整跑通单测、联调与演示。

### 4.2 切换支付宝开放平台沙箱 / 一键切生产（`.env.local.ps1` 或环境变量）
1. 在 `.env` 或 `.env.local.ps1` 中注入以下参数（**严禁将真实密钥提交至 Git 或写入日志**）：
   ```powershell
   # 1. 沙箱模式：使用支付宝开放平台沙箱 AppID、应用私钥(PKCS8 RSA2)、支付宝公钥与沙箱网关
   $env:APP_PAYMENT_PROVIDER = "auto" # 生产环境建议显式设为 "alipay" 并设 APP_PAYMENT_MOCK_ENABLED="false"
   $env:ALIPAY_APP_ID = "<沙箱或正式应用 AppID>"
   $env:ALIPAY_PRIVATE_KEY = "<PKCS8 格式 RSA2 应用私钥（单行 Base64）>"
   $env:ALIPAY_PUBLIC_KEY = "<支付宝公钥（非应用公钥，单行 Base64）>"
   # 沙箱网关（默认）：https://openapi-sandbox.dl.alipaydev.com/gateway.do
   # 切正式生产环境仅需将以下网关改为：https://openapi.alipay.com/gateway.do 并替换为正式密钥
   $env:ALIPAY_GATEWAY_URL = "https://openapi-sandbox.dl.alipaydev.com/gateway.do"

   # 2. 公网可回调地址与平台服务费比例（默认 0.00 = 0%）
   $env:ALIPAY_NOTIFY_URL = "https://<你的公网域名>/api/payments/alipay/notify"
   $env:ALIPAY_RETURN_URL = "https://<你的公网域名>/app/billing"
   $env:APP_PAYMENT_PLATFORM_FEE_RATE = "0.00"
   ```
2. 生产切流安全提醒：正式上线时务必同时设置 `APP_PAYMENT_PROVIDER=alipay` 与 `APP_PAYMENT_MOCK_ENABLED=false`，彻底禁用模拟收银台并强制缺失密钥启动/调用即 fail-fast。

---

## 5. 下一阶段衔接指向

商用 SaaS 演进包 3 终审合并至 `main` 并打锚点 `post-saas-pkg3` 后，下一阶段按总路线图 [2026-12-28-saas-commercial-evolution-roadmap.md](../specs/2026-12-28-saas-commercial-evolution-roadmap.md) 启动 **包 4｜多车型题库、轻量实操模拟与深度移动 H5 + PWA**（规划分支 `feat/pkg4-multi-license-sim-mobile-pwa`、锚点 `post-saas-pkg4`、规划迁移 `V20261233`/`R20261233`）：交付准驾车型（C1/C2/A/B/D/E/F）与地区题库（保护 `golden/v1`）、顺序断点续刷/背题/标志手势专项/打卡热力图、通勤语音听题与 AI 口诀播报、纯 SVG 科二点位模拟器、全高频页面 375px 移动 H5 响应式 + 底部 TabBar + PWA 离线刷题，以及 `.ics` 日程导出与站外邮件/Webhook 提醒（复用包 1 邮件通道与包 3 手机 WAP 支付）。
