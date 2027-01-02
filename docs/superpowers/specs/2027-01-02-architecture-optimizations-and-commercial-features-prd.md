# 驾考直通车 — 架构级优化与高价值商用功能需求文档（PRD / SPEC）

- **文档版本**：v1.0
- **编写日期**：2027-01-02
- **基线版本**：`main`（商用 SaaS 演进包 1–6 收官 + 五角色全流程真实浏览器体验修复分支）
- **文档目标**：将 10 年经验架构设计师深度评估识别的 **7 项架构级可优化点** 与 **4 项高价值缺失商用功能** 转化为可执行、可拆包、可验收的工程需求规格，便于后续按优先级排期开发。

---

## 一、背景与总体原则

经真实五角色（游客/学员/教练/驾校/管理员）浏览器全流程走查与全仓代码审计，「驾考直通车」当前已具备生产级试点/商用 MVP 能力：
- 业务领域完整度 **8.5/10**（908 个 Java 文件 / 33 个包、26 份 Flyway 迁移）
- AI 工程化深度 **9.2/10**（L2/Supervisor 双编排、Fact-ID 事实锚定、Milvus/Qdrant 双适配、FinOps 成本熔断、104 条黄金评测竞技场）
- 性能与水平扩展 **8.2/10**（Redis 7 四项 SPI、冷热归档表、零 ECharts/Hutool）
- 安全与合规 **7.8/10**、运维与 SRE **6.5/10**、移动端与商业增长 **6.0/10**

**不可破坏约束（继承自项目规则）**：
1. 表结构变更一律采用加性 Flyway 迁移（`V*.sql` 配对回滚 `R*.sql`），禁止修改已发布迁移，禁止在 `V*.sql` 中写入演示 `INSERT INTO`，禁止破坏 `biz_review.uk_student_user` 唯一约束。
2. 所有外部三方通道（短信、OCR、保险）必须采用 **SPI + 未配置优雅降级（本地模拟/日志桩）** 设计，确保无密钥环境下 CI 与本地开发零报错运行。
3. 严禁泄露真实敏感信息（手机号、身份证号、密钥、保单隐私字段）至前端明文日志、AI Prompt 或未脱敏导出文件。
4. 新增前端可视化继续遵循纯 SVG/CSS 轻量路线，不回引 ECharts/zrender 等重型依赖。

---

## 二、架构级可优化点需求（OPT-01 ~ OPT-07）

### OPT-01：超千行核心服务与前端 SFC 模块化拆分
- **现状痛点**：
  - 后端仍有 10 个超千行类：`ChatAiCopilotService.java`（1,491）、`L2AuthorInvocationSupport.java`（1,219）、`MockExamService.java`（1,191）、`HomeChatReadRepository.java`（1,185）、`QuestionAiService.java`（1,166）、`FeedbackAiTriageService.java`（1,161）、`ChatMessageService.java`（1,161）、`AgentGraphRunService.java`（1,095）、`FinopsUsageService.java`（1,092）、`SandboxResetService.java`（1,018）。
  - 前端仍有多个超千行 SFC：`BillingCenter.vue`（1,765）、`UserList.vue`（1,595）、`Login.vue`（1,313）、`HomePage.vue`（1,275）、`TeachingOps.vue`（1,267）、`QuestionList.vue`（1,128）、`Dashboard.vue`（1,117）。
- **改造要求**：
  - **第一批（优先）**：拆分 `ChatAiCopilotService`（拆为答复草稿/群聊总结/事实构建器 3 个协作者）、`MockExamService`（拆为会话管理/判题评分/历史复盘补全 3 个服务）、`BillingCenter.vue`（拆为套餐/订单账单/退款/协议/分账台账 5 个子组件 + `useBillingState.js`）、`UserList.vue`（拆为用户表/审批/邀请码抽屉）。
  - **约束**：对外 REST API、前端路由及既有 `data-testid` / `wrapper.vm.*` 契约 100% 兼容。
- **验收标准（AC）**：
  - 目标拆分文件单文件行数均降至 `<= 550` 行；
  - 前后端既有全量单测与构建零回归；
  - 新增模块级单元测试覆盖率不低于拆分前基线。

