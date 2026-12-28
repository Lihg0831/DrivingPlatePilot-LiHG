# 驾考直通车（驾考一点通）商用 SaaS 演进六包总路线图（v1.0）

- **日期**：2026-12-28
- **设计分支**：`docs/saas-evolution-roadmap-and-pkg1-design`
- **基准锚点**：`main`（`post-roadmap-portal-theme-and-exam-workbench`，Flyway 20 版本 `V20261229`，后端 1,806 tests / 前端 114 文件 1,322 tests）
- **状态**：已通过独立工程审校，待负责人终审批准（含包 1 细化设计 [2026-12-28-pkg1-security-governance-gateway-ci-design.md](2026-12-28-pkg1-security-governance-gateway-ci-design.md)）

---

## 1. 背景、定位与目标（Why）

截至 `V20261229`，本项目已完成 v2.0 阶段 0–6 重构、四角色 Fact-ID 锚定 Agent v2、首页 AI-First 问答与 Action Copilot、双集合 RAG 知识库、类微信多角色 IM、全五角色微观 AI 赋能 4 个交付包以及 12123 站内约考协同工作台。

项目下一阶段的明确演进目标为：**达到「中小驾校内部试点 / 演示级 MVP」标准，同时夯实「面向真实公众运营的商用驾培 SaaS 平台」架构底座**，并将全部三大类架构评审建议（核心技术优化空间、业务与安全缺失能力、高价值差异化增量）系统纳入改造范围。

### 核心目标（Goals）
1. **堵死商用上线前的安全与网关硬伤**：消除无审核注册入群、生产 SSE 缓冲截断、明文身份证号落库、无登出吊销与无登录防爆破等安全风险。
2. **补齐真实驾校教务与收费商业闭环**：引入班型套餐、学费订单、电子协议与**支付宝开放平台支付闭环（沙箱可免费学习演示、参数切生产）**；完善公安部 162 号令全量规则、预约时段区间防重叠、教练排班与教练车台账。
3. **打通移动端高频体验与富媒体能力**：在现有 Vue 3 单仓内落地**深度移动 H5 响应式 + PWA 离线刷题**，补齐统一对象存储（MinIO/本地/OSS）支撑头像、证件与 IM 图片/语音。
4. **放大 AI-First 架构优势并完成生产高可用收敛**：落地 AI FinOps 成本治理与模型路由、管理员黄金评测竞技场、生产轻量常驻 RAG（Qdrant），最终完成巨型类拆分、可观测性（Micrometer/Prometheus/OpenAPI/TraceId）与多实例水平扩展就绪。

### 非目标与反目标（Non-Goals & Anti-Goals）
- **不拆微服务、不更换 Spring AI Alibaba 底座、不引入 Dify**（继续遵守 `CODEBUDDY.md` 不可破坏约束）。
- **不另起独立微信小程序仓库**：移动端全部沉淀在现有 `vue/` 工程（H5 + PWA），与支付宝手机网站支付天然一致。
- **反目标（绝不能发生）**：
  - 不因接入外部商业服务导致本地开发环境无法零成本一键启动或单测依赖公网；
  - 不删减测试换绿；对于明确断言「已被新安全策略废除的旧不安全行为」（如无执照自助注册、数据库明文存身份证）的存量用例，须在对应交付包中将其**同步更新为断言新安全契约**，而非删除；既有核心锁定契约（侧栏 4 组菜单、首页 13 工具、`BizAiMessage` 锁定列、`golden/v1`、`agent-graphs.yml`、加性 Flyway 迁移）严禁破坏；
  - 不允许任何密钥、支付私钥、邮箱授权码或真实身份证号泄露进 Git、API 响应、前端日志或服务端日志。

---

## 2. 方案比选与路线决策（Approaches）

针对全部 18 项跨领域改造，评审阶段比较了三条实施路线：

| 方案 | 组织方式 | 权衡与取舍 | 结论 |
| --- | --- | --- | --- |
| **路线一：风险与依赖驱动的 6 包渐进式商用演进** | 按「安全与网关止血 + CI → 统一存储与核心教务 → 班型账单与支付宝支付 → 多车型/实操模拟/H5+PWA → AI FinOps/评测竞技场/Qdrant RAG → 巨型类重构/可观测性/多实例外置」逐包独立分支交付 | 每包职责纯净、依赖单向、回滚粒度小；安全底线与 CI 最先到位，中段持续交付可见业务亮点，收尾统一收敛大类避免反复返工。总跨度为 6 个迭代包。 | **已采纳（负责人选定）** |
| **路线二：基建先行** | 先做巨型类拆分、Redis 多实例外置、Prometheus/OpenAPI，再做业务与支付 | 底层最早清爽，但前期长期无可见业务价值，且拆完的结构在后续叠加支付/排班/多车型时仍须二次修改。 | 放弃 |
| **路线三：商业试点极速切片** | 首包捆绑安全审核 + OSS 存储 + 支付宝支付一起交付 | 最快跑通收款演示，但单包同时耦合安全认证、对象存储、支付外部回调三套高复杂度链路，排障与回归爆炸半径过大。 | 放弃 |

