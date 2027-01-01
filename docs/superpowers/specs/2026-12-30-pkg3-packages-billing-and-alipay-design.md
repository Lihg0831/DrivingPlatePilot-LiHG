# 商用 SaaS 演进 · 包 3 详细设计：班型套餐、学费账单与支付宝全链路支付闭环

- **日期**：2026-12-30
- **所属总路线图**：[2026-12-28-saas-commercial-evolution-roadmap.md](2026-12-28-saas-commercial-evolution-roadmap.md)
- **前置基准**：`main`（`post-saas-pkg2`，Flyway 22 版本 `V20261231`，后端 1,906 tests / 前端 125 文件 1,379 tests）
- **规划实现分支**：`feat/pkg3-packages-billing-and-alipay`（先同步 `git push origin main post-saas-pkg2`；包 3 合入后 `--no-ff` 合并 `main` 并打锚点标签 `post-saas-pkg3`）
- **规划数据库迁移**：`V20261232__saas_pkg3_packages_billing_and_alipay.sql` + `R20261232__saas_pkg3_packages_billing_and_alipay.sql`（新建 8 张 `utf8mb4_unicode_ci` 表，向 `biz_enrollment` 加性追加 2 个可空列与 1 个索引）
- **新增依赖**：
  - 后端 `springboot/pom.xml`：严格仅新增 `com.alipay.sdk:alipay-sdk-java:4.38.157.ALL`（已验证本地仓库 `D:/maven/mavenrepos` 缓存可用），显式排除 `commons-logging:commons-logging` 与 `com.squareup.okhttp3:okhttp`（严禁覆盖 Spring Boot 3.5.16 托管的 `spring-jcl` 与 `okhttp:4.12.0`）。
  - 前端 `vue/package.json`：**0 新增依赖**（电子协议预览/打印采用纯 Vue + CSS `@media print`，账单/台账/收银台界面全部基于既有 Tailwind + shadcn/ui + lucide-vue-next 组件构建）。
- **状态**：待实施（Milestone 1–5）

---

## 1. 目标、范围与不可破坏红线

### 1.1 目标（Why & What）
包 3 在包 1 安全准入与 `@AuditLog` 审计底座、包 2 `ObjectStorageService` 存储与退学流转扩展点之上，补齐驾校 SaaS 平台的核心商业化交易闭环：
1. **驾校班型套餐与全款/分期账单**：驾校（及平台管理员代管）可配置 C1/C2 班型套餐、价格、包含学时、服务权益与分期计划（全款一次性或「定金 + 尾款 / 多期分期」）；下单后按服务端配置拆解为 1 至 N 期独立 `biz_tuition_bill`，各期支持独立发起支付与独立对账。
2. **双通道报名兼容与电子培训协议**：
   - 保留原有游客浏览、学员免费门户报名建档流（`POST /api/student/enroll`）及人工招生线索录入（`POST /api/enrollments`）100% 兼容；
   - 新增「选班下单 → 电子协议签署快照 → 支付回调/对账成功幂等自动建档」付费通道：支付成功自动绑定 `sys_student.school_id`/`coach_id`、生成 `APPROVED` `biz_enrollment`（`source="付费选班报名"`，关联 `order_id` 与 `package_name`）、触发 `StudentCoachAssignedEvent` 同步 IM 练车群；
   - 电子培训协议采用结构化模板（`biz_agreement_template`）与下单签署不可变快照（`biz_training_agreement`，含版本号、签署时间、甲方驾校与乙方学员脱敏快照、SHA-256 防篡改摘要），支持前端纯净预览/打印并联动包 2 `ObjectStorageService` + `sys_media_file` 归档存证。
3. **支付宝全链路支付闭环与本地沙箱模拟兜底**：
   - 遵循「商用 SPI（`PaymentGateway`）+ 支付宝官方 Java SDK（默认沙箱，`ALIPAY_APP_ID`/`ALIPAY_PRIVATE_KEY`/`ALIPAY_PUBLIC_KEY`/`ALIPAY_GATEWAY_URL` 4 项环境变量一键切生产）+ 未配密钥自动降级 `LocalSandboxMockPaymentGateway`」原则；
   - 覆盖 PC 网页支付（`alipay.trade.page.pay`）、手机网站支付（`alipay.trade.wap.pay`）、RSA2 异步回调验签与幂等入账（`/api/payments/alipay/notify` 按官方规范返回纯文本 `success`/`failure`）、定时对账查单与过期未付关闭（`PaymentReconcileScheduler`）、以及学员申请 + 驾校/管理员审核的原路退款（`alipay.trade.refund`）和包 2 退学流转自动关单/挂接退款申请扩展点。
4. **平台统一收款 + 校级虚拟分账台账**：每笔学费成功入账或原路退款均归属订单 `school_id`，按订单锁定的 `platform_fee_rate`（默认 `0.00` = 0%，可通过 `APP_PAYMENT_PLATFORM_FEE_RATE` 配置）生成 `biz_school_ledger` 待结算/冲减流水，并支持管理员按校批量结算确认。