### OPT-02：统一包结构（垂直分包收敛）与 ArchUnit 边界守护
- **现状痛点**：`com.jiakao.ydt` 混用新模块垂直分包（`billing`/`chat`/`finops`/`examai`）与旧代码水平分层（`dto` 74 / `mapper` 38 / `controller` 35 / `entity` 35 / `service` 29），缺乏自动化的跨域依赖防退化门禁。
- **改造要求**：
  - 新增 `ArchUnit` 依赖规则测试（仅 `test` scope 依赖，不影响生产包体积）：
    1. 禁止 `controller` 直接注入 `mapper`；
    2. 禁止业务域包逆向依赖 `controller`；
    3. 禁止新领域包（`sms`/`ocr`/`insurance`/`compliance`）之间产生循环依赖。
  - 制定《领域包演进指南》：新增功能一律按领域垂直分包，旧代码仅在触及重构时渐进迁移。
- **验收标准（AC）**：
  - `mvn test` 自动执行 `ArchitectureBoundaryTest` 且全绿；
  - 无新增循环依赖。

### OPT-03：生产网关（Nginx）TLS、安全头与限流加固
- **现状痛点**：`deploy/nginx.conf` 与 `deploy/host-nginx.conf` 仅监听 80 端口，缺少 TLS 1.2/1.3、HSTS、CSP 和 `/api/auth/**`、`/api/payments/**` 的 `limit_req_zone`；`host-nginx.conf` 遗漏 `X-Content-Type-Options` / `X-Frame-Options` / `Referrer-Policy` / `Permissions-Policy`。
- **改造要求**：
  - 提供 `deploy/nginx-tls.conf.template`（支持 TLS 1.2/1.3、HTTP→HTTPS 301 重定向、HSTS、兼容高德地图/支付宝/对象存储的 CSP）；
  - 将基础安全响应头镜像同步至 `deploy/host-nginx.conf`；
  - 配置 `limit_req_zone`：对 `/api/auth/login`、`/api/auth/sms/send`、`/api/auth/captcha` 设置 burst 限流，对 `/api/payments/alipay/notify` 保留充足吞吐避免误拦截回调；
  - 更新 CI `migration-hygiene` 网关契约校验脚本，覆盖 `host-nginx.conf` 安全头检查。
- **验收标准（AC）**：
  - `nginx -t` 语法校验通过；
  - CI 同时校验 `nginx.conf` 与 `host-nginx.conf` 安全头与 1 WS + 5 SSE 零缓冲配置。

### OPT-04：Redis 淘汰策略隔离与多实例生产编排
- **现状痛点**：`deploy/docker-compose.yml` 中 Redis 仅 `64m` 且使用 `allkeys-lru`，同一实例混放缓存与 **Refresh Token、限流计数、WebSocket 扇出、Agent ZSet 租约锁**，内存吃紧时可能静默驱逐安全状态与分布式锁。
- **改造要求**：
  - 新增 `deploy/docker-compose.prod.yml`（覆盖开发/单机 demo 默认配置）：
    - `redis-state`（`noeviction`，开启 AOF 持久化）：承载 Refresh Token、OTP 验证码、限流计数、Agent 租约锁与 Pub/Sub；
    - `redis-cache`（`allkeys-lru`）：承载题库解析、AI 讲题热缓存、公开榜单缓存；
    - 后端内存调整为生产推荐档位（`-XX:+UseG1GC`），强制 `OBJECT_STORAGE_PROVIDER=s3`（禁止生产默认本地盘）。
  - 后端支持可选 `spring.data.redis.state.*` 与默认缓存隔离配置，未配置双实例时无缝回落单实例。
- **验收标准（AC）**：
  - 本地单实例模式零配置回归；
  - `docker compose -f deploy/docker-compose.yml -f deploy/docker-compose.prod.yml config` 校验通过。