---

## 3. 跨六包共享架构原则与外部商业服务边界

### 3.1 外部商业服务接入原则（负责人已确认：方案 A）
全系列坚持 **「商用 SPI 抽象 + 零付费真实可跑默认实现 + 云厂商即插即用」**：

| 外部能力 | 统一 SPI | 零付费默认实跑实现（开发/试点） | 生产/云厂商即插即用适配 | 开发自治度与负责人仅需配合项 |
| --- | --- | --- | --- | --- |
| **在线支付**（包 3） | `PaymentGateway` | **支付宝开放平台沙箱**（官方 Java SDK，支持 PC + WAP 支付、RSA2 回调验签、查单、退款）；未配置密钥时自动降级 `LocalSandboxMockPaymentGateway`（仅显式开关或非生产允许） | 修改 `ALIPAY_GATEWAY_URL` + 正式 AppId/RSA2 密钥即切支付宝生产 | **100% 代码/SDK/单测由 AI 自主完成**；负责人仅需 3 分钟登录支付宝开放平台沙箱复制 4 项配置进 `.env.local.ps1` |
| **验证码与邮件通知**（包 1/4） | `VerificationChannel` / `ExternalNotifyChannel` | **真实 SMTP 邮件**（`spring-boot-starter-mail`，支持 QQ 邮箱 / 163 邮箱 SSL 465 真实发信）+ Webhook + `.ics` 日历导出；未配置账号时降级 `DevLogVerificationChannel` | 预留 `AliyunSmsVerificationChannel` SPI 适配 | **100% 代码/模板/单测由 AI 自主完成**；负责人仅需在 QQ 邮箱开启 SMTP 并复制 16 位授权码进 `.env.local.ps1` |
| **对象存储**（包 2） | `ObjectStorageService` | **MinIO（S3 协议）+ 本地磁盘安全存储兜底**（签名 URL / 流式代理读取，防路径穿越） | 同一套 S3 协议配置直切 **阿里云 OSS / 腾讯云 COS** | **100% 自主完成**（含 Compose MinIO 服务与本地零依赖降级） |
| **生产向量库**（包 5） | `RagVectorStore` | 保留现有 **Milvus**，新增轻量 **Qdrant** 适配 + Compose `rag` Profile | 任意托管 Qdrant / Zilliz Cloud 改连接配置即可 | **100% 自主完成** |
| **多实例状态协同**（包 6） | `RealtimeFanout` / `DistributedRateLimiter` / `AgentTaskQueue` | 单机默认兼容（`REDIS_ENABLED` 不可用优雅降级本地） | 复用 Compose 已有 **Redis 7** 实现 Pub/Sub + Lua + Stream | **100% 自主完成** |

### 3.2 不可破坏的既有契约（全六包共同红线）
1. **侧边栏 4 组菜单不变**（`MainLayout.test.js` 锁定 `['概览与智能', '教学与招生', '考试与题库', '平台与治理']`）：后续所有新增页面（如入驻审核、操作审计、班型订单、教练车台账、AI 成本与评测台）全部作为子路由挂入这 4 个连续分组内，或内嵌为现有页面 Tab。
2. **`HomeChatToolCatalog` 固定 13 工具、`BizAiMessage` 锁定字段集、`golden/v1/` 与 `agent-graphs.yml` 零破坏**：除包 5 在只读回放中消费 `golden/v1/` 外，绝不改写黄金集夹具与旧历史表结构。
3. **HTTP 200 + `R<T>` 统一信封**（ADR-0002）：除 Actuator、SSE、二进制下载与支付宝官方要求返回纯文本 `success`/`failure` 的异步回调端点 `/api/payments/alipay/notify` 外，其余业务 JSON 接口一律沿用 `R<T>`。
4. **数据库迁移严格 Additive-Only**：每个包成对提供 `V*.sql` 与 `R*.sql`，并在真实 MySQL 8 隔离库完成全链正向 + 回滚重放零漂移验证。
5. **移动端形态统一**：所有新旧高频页面在包 4 中统一于 `vue/` 工程实现深度移动 H5 响应式（375px–430px 竖屏）+ 底部 TabBar + PWA 离线刷题。

---

## 4. 六包全景交付规划与迁移节奏