### 1.2 不可破坏红线（Non-Negotiable Constraints）
1. **数据库迁移严格 Additive-Only**：仅新增 `V20261232` 与配对 `R20261232`，所有 8 张新表统一 `ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci`，严禁修改历史迁移或 `biz_review.uk_student_user`，生产 Java 代码严禁出现 `"ALTER TABLE"` 字面量。
2. **侧边栏 4 组连续菜单不变**：`routes.js` 严格保持 `['概览与智能', '教学与招生', '考试与题库', '平台与治理']` 四组连续顺序（`MainLayout.test.js` & `routes.test.js` 锁定）。包 3 工作台主路由 `/app/billing`（「班型与学费」，`roles: ['ADMIN', 'SCHOOL', 'STUDENT']`）挂入 `'教学与招生'` 连续区末尾（`teaching-ops` 之后、`venues` 之前）；本地模拟收银台 `/mock-cashier` 作为公开独立顶层路由置于 `/:pathMatch(.*)*` (`NotFound`) **之前**。
3. **ADR-0002 与支付回调例外**：除 `/api/payments/alipay/notify` 按支付宝官方规范返回 `text/plain` `"success"`/`"failure"` 外，全部业务 JSON 接口严格遵循 HTTP 200 + `R<T>` 信封。
4. **`@AuditLog` 全覆盖与密钥脱敏**：所有套餐维护、协议模板保存、订单取消、退款申请/审核/重试、分账结算确认、手动触发对账等写操作一律标注 `@AuditLog(module="BILLING", ...)`；严禁支付宝私钥、公钥或完整签名 URL 进入日志、数据库或接口响应。
5. **既有构造器与静态 `vi.mock` 兼容**：
   - `StudentTransferService`、`StudentPortalService`、`SchoolQueryService`、`MediaStorageService`、`SecurityConfig` 等既有类保留全部原有构造器重载，新增依赖通过 `@Autowired(required = false)` 或 `ObjectProvider` 注入；
   - 包 3 全部前端接口独立沉淀在 **`vue/src/api/billing.js`**，严禁向已被存量 Vitest `vi.mock` 锁死的 `@/api/biz` / `@/api/auth` / `@/api/reviewOps` 等模块追加导出；
   - 严禁在 `EnrollmentSection.vue` 默认免费报名表单中插入打乱 `inputs[0..1]` / `selects[0..1]` 索引的控件，严禁在 `StudentDriving.vue`、`EnrollmentList.vue`、`Dashboard.vue`、`AuditAndModeration.vue` 的 `onMounted` 中新增未 mock 的 HTTP 请求。

---

## 2. 数据库加性迁移设计（`V20261232` / `R20261232`）

### 2.1 新建 8 张业务表（均无外键约束，统一 `utf8mb4_unicode_ci`）

| 表名 | 用途 | 核心字段与索引 |
| --- | --- | --- |
| `biz_training_package` | 驾校班型套餐配置 | `id`, `school_id`, `package_code(varchar 32)`, `name(varchar 128)`, `license_type(varchar 16 default 'C1')`, `training_mode(varchar 32 default 'STANDARD')`, `price(decimal 10,2)`, `original_price(decimal 10,2)`, `allow_installment(tinyint default 0)`, `installment_plan_json(text)`, `included_hours(decimal 5,1)`, `features_json(text)`, `description(varchar 512)`, `agreement_template_id`, `sort_order(int default 0)`, `status(varchar 24 default 'ACTIVE')`, `deleted(tinyint default 0)`, `create_time`, `update_time`；索引 `uk_school_pkg_code(school_id, package_code)`, `idx_pkg_school_status(school_id, status, deleted, sort_order)` |
| `biz_agreement_template` | 电子培训协议模板 | `id`, `school_id(bigint default 0, 0为平台兜底模板)`, `title(varchar 128)`, `version(varchar 32)`, `content_html(mediumtext)`, `clauses_json(text)`, `is_default(tinyint default 0)`, `status(varchar 24 default 'ACTIVE')`, `create_time`, `update_time`；索引 `idx_agr_tpl_school(school_id, status, is_default)` |
| `biz_tuition_order` | 学费订单主表 | `id`, `order_no(varchar 40, UK)`, `school_id`, `package_id`, `package_name(varchar 128)`, `license_type(varchar 16 default 'C1')`, `coach_id`, `student_user_id`, `student_id`, `enrollment_id`, `applicant_name(varchar 64)`, `phone(varchar 32)`, `email(varchar 128)`, `payment_mode(varchar 24: FULL/INSTALLMENT)`, `total_amount(decimal 10,2)`, `paid_amount(decimal 10,2 default 0.00)`, `refunded_amount(decimal 10,2 default 0.00)`, `platform_fee_rate(decimal 6,4 default 0.0000)`, `status(varchar 24 default 'PENDING_PAY')`, `agreement_id`, `auto_enrolled(tinyint default 0)`, `remark(varchar 255)`, `expire_time(datetime)`, `paid_at(datetime)`, `create_time`, `update_time`；索引 `uk_tuition_order_no`, `idx_order_student(student_user_id, status, create_time DESC)`, `idx_order_school(school_id, status, create_time DESC)` |
| `biz_tuition_bill` | 学费期次账单表 | `id`, `bill_no(varchar 40, UK)`, `order_id`, `school_id`, `student_user_id`, `phase_no(int default 1)`, `phase_title(varchar 64)`, `amount(decimal 10,2)`, `paid_amount(decimal 10,2 default 0.00)`, `refunded_amount(decimal 10,2 default 0.00)`, `due_date(date)`, `status(varchar 24 default 'UNPAID')`, `paid_at(datetime)`, `create_time`, `update_time`；索引 `uk_bill_no`, `uk_order_phase(order_id, phase_no)`, `idx_bill_school_status(school_id, status, due_date)`, `idx_bill_student_status(student_user_id, status)` |
| `biz_payment_transaction` | 支付交易与对账流水 | `id`, `out_trade_no(varchar 64, UK)`, `gateway_trade_no(varchar 64)`, `order_id`, `bill_id`, `school_id`, `student_user_id`, `provider(varchar 24)`, `channel(varchar 16)`, `amount(decimal 10,2)`, `buyer_amount(decimal 10,2)`, `status(varchar 24 default 'INIT')`, `notify_verified(tinyint default 0)`, `notify_payload(text)`, `last_reconciled_at(datetime)`, `reconcile_status(varchar 24)`, `paid_at(datetime)`, `create_time`, `update_time`；索引 `uk_out_trade_no`, `idx_pay_tx_bill(bill_id, status)`, `idx_pay_tx_gateway(gateway_trade_no)`, `idx_pay_tx_reconcile(status, create_time)` |
| `biz_training_agreement` | 电子培训协议签署快照 | `id`, `agreement_no(varchar 40, UK)`, `order_id(bigint, UK)`, `template_id`, `template_version(varchar 32)`, `school_id`, `student_user_id`, `enrollment_id`, `title(varchar 128)`, `party_a_snapshot_json(text)`, `party_b_snapshot_json(text)`, `package_snapshot_json(text)`, `content_html(mediumtext)`, `content_sha256(char 64)`, `archive_file_id(bigint)`, `status(varchar 24 default 'SIGNED')`, `signed_ip(varchar 64)`, `signed_at(datetime)`, `create_time`；索引 `uk_agreement_no`, `uk_agreement_order`, `idx_agreement_student(student_user_id, signed_at DESC)`, `idx_agreement_school(school_id, signed_at DESC)` |
| `biz_refund_request` | 原路退款申请与审核表 | `id`, `refund_no(varchar 40, UK)`, `order_id`, `bill_id`, `payment_tx_id`, `school_id`, `student_user_id`, `transfer_request_id`, `refund_amount(decimal 10,2)`, `reason(varchar 512)`, `status(varchar 24 default 'PENDING')`, `reviewer_user_id`, `review_remark(varchar 255)`, `reviewed_at(datetime)`, `gateway_refund_no(varchar 64)`, `refunded_at(datetime)`, `failure_reason(varchar 255)`, `create_time`, `update_time`；索引 `uk_refund_no`, `idx_refund_school_status(school_id, status, create_time DESC)`, `idx_refund_order(order_id, status)`, `idx_refund_student(student_user_id, create_time DESC)` |
| `biz_school_ledger` | 校级虚拟分账与结算台账 | `id`, `ledger_no(varchar 40, UK)`, `school_id`, `order_id`, `bill_id`, `entry_type(varchar 24: TUITION_INCOME/REFUND_DEDUCT)`, `ref_tx_id`, `gross_amount(decimal 10,2)`, `platform_fee_rate(decimal 6,4 default 0.0000)`, `platform_fee_amount(decimal 10,2 default 0.00)`, `school_net_amount(decimal 10,2)`, `settlement_status(varchar 24 default 'PENDING_SETTLEMENT')`, `settlement_batch_no(varchar 40)`, `settled_by`, `settled_at(datetime)`, `settlement_remark(varchar 255)`, `create_time`, `update_time`；索引 `uk_ledger_no`, `uk_ledger_entry_ref(entry_type, ref_tx_id)`, `idx_ledger_school_status(school_id, settlement_status, create_time DESC)`, `idx_ledger_batch(settlement_batch_no)` |