### OPT-05：SRE 容灾备份与可观测性监控栈
- **现状痛点**：仓库目前零数据库定时备份/恢复演练脚本，零 Prometheus/Grafana/Alertmanager 编排与告警规则。
- **改造要求**：
  - 在 `scripts/ops/` 新增：
    - `mysql-backup.sh`：执行 `mysqldump --single-transaction --routines --triggers` → gzip → AES-256 加密 → 上传 S3/MinIO，保留近 14 天日备 + 近 6 月月备；
    - `mysql-restore-drill.sh`：将指定备份恢复至临时隔离库并输出表行数与 Flyway 版本校验报告；
    - `docs/ops/mysql-backup-restore-runbook.md`：记录 RPO/RTO 目标与季度演练流程。
  - 新增 `deploy/observability/` 与 Compose `profiles: ["observability"]`：
    - `prometheus.yml`（抓取 `/api/actuator/prometheus`，受内部网络隔离或 Bearer Token 保护）；
    - `alerts.yml`（API 5xx 率 > 1%、AI 降级率 > 15%、支付对账失败、MySQL 连接池饱和、日预算达 80%/100%）；
    - `grafana-dashboard-ydt.json`（开箱即用核心业务与 AI 观测大盘）。
- **验收标准（AC）**：
  - `mysql-backup.sh` 与 `mysql-restore-drill.sh` 在隔离库实测通过且 checksum 一致；
  - Prometheus 规则文件通过 `promtool check rules`。

### OPT-06：CI 门禁升级（实库 Flyway IT、E2E 冒烟与依赖漏洞扫描）
- **现状痛点**：`.github/workflows/ci.yml` 未包含 MySQL 8 Service Container 的 Flyway 全链+回滚集成测试、Playwright 核心冒烟及依赖 CVE 扫描。
- **改造要求**：
  - 在 `.github/workflows/ci.yml` 新增 3 个 Job（可设 `needs` 并行加速）：
    1. `mysql-flyway-it`：拉起 `mysql:8.0` Service Container，跑完整 `V*.sql` 升版 + 最新 `R*.sql` 回滚再升版验证；
    2. `playwright-smoke`：关键路径（游客首页、登录、学员刷题、管理员看板）无报错冒烟；
    3. `security-scan`：接入 Dependabot 配置或 `trivy fs` / OWASP 依赖高危漏洞门禁（`CRITICAL` 阻断，`HIGH` 告警）。
  - 核查历史缺失配对回滚脚本（如 `V20260915`）并在变更说明中登记。
- **验收标准（AC）**：
  - PR 触发 CI 全 6 Job 正常运行且耗时控制在 `<= 12 min`。

### OPT-07：开箱演示种子数据规范化
- **现状痛点**：真实浏览器走查发现 `南湖驾校` 等 8 所驾校默认 `0` 个在售班型套餐（导致学员端无法体验选班下单/分期/协议），且黄金评测竞技场与审计风控 3 个 Tab 初始均为空态。
- **改造要求**：
  - 严禁写入 Flyway `V*.sql`；扩展受 `@Profile({"dev","demo"})` 与 `app.sandbox.enabled=true` 双控的幂等种子/重置服务（`SandboxResetService`），并在管理员端提供受控「一键初始化演示套餐」按钮：
    - 每所演示驾校默认发布 2 个班型套餐（C1 经济班全款 / C1 无忧分期班 2 期）；
    - 默认内置 1 份培训协议模板；
    - 可选生成 1 条确定性模拟黄金评测基线报告与若干脱敏审计日志样本。
- **验收标准（AC）**：
  - 新启演示环境后，学员无需手动后台造数据即可完整跑通「选班 → 下单 → 模拟支付 → 生成协议 → 退款」闭环。

---

## 三、缺失的高价值商用功能需求（FEAT-01 ~ FEAT-04）