| 交付包 | 分支名与锚点标签 | 核心范围（全覆盖 18 项建议） | 规划 Flyway 迁移 | 依赖关系 |
| --- | --- | --- | --- | --- |
| **包 1｜安全准入、全站风控、网关修复与 CI 门禁** | `feat/pkg1-security-governance-gateway-ci` / `post-saas-pkg1` | Nginx 全部 5 条 SSE + WS + gzip/安全头 + 404 路由；驾校/教练审核与邀请码；登出吊销 + Refresh Token + 图形验证码/防爆破 + QQ 邮箱 SMTP 找回密码 + 公共限流；身份证 AES-GCM 加密 + `sys_audit_log` + 内容风控举报；GitHub Actions CI | `V20261230` / `R20261230` | 无前置（立即启动） |
| **包 2｜统一对象存储、富媒体 IM 与核心教务闭环** | `feat/pkg2-storage-media-im-and-teaching-ops` / `post-saas-pkg2` | `ObjectStorageService`（MinIO/本地/S3-OSS）+ 证件/头像/题库图/IM 图片与语音消息；162 号令 3 年有效期/5 次上限/可配学时；预约区间防重叠 + 教练周排班请假 + 教练车资产台账；换教练/退学流转 + 分阶段评价与申诉 | `V20261231` / `R20261231` | 依赖包 1 审核流与审计底座 |
| **包 3｜班型套餐、学费账单与支付宝支付闭环** | `feat/pkg3-packages-billing-and-alipay` / `post-saas-pkg3` | 驾校班型配置、学费报名订单、分期/退费账单、电子培训协议；**平台统一收款 + 校级虚拟分账台账**；**双通道兼容（保留免费报名建档 + 支持「选班下单 → 支付回调自动建档」）**；支付宝开放平台 Java SDK（沙箱默认/生产可切）PC+WAP 支付、RSA2 异步回调验签、幂等入账、定时对账查单、原路退款与沙箱模拟兜底 | `V20261232` / `R20261232` | 依赖包 1 审计与包 2 存储（合同/票据） |
| **包 4｜多车型题库、轻量实操模拟与深度移动 H5 + PWA** | `feat/pkg4-multi-license-sim-mobile-pwa` / `post-saas-pkg4` | 准驾车型（C1/C2/A/B/D/E/F）与地区题库（`biz_question` 加性追加可空 `license_types`/`region_code`，历史 `NULL` 视为通用 C1/C2 零影响 `golden/v1`，内置精选多车型示例种子题 + 管理员批量导入）；顺序断点续刷、背题模式、标志/手势专项、打卡热力图；通勤语音听题 + AI 口诀播报；纯 SVG 科二点位模拟器；全高频页 375px 移动 H5 + 底部 TabBar + PWA 离线刷题 + `.ics` 日程导出与站外邮件/Webhook 提醒 | `V20261233` / `R20261233` | 复用包 1 邮件通道与包 3 手机 WAP 支付 |
| **包 5｜AI FinOps 成本路由、模型竞技场与生产常驻 RAG** | `feat/pkg5-ai-finops-eval-arena-and-qdrant` / `post-saas-pkg5` | AI Token 成本核算看板、日/月预算软硬熔断与自动分级路由（`model-tiering`）；管理员黄金评测竞技场（Web 回放与多模型四象限对比）；轻量 Qdrant `RagVectorStore` + Compose `rag` Profile；`dev/demo` 沙箱一键重置与五角色快切条 | `V20261234` / `R20261234` | 依赖前 4 包新增 AI/路由入口稳定 |
| **包 6｜结构收敛、全链路可观测性与多实例水平扩展** | `feat/pkg6-refactor-observability-and-scaling` / `post-saas-pkg6` | 拆分 `L2GraphExecutionPipeline`/`BusinessDashboardAssembler` 等超千行类与前端大 SFC；替换 `Dashboard.vue` ECharts 为纯 SVG 并卸载；瘦身 `hutool-all` 与退役旧 `@Deprecated` 同步入口；Micrometer/Prometheus（含按 `R.code` 业务错误率与 LLM TTFT）+ JSON 日志 `traceId` + SpringDoc OpenAPI；更新 ADR-0001 + WS Redis Pub/Sub / Redis Lua 限流 / 分布式任务队列 + 高频表冷热归档 | `V20261235` / `R20261235`（按需） | 收官整合 |

---

## 5. 统一交付与验收纪律

每包独立走完「详细设计评审 → 实施计划 → 独立分支 TDD 实现 → 独立代码审查与真实浏览器复测 → 验收证据落盘（`docs/superpowers/evidence/`）→ 更新 `AGENTS.md` / `CODEBUDDY.md` → `--no-ff` 合并 `main` 并打锚点标签」闭环，确保主干任意时刻可一键运行、可部署、可演示。