### 2.2 既有表加性追加（仅 `biz_enrollment`）
```sql
ALTER TABLE `biz_enrollment`
  ADD COLUMN `order_id` bigint NULL DEFAULT NULL COMMENT '关联学费订单ID（付费报名自动建档）' AFTER `handler_user_id`,
  ADD COLUMN `package_name` varchar(128) NULL DEFAULT NULL COMMENT '报名班型名称快照' AFTER `order_id`,
  ADD KEY `idx_enrollment_order` (`order_id`);
```

### 2.3 成对回滚脚本 `R20261232`
严格先回滚 `biz_enrollment` 的 `DROP INDEX idx_enrollment_order` 再 `DROP COLUMN package_name, DROP COLUMN order_id`，随后按逆序 `DROP TABLE IF EXISTS` 全部 8 张新建表。在隔离 MySQL 8.0.46 库验证正向、回滚与重放 100% 零模式漂移。

---

## 3. 支付网关 SPI、支付宝 SDK 与本地安全沙箱模拟

### 3.1 Maven 依赖与零冲突隔离
`springboot/pom.xml` 新增：
```xml
<dependency>
    <groupId>com.alipay.sdk</groupId>
    <artifactId>alipay-sdk-java</artifactId>
    <version>4.38.157.ALL</version>
    <exclusions>
        <exclusion>
            <groupId>commons-logging</groupId>
            <artifactId>commons-logging</artifactId>
        </exclusion>
        <exclusion>
            <groupId>com.squareup.okhttp3</groupId>
            <artifactId>okhttp</artifactId>
        </exclusion>
    </exclusions>
</dependency>
```
**冲突防护依据**：排除 `commons-logging` 避免与 `spring-jcl` 冲突；排除 `okhttp:3.12.13` 确保继续使用 Boot 3.5.16 托管的 `okhttp:4.12.0`（供 `AgentGraphHttpClientConfiguration` 与 DashScope SDK 使用）。`AlipayClient` 默认使用 `HttpURLConnection` 通信且仅在 `AlipaySdkPaymentGateway` 内实例化，并采用懒加载/配置变动重建缓存，无启动期联网阻塞。

### 3.2 配置属性与 `.env.local.ps1` 四项切生产映射
`PaymentProperties`（`@ConfigurationProperties(prefix = "app.payment")`）：
- `provider`（`APP_PAYMENT_PROVIDER:auto`）：`auto` / `alipay` / `mock`。
  - `auto` 模式下：若 `alipay.appId`、`alipay.privateKey`、`alipay.publicKey`、`alipay.gatewayUrl` 均非空则选用 `AlipaySdkPaymentGateway`；否则当 `mock.enabled=true` 时自动降级 `LocalSandboxMockPaymentGateway`（若 `mock.enabled=false` 则抛出明确配置异常，保障生产防误降级）。
  - `alipay` 模式下：强校验四项支付宝配置完整性及合法 `https://` 网关地址（非私网/元数据地址），缺失即报错不降级。
  - `mock` 模式下：仅当 `mock.enabled=true` 允许使用 `LocalSandboxMockPaymentGateway`。