### FEAT-01：真实短信 OTP 通道（阿里云 / 腾讯云短信）
- **背景与目标**：当前 `AliyunSmsVerificationChannel.java` 为未实现桩（抛 `UnsupportedOperationException`）。需补齐生产可用的真实短信验证码能力，支撑**手机号快捷登录、注册绑定手机号、找回密码及关键节点短信触达**。
- **核心功能范围**：
  1. **通道适配器实现**：
     - 完成 `AliyunSmsVerificationChannel`（阿里云 Dysmsapi，纯 JDK/官方轻量 SDK）与可选 `TencentSmsVerificationChannel`；
     - 保留 `DevLogVerificationChannel` 作为无密钥本地/CI 安全降级通道；
     - 支持 `SMS_PROVIDER=aliyun|tencent|devlog` 配置切换，密钥支持环境变量注入（严禁硬编码）。
  2. **验证码生命周期与防刷风控**：
     - 6 位数字 OTP，Redis（`noeviction` 状态库）存储 SHA-256 哈希，有效期 5 分钟，单次使用立即销毁；
     - 多维频控：单手机号 60s 冷却 / 每小时 ≤5 条 / 每日 ≤10 条；单 IP 每小时 ≤20 条；
     - 发送前必须通过现有纯 SVG 图形验证码校验（防短信轰炸）。
  3. **业务接入场景**：
     - `/login` 支持「账号密码 / 手机验证码」双 Tab 登录（未注册手机号按策略提示注册或自动建学员账号）；
     - 报名成功、预约确认、考前 24h 提醒联动复用包 4 `ExternalNotifyChannel` SPI，新增 `SMS` 通知渠道偏好开关。
  4. **数据模型（加性迁移）**：
     - `sys_sms_send_log`（`id`, `phone_hash`, `phone_masked`, `biz_type`, `provider`, `send_status`, `vendor_msg_id`, `error_code`, `ip_hash`, `created_at`）。
- **验收标准（AC）**：
  - 未配短信密钥启动不报错，自动走 `devlog`；
  - 图形验证码缺失或超频次时准确返回 `429`/中文提示；
  - 验证码错误 ≥5 次自动作废当次 OTP；
  - 日志与数据库严格不存明文 OTP 与明文手机号（仅 `phone_masked` + `phone_hash`）。

---

### FEAT-02：证件 OCR 自动识别（身份证 / 体检表 / 营业执照 / 教练证）
- **背景与目标**：减少学员报名与驾校/教练入驻时的手动录入成本与错填率，提升入驻转化与审核效率。
- **核心功能范围**：
  1. **统一 `OcrRecognitionService` SPI**：
     - 支持适配器：`AliyunOcrAdapter` / `BaiduOcrAdapter`（按环境变量启用）+ `LocalMockOcrAdapter`（无密钥测试/演示环境降级）；
     - 支持 4 类证件类型：`ID_CARD_FRONT`（姓名/性别/出生/住址/身份证号）、`MEDICAL_CERT`（体检机构/合格结论/体检日期/视力辨色）、`BUSINESS_LICENSE`（企业名称/统一社会信用代码/法定代表人/有效期）、`COACH_LICENSE`（教练姓名/准教车型/证号/发证日期）。
  2. **端到端交互流**：
     - 前端上传证件图时先经现有 `ObjectStorageService`（魔数校验 + 私有桶短时签名 URL）；
     - 点击「智能识别自动填表」触发 `POST /api/ocr/recognize`，返回结构化字段 + **置信度（0–100%）**；
     - 低置信度字段（`< 85%`）在表单中高亮琥珀色提醒人工复核，**永远由用户确认后才落库**（Human-in-the-Loop）；
     - 识别结果若含身份证号，落库前强制复用包 1 `AES-256-GCM + AAD` 加密与 HMAC 盲索引。
  3. **驾校/管理员审核提效**：
     - 入驻审核详情抽屉并行展示「证件原图（水印预览）+ OCR 提取结果 + 用户填报值差异高亮」，一键标注“一致/存疑”。
  4. **数据模型（加性迁移）**：
     - `biz_ocr_task_log`（`id`, `user_id`, `doc_type`, `media_file_id`, `provider`, `status`, `avg_confidence`, `extracted_diff_flag`, `cost_cents`, `created_at`，**禁止明文存储身份证号或完整 OCR 原始 JSON**）。
- **验收标准（AC）**：
  - 仅允许登录态或受限入驻会话调用，单用户每分钟 ≤6 次防刷；
  - 图片大小/MIME/Magic Byte 非法时拒绝并返回清晰中文提示；
  - 审核对比视图正确高亮人工篡改字段。