- `platformFeeRate`（`APP_PAYMENT_PLATFORM_FEE_RATE:0.00`）：平台服务费率 `[0.0000, 0.3000]`。
- `orderExpireMinutes`（`APP_PAYMENT_ORDER_EXPIRE_MINUTES:30`）：未支付首期自动关闭分钟数。
- `reconcileEnabled`（Java POJO 默认 `false`，`application.yml` `${APP_PAYMENT_RECONCILE_ENABLED:true}`）。
- `reconcileIntervalMs`（`APP_PAYMENT_RECONCILE_INTERVAL_MS:120000`）。
- `alipay` 子配置（直接对应 `.env.local.ps1` 四项参数）：
  - `appId`: `${ALIPAY_APP_ID:}`
  - `privateKey`: `${ALIPAY_PRIVATE_KEY:}`
  - `publicKey`: `${ALIPAY_PUBLIC_KEY:}`
  - `gatewayUrl`: `${ALIPAY_GATEWAY_URL:https://openapi-sandbox.dl.alipaydev.com/gateway.do}`
  - `notifyUrl`: `${ALIPAY_NOTIFY_URL:http://127.0.0.1:8080/api/payments/alipay/notify}`
  - `returnUrl`: `${ALIPAY_RETURN_URL:http://127.0.0.1:5173/app/billing}`

### 3.3 `PaymentGateway` SPI 与双适配器契约（`com.jiakao.ydt.billing.gateway`）
1. **SPI 方法**：
   - `String providerCode()`（返回 `ALIPAY_SANDBOX` / `ALIPAY_PROD` / `LOCAL_MOCK`）
   - `PaymentLaunchResult createPagePay(PaymentCreateCommand cmd)`（PC 网页支付 `alipay.trade.page.pay`）
   - `PaymentLaunchResult createWapPay(PaymentCreateCommand cmd)`（手机 H5 支付 `alipay.trade.wap.pay`）
   - `TradeQueryResult queryTrade(String outTradeNo)`（`alipay.trade.query`）
   - `RefundExecResult refund(RefundExecCommand cmd)`（`alipay.trade.refund`）
   - `NotifyVerifyResult verifyNotify(Map<String, String> params)`（RSA2 `AlipaySignature.rsaCheckV1` 或 Mock HMAC 验签）
   - `AlipaySdkPaymentGateway`：
     - PC 使用 `AlipayTradePagePayRequest`（`product_code = "FAST_INSTANT_TRADE_PAY"`），WAP 使用 `AlipayTradeWapPayRequest`（`product_code = "QUICK_WAP_WAY"`）；`time_expire` 规则：仅当 `order.status == PENDING_PAY && bill.phaseNo == 1` 且存在 `order.expireTime` 时取 `min(now + 30m, order.expireTime)`，而 `phaseNo > 1` 或 `PARTIAL_PAID` 订单固定使用 `now + 30m`（不被首期下单超时截断）；优先调用 `alipayClient.pageExecute(req, "GET").getBody()` 生成签名收银台跳转 URL（`payActionType = "REDIRECT_URL"`），同时支持表单回退；
     - `verifyNotify` 使用 `AlipaySignature.rsaCheckV1(params, publicKey, "UTF-8", "RSA2")` 验签并校验 `app_id == config.appId`，区分 `TRADE_SUCCESS`/`TRADE_FINISHED`（已支付）、`TRADE_CLOSED`（已关闭）、`WAIT_BUYER_PAY`（待支付）；
     - `queryTrade` 调用 `AlipayTradeQueryRequest` 解析 `trade_status`、`trade_no`、`total_amount`；
     - `refund` 调用 `AlipayTradeRefundRequest`（传 `out_trade_no`、`refund_amount`、`out_request_no = refundNo`、`refund_reason`），当 `response.isSuccess()` 且 `fund_change` 为 `"Y"` 或幂等重试返回的 `"N"` 时均判定为退款成功，否则返回脱敏 `subCode + subMsg`。
3. **`LocalSandboxMockPaymentGateway`**：
   - 当无支付宝密钥时自动启用，生成带 HMAC-SHA256 签名 `sig`（负载 `"MOCK_CASHIER:" + outTradeNo + ":" + amount + ":" + channel + ":" + exp`，密钥取 `app.payment.mock.secret` 回退 `jwt.secret`，恒定时间 `MessageDigest.isEqual` 验签）的本地沙箱收银台链接 `/mock-cashier?outTradeNo=...&amount=...&channel=...&exp=...&sig=...`（`payActionType = "MOCK_CASHIER"`）；
   - **生产/沙箱启用双门禁**：`/api/payments/mock-cashier/info` 与 `/api/payments/mock-cashier/confirm` 除校验 `exp >= now` 与 `sig` 外，必须同时强校验 `PaymentGatewayRouter.isMockActive()` 为 `true` **且** 目标交易 `"LOCAL_MOCK".equals(tx.getProvider())`，一旦支付宝通道启用即拒绝（403）任何模拟支付接口调用；
   - 本地沙箱收银台支持「模拟支付成功」「模拟待支付挂起（用于测试对账补偿）」「取消返回」，确认后走 `PaymentSettlementService` 同一幂等入账链路；
   - `queryTrade` 查询本地 `biz_payment_transaction` 或测试挂起补偿状态表，`refund` 确定性返回成功与 `MOCK_RF_<refundNo>`。

---

## 4. 核心业务闭环与状态机

### 4.1 班型套餐与分期计划（`TrainingPackageService` / `TrainingPackageController`）
- **角色权限**：
  - `GET /api/packages/public?schoolId=`（`permitAll`）：仅返回 `status='ACTIVE' AND deleted=0` 且所属驾校已审核通过并启用的班型；
  - `GET /api/packages`（`SCHOOL` 本校 / `ADMIN` 全平台或按 `schoolId` 筛选）；
  - `POST /api/packages`、`PUT /api/packages/{id}`、`PUT /api/packages/{id}/status`、`DELETE /api/packages/{id}`（`SCHOOL` 仅本校 / `ADMIN` 全平台，全部标注 `@AuditLog`）。
- **分期校验规则**：
  - `allowInstallment == 1` 时，`installmentPlan` 必须含 2 至 6 期，每期 `phaseNo` 从 `1` 连续递增，`ratio > 0` 且所有期次 `ratio` 之和精确等于 `1.0000`（容差 `0`），`dueDays >= 0` 单调递增；
  - 计算各期账单金额：`phase[i].amount = totalAmount * ratio`（`RoundingMode.DOWN` 精确到分），最后一期 `phase[N].amount = totalAmount - sum(1..N-1)`，确保分期账单总额与订单总价 1 分不差。

### 4.2 电子培训协议模板、快照签署与 `ObjectStorageService` 归档（`TrainingAgreementService`）
- **模板管理**：`GET /api/agreement-templates`、`POST /api/agreement-templates`、`PUT /api/agreement-templates/{id}`（`SCHOOL` 管理本校模板、`ADMIN` 管理平台默认模板 `school_id=0` 及代管，全部 `@AuditLog`）；内置平台兜底标准模板防止零配置驾校无法下单。
- **下单签署与不可变快照**：
  - 下单时必须勾选 `agreedToTerms = true`；
  - 模板解析优先级：套餐指定 `agreementTemplateId` → 驾校启用默认模板 → 平台启用默认模板（`school_id = 0`）→ 代码内置标准条款兜底；
  - **模板 XSS 净化与转义**：保存模板与渲染快照时均剥离 `<script>`、`<iframe>`、`<object>`、`<embed>`、`on*=` 事件属性及 `javascript:`/`data:text/html` URI，并对所有动态插入值执行 `HtmlUtils.htmlEscape(...)`；固化甲方驾校信息、乙方学员信息（身份证仅使用 `idCardMasked` 脱敏串，绝不明文落协议）、套餐价格/学时/退费条款及签署时间、IP；
  - 生成完整 print-ready UTF-8 HTML 文档并计算 SHA-256，调用 `ObjectStorageService.putObject("agreements/yyyy/MM/dd/<uuid>.html", bytes, "text/html; charset=utf-8")` 并写入 `sys_media_file`（`biz_scope="AGREEMENT_DOC"`, `visibility="PRIVATE"`, `owner_ref_type="TRAINING_AGREEMENT"`, `owner_ref_id=agreement.id`），回填 `biz_training_agreement.archive_file_id`。
- **预览与下载安全（Stored XSS 硬阻断）**：
  - `MediaStorageService.refreshSignedUrl` 与 `loadPrivateContent` 显式禁止通过通用 `/api/files/private/{fileId}` 预览或下载 `AGREEMENT_DOC`（返回 403/404），防止内联执行脚本；
  - `GET /api/agreements/{id}`（仅下单学员本人、所属驾校、`ADMIN` 可查）：返回结构化 `partyA` / `partyB` / `packageInfo` / `contentHtml` / `contentSha256` / `archiveFileId`；前端 `AgreementPreviewDialog.vue` 使用 `<iframe :srcdoc="agreement.contentHtml" sandbox="">` 沙箱隔离预览（禁止脚本/同源访问）并支持纯 CSS 打印；
  - `GET /api/agreements/{id}/archive`（同上强权限校验）：从 `ObjectStorageService` 读取归档文件流，以 `Content-Disposition: attachment; filename="agreement-<no>.html"` 与 `X-Content-Type-Options: nosniff`、`Cache-Control: private, no-store` 安全附件下载。

### 4.3 双通道报名、加锁顺序、幂等入账与自动建档（`TuitionOrderService` & `PaymentSettlementService`）
- **订单状态机**：`PENDING_PAY` → `PARTIAL_PAID`（分期首期已付）→ `PAID`（全款或分期尾款付清）→ `PARTIAL_REFUNDED` / `REFUNDING` / `REFUNDED`；仅 `paid_amount == 0 && status == PENDING_PAY` 的订单支持 `cancelOrder` 取消为 `CANCELLED` 或超时关闭为 `CLOSED`（`paid_amount > 0` 必须走退款流）。
- **账单状态机**：`UNPAID` ↔ `PAYING` → `PAID` → `PARTIAL_REFUNDED` / `REFUNDED`；订单取消或退学关闭时 `UNPAID`/`PAYING` 置 `CLOSED`。
- **分期顺序约束**：分期账单要求第 `k` 期仅在前一期 `k-1` 已 `PAID` 时才允许发起支付。
- **统一行锁顺序（防 AB-BA 死锁与同账单并发双付）**：
  - `cancelOrder`、`launchPay`、`confirmPaymentSucceeded`、`RefundService` 与 `WithdrawalBillingHookImpl` 统一严格按 **`biz_tuition_order (FOR UPDATE)` → `biz_tuition_bill (FOR UPDATE)` → `biz_payment_transaction / biz_refund_request (FOR UPDATE)`** 顺序获取行锁（`confirmPaymentSucceeded` 先无锁查询 `tx` 取 `orderId`/`billId`，再按 `order → bill → tx` 加锁）。