---

### FEAT-03：基于学情数据的「通过率预测」与「不过包赔」考试险联动
- **背景与目标**：将平台已积累的高密度学情数据（模考成绩轨迹、错题遗忘权重、科目二/三已修学时、考场通过率、教练历史带教均值）转化为高感知的学员备考工具与平台/驾校高毛利增值变现能力。
- **核心功能范围**：
  1. **确定性可解释「通过率预测引擎」（零黑盒幻觉）**：
     - 输出 `predictedPassRate`（`0–100%`）、置信区间/数据完整度（样本不足 `< 3` 次模考时显式提示“数据积累中”）、风险等级（`LOW` / `MEDIUM` / `HIGH`）及 **Top 3 提分杠杆因子**（例如：“近 3 次科一均分 86，再练 15 题高速公路章节预计 +7%”）；
     - 特征权重由可配置策略驱动（近期加权均分、标准差稳定性、高频错题清零率、有效训练学时达标率、教练历史带教通过率）；
     - 前端使用**纯 SVG 半圆仪表盘 + 贡献度条形图**在 `/app/my-driving`、`/app/exam-reg`（12123 约考前）及教练备课卡（`#7B`）展示；
     - 定期回写 `predicted_rate` vs 实际考试结果（`PASSED`/`FAILED`），在管理员端展示模型校准偏差（Brier Score / 区间命中率）。
  2. **「不过包赔」考试险联动（Insurance SPI）**：
     - 定义 `ExamInsuranceGateway` SPI（`quote` 询价 / `issuePolicy` 投保 / `queryPolicy` 查询 / `submitClaim` 理赔），内置 `LocalMockInsuranceGateway` 供本地/沙箱演示；
     - 业务入口：
       - 驾校班型套餐（`/app/billing`）支持勾选「含不过包赔增值保障」；
       - 学员在 `/app/exam-reg` 发起正式报考且预测通过率低于阈值（或自愿勾选）时，展示**非强制、清晰告知条款**的考试险推荐卡；
     - 理赔自动协同：当考场报考状态被驾校/管理员标记为 `FAILED`（考试未通过）且学员存在有效保单时，自动生成理赔待办并推送提醒中心通知，学员一键提交补考费凭证发起理赔。
  3. **数据模型（加性迁移）**：
     - `biz_pass_rate_snapshot`（`id`, `student_id`, `subject`, `predicted_rate`, `confidence_level`, `risk_level`, `factors_json`, `actual_passed`, `snapshot_time`）；
     - `biz_insurance_policy`（`id`, `policy_no`, `student_id`, `order_id`, `exam_reg_id`, `provider`, `subject`, `premium_cents`, `coverage_cents`, `status`, `issued_at`, `expires_at`）；
     - `biz_insurance_claim`（`id`, `claim_no`, `policy_id`, `student_id`, `fail_exam_reg_id`, `evidence_media_id`, `claim_cents`, `status`, `reviewer_note`, `created_at`）。
- **验收标准（AC）**：
  - 严格遵守“禁止编造虚假通过率承诺”合规原则，页面显式标注“预测仅供参考，不构成官方通过承诺”；
  - 保险推荐不得默认勾选（严守消费者知情同意权）；
  - 同一保单幂等防重复投保与重复理赔；
  - 教练仅可查看名下学员预测结果，学员仅可查看本人保单。

---