- **支付回调幂等入账、异常拦截与自动建档（`PaymentSettlementService.confirmPaymentSucceeded`）**：
  1. 按 `order → bill → tx` 顺序加 `FOR UPDATE` 行锁；若 `tx.status == SUCCESS` 直接幂等返回；
  2. 强校验网关实收金额 `buyerAmount == tx.amount`（不一致则置 `reconcile_status='MISMATCH'` 并阻断入账）；
  3. **异常入账拦截（已付/已关单/跨校冲突）**：若 `bill.status` 已为 `PAID`/`PARTIAL_REFUNDED`/`REFUNDED`（`DUPLICATE_PAID`）、或 `order.status ∈ {CANCELLED, CLOSED}` / `bill.status == CLOSED`（`CLOSED_ORDER_PAID`）、或 `sys_student.school_id != null && !Objects.equals(sys_student.school_id, order.getSchoolId())`（`SCHOOL_CONFLICT`），则仅标记 `tx.status = SUCCESS` 与 `tx.reconcile_status` 为对应异常码，**严禁**累加 `order.paidAmount`、写 `biz_school_ledger` 或改写学籍，并为该 `payment_tx_id` 自动幂等生成一条 `PENDING` `biz_refund_request` 待审原路退款同时通知学员与管理员；
  4. 正常路径：原子更新 `tx.status = SUCCESS`、`bill.status = PAID`（并关闭该账单其他 `WAIT_BUYER_PAY` 交易）、重算订单已付总额与状态；
  5. 若 `order.autoEnrolled == 0` 且 `sys_student.school_id == null`：
     - 绑定 `sys_user.school_id`、`sys_student.school_id`、`coach_id`（订单选定教练或所属驾校首位已审启用教练，无教练时允许为 `null`）、`enroll_date = today`、`learning_stage = 1`（若曾退学则显式清空 `withdraw_status` 与 `withdrawn_at`）；
     - 插入 `biz_enrollment`（`source="付费选班报名"`, `status="APPROVED"`, `order_id=order.id`, `package_name=order.packageName`，身份证同步使用 `PiiCryptoService` 密文/盲索引/脱敏）；
     - 回填 `order.studentId`、`order.enrollmentId`、`order.autoEnrolled = 1` 与 `agreement.enrollmentId`；
     - 发布 `StudentCoachAssignedEvent`（若 `coachId != null`）自动同步 IM 练车群；
     - **自动关闭同 `studentUserId` 其余 `PENDING_PAY`（`paid_amount == 0`）订单及其未付账单**（`StudentPortalService.enroll` 免费报名成功时亦同步执行该清理）；
  6. 写入 `biz_school_ledger` 收入流水（`TUITION_INCOME`，`uk_ledger_entry_ref` 防重），发送站内通知给学员与驾校。

### 4.4 原路退款、包 2 退学 Hook 与校级虚拟分账结算
- **退学挂接（`StudentWithdrawalBillingHook`）**：
  - `StudentTransferService` 保留原有 9 参构造器，通过 `@Autowired(required = false)` / `ObjectProvider` 注入 `StudentWithdrawalBillingHook`；
  - 学员退学获批时，`WithdrawalBillingHookImpl` 锁定该学员在该校所有 **`PENDING_PAY` 与 `PARTIAL_PAID`** 订单及全部关联账单：关闭所有 `UNPAID`/`PAYING` 账单及 `WAIT_BUYER_PAY` 交易（`PENDING_PAY` 订单置 `CLOSED`，`PARTIAL_PAID` 订单维持 `PARTIAL_PAID` 直至退款完成），并对每一笔尚有可退余额（`paid_amount - refunded_amount > 0`）且无 `PENDING`/`APPROVED`/`REFUNDING` 在途退款的已付账单自动生成 `PENDING` `biz_refund_request`（`transfer_request_id` 关联退学单）并推送站内提醒。
- **学员主动退款与审批执行（`RefundService`）**：
  - 学员对已支付账单提交 `POST /api/billing/refunds`（校验可退余额与在途防重，标注 `@AuditLog`）；
  - 驾校（仅本校）或管理员通过 `PUT /api/billing/refunds/{id}/review`（`@AuditLog`）执行 `APPROVE`/`REJECT`（严格按 `order → bill → refund` 加锁）；
  - 批准后触发 `PaymentGateway.refund(...)` 原路退回；成功则推进退款单为 `REFUNDED`、累计账单与订单 `refunded_amount`、在 `biz_school_ledger` 写入负向冲减行 `REFUND_DEDUCT`（严格沿用订单 `order.platformFeeRate` 按比例计算冲减手续费，并封顶截断保证累计退还手续费不超过原 `TUITION_INCOME` 实收手续费）；失败则置 `FAILED` 并记录脱敏 `failure_reason`，支持后续 `POST /api/billing/refunds/{id}/retry`（`@AuditLog`）重试，绝不丢失账务一致性。
- **校级虚拟分账台账（`SchoolLedgerService`）**：
  - `GET /api/billing/ledger/summary`、`GET /api/billing/ledger`：`SCHOOL` 强制按自身 `schoolId` 隔离查询；`ADMIN` 支持跨校汇总与单校明细查看；
  - `POST /api/billing/ledger/settle`（仅 `ADMIN`，`@AuditLog`）：按驾校（或选定 `ledgerIds`）锁定 `PENDING_SETTLEMENT` 行，校验所选流水 `SUM(school_net_amount) > 0`（`<= 0` 抛 `400` 拒绝结算），生成结算批次号 `STL-...` 并推进为 `SETTLED`。

---

## 5. 接口清单与安全/审计契约

| 接口 | 权限 | 返回契约 | 审计 / 限流 |
| --- | --- | --- | --- |
| `GET /api/packages/public` / `/{id}` | `permitAll` | `R<List/VO>` | 仅返启审驾校 `ACTIVE` 班型 |
| `GET/POST/PUT/DELETE /api/packages/**` | `SCHOOL`（本校）/ `ADMIN` | `R<...>` | 写入口全 `@AuditLog(BILLING)` |
| `GET/POST/PUT /api/agreement-templates/**` | `SCHOOL` / `ADMIN` | `R<...>` | 写入口全 `@AuditLog(BILLING)` |
| `POST/GET /api/billing/orders/**`, `PUT /{orderNo}/cancel`, `POST /{orderNo}/sync-status` | `STUDENT` / `SCHOOL` / `ADMIN`（严格归属校验） | `R<...>` | `cancel` 标 `@AuditLog(BILLING)` |
| `GET /api/agreements/{id}`, `/{id}/archive` | 下单学员 / 所属驾校 / `ADMIN` | `R<VO>` / attachment流 | 强归属鉴权 + HTML 转义防 XSS |
| `POST /api/billing/bills/{billId}/pay` | `STUDENT`（本人账单） | `R<PaymentLaunchVO>` | `PublicRateLimitGuard.checkPaymentLaunch` |
| `POST /api/payments/alipay/notify` | `permitAll`（RSA2 验签） | **纯文本 `success`/`failure`** | ADR-0002 官方例外；`checkAlipayNotify` |
| `GET /api/payments/mock-cashier/info`, `POST /api/payments/mock-cashier/confirm` | `permitAll`（HMAC `sig` 验签） | `R<...>` | 仅 `mock.enabled=true` 可用；`checkMockCashier` |
| `POST/GET /api/billing/refunds/**`, `PUT /{id}/review`, `POST /{id}/retry` | `STUDENT` 申请撤销；`SCHOOL`/`ADMIN` 审重试 | `R<...>` | 全写入口 `@AuditLog(BILLING)` |
| `GET /api/billing/ledger/**`, `POST /api/billing/ledger/settle` | `SCHOOL` 仅查本校；`ADMIN` 全量与结算 | `R<...>` | `settle` 标 `@AuditLog(BILLING)` |
| `POST /api/billing/admin/reconcile` | `ADMIN` | `R<ReconcileSummaryVO>` | `@AuditLog(BILLING)` |

---

## 6. 前端架构与防回归边界

1. **路由与菜单（严守 `MainLayout.test.js` 4 组连续顺序）**：
   - `vue/src/router/routes.js` 在 `appChildRoutes` 的 `'教学与招生'` 组末尾（`teaching-ops` 之后、`venues` 之前）新增：
     ```js
     { path: 'billing', name: 'BillingCenter', component: () => import('@/views/billing/BillingCenter.vue'), meta: { title: '班型与学费', roles: ['ADMIN', 'SCHOOL', 'STUDENT'], group: '教学与招生', icon: 'Receipt' } }
     ```
   - 顶层公开路由在 `/:pathMatch(.*)*` (`NotFound`) **之前** 新增：
     ```js
     { path: '/mock-cashier', name: 'MockCashier', component: () => import('@/views/billing/MockCashier.vue'), meta: { public: true } }
     ```
   - `MainLayout.vue` 新增 `KEEP_ALIVE_VIEWS` 项 `'WsBillingCenter'` 并注册 `Receipt` 图标。
2. **独立 API 模块**：全部包 3 接口放在 `vue/src/api/billing.js`（零修改 `@/api/biz` 等既有模块）。
3. **不破坏既有页面与测试及 JWT 自动无感刷新**：
   - `BillingCenter.vue` 统一承接三角色核心交互（学员选班下单/分期付款/电子协议预览打印/退费申请；驾校班型配置/协议模板/订单与对账/退费审核/本校分账；管理员全平台订单对账/退费复核/虚拟分账结算确认）；
   - **付费自动建档后 JWT `schoolId` 同步刷新（防 `JwtAuthFilter` 401）**：`JwtAuthFilter` 要求 JWT 内的 `schoolId` 与数据库 `sys_user.school_id` 实时一致；因此 `MockCashier.vue` 在登录用户模拟支付确认成功后，以及 `BillingCenter.vue` 在支付宝回调 query（`out_trade_no`/`trade_no`）回跳挂载或检测到订单 `autoEnrolled === 1` 而 `!store.user?.schoolId` 时，必须调用 `await ensureFreshAccessToken({ forceRefresh: true })`（来自 `@/api/authSession`，不修改该文件）与 `await store.loadProfile?.()` 立即签发含新 `schoolId` 的 JWT 并刷新资料；
   - `EnrollmentSection.vue` 在原免费表单外新增独立样式按钮（使用专用 class `paid-checkout-action` 与 `data-testid="open-paid-checkout"`，**禁止**复用 `.primary-action`/`.secondary-action`，且未点击时不渲染新 `<input>`/`<select>`，100% 保护 `EnrollmentSection.test.js` 选择器）；游客点击时跳转 `/login?redirect=/&checkoutSchoolId=...`，学员登录后由 `HomePage.vue` 自动拉起 `PackageCheckoutDialog.vue`（弹窗仅在 `open === true` 时懒加载 `/api/packages/public`）；
   - `StudentDriving.vue` 增加「班型与学费」跳转按钮至 `/app/billing`（`onMounted` 零额外 API 请求）；
   - `AuditAndModeration.vue` 补充 `BILLING` 模块与全部包 3 审计动作中文标签。

---

## 7. 分里程碑并行实施与验收计划