### FEAT-04：合规中心（PIPL 个人信息保护法与站点合规）
- **背景与目标**：满足《个人信息保护法》（PIPL）及国内互联网信息服务上线要求，建立可审计的用户知情同意、数据导出与被遗忘权（注销擦除）闭环。
- **核心功能范围**：
  1. **版本化协议与知情同意留痕**：
     - 支持管理员发布带版本号（如 `v1.0`、`v1.1`）的《隐私政策》《用户服务协议》《第三方数据共享清单（高德/支付宝/短信/OCR/保险）》；
     - 注册/首次登录/协议重大版本更新时弹窗引导用户明示同意（**不得默认勾选**）；
     - 服务端不可篡改记录 `consent_version`、`action`（`ACCEPT`/`WITHDRAW`）、`ip_hash`、`user_agent`、`created_at`。
  2. **个人数据导出（数据可携带权）**：
     - 学员/教练在 `/app/profile` 或合规中心发起「导出我的个人数据」（生成脱敏 JSON/ZIP 含基本资料、报名、预约、培训、模考与同意记录），采用异步任务 + 24h 过期私有签名下载链接，严禁暴露加密密钥与系统内部字段。
  3. **账号注销与个人信息擦除（被遗忘权）**：
     - 前置安全校验：短信/邮箱 OTP 二次验证 + 无未结清学费账单/进行中退款/进行中考试险理赔；
     - 执行 7 天冷静期（冷静期内可随时撤销注销）；
     - 到期后由定时任务执行不可逆匿名化擦除：
       - `sys_user` / `sys_student` 个人字段（姓名、手机、邮箱、身份证密文、头像、盲索引）置空或不可逆脱敏为 `已注销用户#<id>`；
       - 吊销全部 Refresh Token 与会话（`token_version++`）；
       - 依法保留必要的财务账单/审计脱敏流水（标注法定留存期限）。
  4. **站点备案与隐私声明入口**：
     - 全站门户页脚支持环境变量动态配置 `ICP_BEIAN_NO`、`PUBLIC_SECURITY_BEIAN_NO` 与直达 `/legal/privacy`、`/legal/terms` 的公开只读页。
  5. **数据模型（加性迁移）**：
     - `sys_legal_document`（`id`, `doc_type`, `version`, `title`, `content_md`, `effective_at`, `is_current`, `created_by`）；
     - `sys_user_consent_log`（`id`, `user_id`, `doc_type`, `version`, `action`, `ip_hash`, `ua_summary`, `created_at`）；
     - `biz_account_deletion_request`（`id`, `user_id`, `status`, `cooldown_until`, `reason`, `verified_by_channel`, `executed_at`, `created_at`）。
- **验收标准（AC）**：
  - 未同意最新协议的账号无法绕过网关调用受保护写接口（可配置强制/提示模式）；
  - 注销冷静期内重新登录有清晰撤销入口；
  - 匿名化任务幂等执行且保留财务账务完整性；
  - 所有合规操作接入现有 `@AuditLog`。

---

## 四、推荐分期实施路线图

| 阶段 | 包含编号 | 预计周期 | 核心交付目标 |
| :--- | :--- | :---: | :--- |
| **Phase 1：稳态与安全底座** | `OPT-03`、`OPT-04`、`OPT-05`、`OPT-07` | 1–2 周 | Nginx TLS/安全头/限流、Redis 状态与缓存隔离、MySQL 备份恢复与监控栈、开箱演示种子数据 |
| **Phase 2：真实触达与合规底线** | `FEAT-01`、`FEAT-04`、`OPT-06` | 2–3 周 | 真实短信 OTP、PIPL 合规中心（协议留痕/导出/冷静期注销）、CI 实库 Flyway IT 与漏洞扫描 |
| **Phase 3：效率与商业变现** | `FEAT-02`、`FEAT-03` | 2–3 周 | 证件 OCR 自动填表与审核比对、通过率预测引擎 + 「不过包赔」考试险联动 |
| **Phase 4：代码健康度收敛** | `OPT-01`、`OPT-02` | 持续迭代 | 拆解前 4 大超千行文件（`ChatAiCopilotService`/`MockExamService`/`BillingCenter`/`UserList`）并上线 ArchUnit 守护 |

---

## 五、风险与依赖说明

1. **三方商用资质**：阿里云/腾讯云短信签名与模板审核、OCR 企业实名认证、考试险合作机构签约均需提前申请，开发阶段通过 SPI 降级适配器解耦。
2. **数据合规边界**：身份证 OCR 与隐私导出涉及敏感个人信息，务必复用既有 `AES-256-GCM + AAD` 与私有对象存储短时签名机制，上线前建议由法务复核协议文本与法定留存期。
3. **预测模型冷启动**：新学员样本 `< 3` 次模考时，不得给出误导性精确百分比，应回退展示“数据积累中，完成 3 次模考后解锁预测”。