- **Milestone 1（串行底座）**：`pom.xml` 引入 `alipay-sdk-java`（排除冲突传递依赖）、`V20261232`/`R20261232`、全部实体与 Mapper（含全部 `select*ForUpdate` 行锁方法）、`MediaStorageService`（补充 `AGREEMENT_DOC` 通用私密接口拦截）、`PaymentProperties`、`PaymentGateway` SPI（`AlipaySdkPaymentGateway` + `LocalSandboxMockPaymentGateway`）、`SecurityConfig` 与限流配置及底座单测。
- **Milestone 2（Wave 2A 并行：班型、电子协议与下单）**：`TrainingPackageService`、`TrainingAgreementService`（模板 XSS 净化、转义快照与 `ObjectStorageService` + `sys_media_file` 归档）、`TuitionOrderService`（含 `paidAmount == 0` 取消校验与顺序锁定）、对应 Controller 与单测。
- **Milestone 3（Wave 2B 并行：支付结算、对账、退款与分账）**：`PaymentSettlementService`（`order → bill → tx` 规范锁顺序、幂等入账、异常重复/关单/跨校入账自动转待审退款、自动建档、清理同用户其余 `PENDING_PAY` 订单与 IM 事件）、`PaymentCallbackService`、`PaymentReconcileScheduler`、`RefundService`、`StudentWithdrawalBillingHook`（`StudentTransferService` & `StudentPortalService` 兼容注入）、`SchoolLedgerService`（含按比例封顶手续费冲减与正净额校验）、对应 Controller 与单测。
- **Milestone 4（Wave 3：前端全链路页面与组件）**：`vue/src/api/billing.js`、`BillingCenter.vue`、`MockCashier.vue`（含 `ensureFreshAccessToken({ forceRefresh: true })` + `store.loadProfile()` 刷新）、`PackageCheckoutDialog.vue`（仅打开时懒加载）、`AgreementPreviewDialog.vue`（`sandbox=""` iframe 隔离预览与打印）、路由/侧栏/首页双通道入口/审计中文标签与全套 Vitest 单测。
- **Milestone 5（Wave 4：真库全链演练、浏览器 E2E 与交付收官）**：更新 `FlywayMySqlIntegrationTest.java`（含 `emptyDatabase...` `target("20261232")`、`existingDatabaseBaseline...` `baselineVersion("20261232") -> V20261233` 与 `v20261232ForwardRollbackAndReapplyDrill...`）完成 23 版本 MySQL 8.0.46 正反向零漂移验证并同步本地库 `v20261232`；跑通全量后端 Maven + JAR 校验、前端 Vitest + `vite build`、真实浏览器 `1280×800` 端到端测试；落盘验收证据、更新 `AGENTS.md` / `CODEBUDDY.md`、`--no-ff` 合并 `main` 并打 `post-saas-pkg3` 标签、推送 `origin`。

---

## 8. 包 3 验收标准（AC 清单：`AC-S3-01`–`AC-S3-12`）

| 编号 | 验收维度 | 通过条件 |
| --- | --- | --- |
| `AC-S3-01` | 远端同步与分支交付 | `git push origin main post-saas-pkg2` 成功；包 3 在 `feat/pkg3-packages-billing-and-alipay` 完成并 `--no-ff` 合并 `main` 且打标 `post-saas-pkg3` |
| `AC-S3-02` | 数据库加性迁移与零漂移 | `V20261232`/`R20261232` 在 MySQL 8.0.46 隔离库完成 23 版本全链与正反向零漂移校验（8 新表 `utf8mb4_unicode_ci` + `biz_enrollment` 2 列），本地 `jiakao_yidiantong` 同步 `v20261232`，打包 JAR 精确含 23 `V*.sql` / 0 `R*.sql` |
| `AC-S3-03` | 班型套餐与全款/分期账单 | 驾校可增删改启停班型套餐并配置全款或「定金+尾款/多期分期」计划（比例和=1，零分差）；各期独立生成 `biz_tuition_bill` 并严格按期次顺序支付 |
| `AC-S3-04` | 双通道报名兼容 | 原免费报名（`POST /api/student/enroll`）与人工线索录入完全保留；付费下单仅在支付回调/确认成功后幂等绑定 `sys_student`、插入 `APPROVED` `biz_enrollment`（带 `order_id`/`package_name`）并同步 IM 群 |
| `AC-S3-05` | 电子培训协议与存储归档 | 下单生成含版本/签署时间/脱敏双方的不可变协议快照及 SHA-256，联动包 2 `ObjectStorageService` + `sys_media_file` 归档存证，前端支持纯 CSS 打印与安全附件下载 |
| `AC-S3-06` | `PaymentGateway` SPI 与双实现 | `alipay-sdk-java:4.38.157.ALL` 零冲突集成（排除 `commons-logging` & `okhttp`），支持 `ALIPAY_*` 4 项配置沙箱/生产切换；无密钥自动降级 `LocalSandboxMockPaymentGateway` + 签名模拟收银台 `/mock-cashier` |
| `AC-S3-07` | PC/WAP 支付与 RSA2 幂等回调 | 支持 `PC_PAGE` (`alipay.trade.page.pay`) 与 `WAP_H5` (`alipay.trade.wap.pay`) 发起；`/api/payments/alipay/notify` 校验 RSA2 签名与金额并返纯文本 `success`/`failure`，重放回调幂等不重复入账/建档 |
| `AC-S3-08` | 定时对账查单与超时关单 | `PaymentReconcileScheduler`（受 `reconcile-enabled` 保护）与手动对账接口可查单补单（`COMPENSATED`）并关闭过期未付订单；`Return` 回跳可主动同步状态 |
| `AC-S3-09` | 原路退款与退学 Hook | 学员可发起退款申请、驾校/管理员审核后调用网关原路退款（含失败重试与部分退款冲减）；包 2 退学审批通过自动关停未付订单并为有余额已付账单生成待审退款单 |
| `AC-S3-10` | 校级虚拟分账与结算台账 | 每笔收款/退款自动按 `platform_fee_rate`（默认 0%）记入 `biz_school_ledger`；驾校仅可查看本校台账，管理员支持按校核对结算确认并生成结算批次号 |
| `AC-S3-11` | 安全、审计与前端契约 | 资金/套餐/退款/结算写操作 100% 标 `@AuditLog(BILLING)`；除 `/api/payments/alipay/notify` 外均 HTTP 200 + `R<T>`；`MainLayout.test.js` 4 组顺序零破坏；`vue/package.json` 0 新增依赖；全部新 API 位于 `vue/src/api/billing.js` |
| `AC-S3-12` | 全量回归、浏览器验证与交接 | 后端 `mvn test`、前端 `vitest` 与 `vite build` 全绿且用例数高于 `1,906 / 1,379` 基线；真实浏览器 `1280×800` 端到端闭环无控制台报错与未预期 4xx/5xx；落盘证据并更新 `AGENTS.md`/`CODEBUDDY.md` |
