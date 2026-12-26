# AGENTS.md — 驾考一点通（DrivingTest-snapshot）

新会话自动加载入口。本项目完整规则以 `CODEBUDDY.md` 为准，本文件负责导航、当前阶段状态与强约束摘要。

## 开工前必读（按顺序）

1. `CODEBUDDY.md` — 项目规则、当前状态、不可破坏约束、下一阶段启动要求
2. `docs/项目重构计划书.md` **v1.6** — 总路线与边界（含 §0.4 阶段 2 复盘、角色通俗化视图与阶段 4/5 顺位调整）
3. `docs/refactor-specs/README.md` **v2.0** — 需求 ID / AC 编号、使用规则、并行分支协调（§2.6）、本机 Maven 调用约定（§七）、v2.0 重规划映射（§八）
4. 已完成阶段验收证据：
   - 阶段 0：`docs/superpowers/evidence/2026-11-24-refactor-baseline.md`（已签字通过）
   - 阶段 1：`docs/superpowers/evidence/2026-12-06-stage1-verification.md`（已全量验收合并，含 `AC-01-01`~`AC-01-12` 与数据库迁移记录）
   - 阶段 2B：`docs/superpowers/evidence/2026-12-07-stage2b-verification.md`（已全量验收合并，含 `AC-2B-01`~`AC-2B-10`、Flyway 实库零漂移验证）
   - 阶段 2A：`docs/superpowers/evidence/2026-12-07-stage2a-verification.md`（已全量验收合并，含 `AC-2A-01`~`AC-2A-13`、`V20261207` 正反向演练与结果页 U1–U5）
   - 阶段 3：`docs/superpowers/evidence/2026-12-09-stage3-verification.md` 与基线报告 `docs/superpowers/evidence/2026-12-09-agent-quality-baseline.md`（已全量验收，含 `AC-03-01`~`AC-03-11`、`V20261208` 正反向演练与 448m 资源基线）
   - 阶段 4：`docs/superpowers/evidence/2026-12-13-stage4-verification.md` 与 A/B 对比报告 `docs/superpowers/evidence/2026-12-13-stage4-ab-report.md`（已全量验收，含 `AC-04-01`~`AC-04-14`、L2 vs Supervisor 双轮 `-Xmx448m` A/B 门禁、回退开关演练与四角色纯 SVG/CSS 通俗化看板）
   - 阶段 5：`docs/superpowers/evidence/2026-12-13-stage5-verification.md`（已签字 **GO** 合并，含 `AC-05-01`~`AC-05-10`、Boot `3.5.16` + Spring AI `1.1.2` + SAA `1.1.2.4-security-fix` 依赖矩阵、Workaround 实证处置、`-Xmx448m` JAR/黄金集回归、L1 并行图评估 `DEFER_TO_STAGE_6` 与 `pre-saa-upgrade` 回滚演练）
   - 阶段 6：`docs/superpowers/evidence/2026-12-14-stage6-verification.md`（已全量验收合并，含 `AC-06-01`~`AC-06-10`、双层契约统一、6 个核心巨型类拆分、14 个同形工具去重、前端共享骨架与路由/标签单一真相、`T6-9` 债务清理与 `-Xmx448m` 黄金集回归）
   - 五角色实测缺陷修复（P0/P1/P2）：`docs/superpowers/evidence/2026-12-19-five-role-audit-fixes.md`（已全量验收合并，覆盖 17 项缺陷 `DEF-01`–`DEF-17` 及体验打磨）
   - 学员端 Agent v2（全量学车画像与个性化预算）：`docs/superpowers/evidence/2026-12-19-student-agent-v2-verification.md`（已全量验收合并，覆盖 `AC-STU-01`–`AC-STU-07`）
   - 驾校/教练 Agent v2、站内实时提醒中心、全角色零降级治理与个人资料编辑：`docs/superpowers/evidence/2026-12-20-role-agents-alerts-zero-degradation-profile-verification.md`（已全量验收合并，覆盖 `AC-ZD-01`–`AC-ZD-03`、`AC-PF-01`–`AC-PF-02`、`AC-AL-01`–`AC-AL-02`、`AC-CO-01`、`AC-SC-01`、`AC-REG-01`）
   - 首页只读数据库智能体、管理员独立模型配置（`HOME_CHAT`）与动态推荐提示词：`docs/superpowers/evidence/2026-12-20-home-readonly-chat-agent-verification.md`（已全量验收合并，覆盖 `AC-HC-01`–`AC-HC-07` 与 `V20261221`/`R20261221` 迁移演练）
   - 首页 AI-First 重构与登录页浅色视觉升级：`docs/superpowers/evidence/2026-12-22-homepage-ai-first-redesign-verification.md`（已全量验收合并，首屏 AI 宽屏工作台置顶、浅色大厂钴蓝配色体系与登录页低饱和实拍分栏）
   - 首次启动登录过期刷屏修复 & AI 知识库 P0 + P1 完整版改造：`docs/superpowers/evidence/2026-12-23-knowledge-base-p0-p1-verification.md`（已全量验收合并，覆盖过期 JWT 静默清理/401 防抖、真增量异步题库索引、PDF/DOCX/MD/TXT 通用文档双集合管理、在线召回测试、题库写路径联动与 `RAG_EMBEDDING` 加密模型治理，含 `AC-KB-01`–`AC-KB-10` 与 `V20261223`/`R20261223` 迁移演练）
   - 六项体验与 Agent 质量修复（评价趋势图双端、管理员 Agent 防降级、均值两位小数、我的学车页精简、首页 AI 排版/滚动/实操幻觉）：`docs/superpowers/evidence/2026-12-24-six-ux-and-agent-fixes-verification.md`（已全量验收合并，零数据库迁移，后端 1587 / 前端 1151 tests 全绿）
   - 全登录角色零降级架构升级与自检修复：`docs/superpowers/evidence/2026-12-25-all-role-zero-degradation-and-audit-fixes-verification.md`（已全量验收合并，零数据库迁移，后端 1597 / 前端 1158 tests 与 `-Xmx448m` 黄金集 `v1` 双模式 104/104 全绿）
   - 全四角色 Fact-ID 锚定轻量写作架构与全站后台无中断弹窗通知：`docs/superpowers/evidence/2026-12-25-fact-grounded-agent-v2-and-background-notify-verification.md`（已全量验收合并，零数据库迁移，后端 1616 / 前端 1160 tests、`-Xmx448m` 黄金集 `v1` 双模式 104/104 与真实 DashScope `qwen-plus` 四角色在线冒烟 4/4 零降级全绿）
   - 多角色实时双向通信（类微信 IM）与平台个人化通知反馈：`docs/superpowers/evidence/2026-12-25-multi-role-im-and-feedback-verification.md`（覆盖 `AC-IM-01`–`AC-IM-08`、`V20261225`/`R20261225` MySQL 8 实库正反向演练与 17 版本全链 11/11 零漂移、独立整分支代码审查修复、后端 1664 / 前端 94 文件 1177 tests 与 Vite 4859 模块构建全绿）
   - 全五角色微观 AI 赋能 · 包 1（刷题、错题与复盘 AI 闭环）：`docs/superpowers/evidence/2026-12-26-pkg1-ai-exam-tutor-smart-drill-verification.md`（总路线图 `docs/superpowers/specs/2026-12-26-ai-ux-empowerment-roadmap.md`、包 1 规格 `docs/superpowers/specs/2026-12-26-pkg1-ai-exam-tutor-smart-drill-design.md`；零数据库迁移，覆盖 `AC-P1-01`–`AC-P1-12`、独立审查 2 P0 + 4 P1 全部闭环、后端 1700 / 前端 98 文件 1217 tests 与 Vite 4863 模块构建全绿）
   - 全五角色微观 AI 赋能 · 包 2（对话 Action Copilot 与 AI 口碑维度洞察）：`docs/superpowers/evidence/2026-12-26-pkg2-ai-copilot-actions-and-review-insights-verification.md`（包 2 规格 `docs/superpowers/specs/2026-12-26-pkg2-ai-copilot-actions-and-review-insights-design.md`；新增 `V20261227`/`R20261227` 加性迁移建表 `biz_ai_review_insight`，覆盖 `AC-P2-01`–`AC-P2-08`、MySQL 8 隔离库 18 版本全链 13/13 零漂移且本地已同步 `v20261227`、独立审查 2 P0 + 5 P1 全部闭环、后端 1733 / 前端 100 文件 1244 tests 与 Vite 4868 模块构建全绿）
5. 已完成阶段参考基线（v2.0）：
   - 阶段 6 参考基线：`docs/refactor-specs/07-阶段6-契约统一与结构收敛.md`（`BusinessDashboardView` + `AdminDiagnosticView` 双层视图契约统一 + 巨型类拆分 + 债务退役）
   - 阶段 5 参考基线：`docs/refactor-specs/06-阶段5-依赖升级POC.md`（Boot `3.5.16` + Spring AI `1.1.2` + SAA `1.1.2.4-security-fix` 升级基线与 L1 并行图前置条件）
   - 阶段 4 参考基线：`docs/refactor-specs/05-阶段4-Agent极速编排与角色通俗化视图.md`（L2 确定性取证、结构化作者、`BusinessDashboardView`、SSE 实时进度与角色通俗化看板）
   - 阶段 3 参考基线：`docs/refactor-specs/04-阶段3-观测与黄金评测.md`（观测账本、黄金评测集 `v1`、管理员纯 SVG/CSS 可视化诊断台、非管理员隐藏技术块）
6. 阶段 1 运维手册：`docs/ops/agent-model-key-rotation-runbook.md`

## 当前状态（2026-12-26 刷新）

- 主干分支：`main`；远程仓库 `origin` 为 `https://github.com/Lihg0831/DrivingPlatePilot-LiHG.git`（旧库地址保留为 `upstream-old`）。
- 回滚锚点标签：
  - `pre-agent-model-config`（`9625af3`，阶段 0 基线锚点）
  - `post-agent-model-config`（`32bc29e`，阶段 1 合并锚点）
  - `post-stage-2b`（`e12625c`，阶段 2B 合并锚点）
  - `post-stage-2a`（`5e75a91`，阶段 2A 合并锚点）
  - `post-stage-3`（`8ed8db9`，阶段 3 合并锚点）
  - `post-stage-4`（`0bca4a6`，阶段 4 `refactor/agent-l2-and-ux` `--no-ff` 合并至 `main` 锚点）
  - `pre-saa-upgrade`（`0bca4a6`，阶段 5 依赖升级前基线回滚锚点）
  - `post-saa-upgrade`（阶段 5 `chore/saa-1.1.2-upgrade` 合并前先端锚点）
  - `post-stage-5`（阶段 5 `chore/saa-1.1.2-upgrade` `--no-ff` 合并至 `main` 锚点）
  - `post-stage-6`（阶段 6 `refactor/contracts-and-structure` `--no-ff` 合并至 `main` 锚点）
  - `post-student-agent-v2`（学员端 Agent v2 `feat/student-agent-portrait-and-personalization` `--no-ff` 合并至 `main` 锚点）
  - `post-role-agents-alerts-v2`（驾校/教练 Agent v2、方案 A 实时提醒中心、全角色零降级治理与个人资料编辑 4 包全量合并至 `main` 锚点）
  - `post-home-chat-agent-v1`（首页只读数据库智能体、`HOME_CHAT` 独立模型配置与动态推荐提示词 3 包全量合并至 `main` 锚点）
  - `post-homepage-ai-first-redesign`（首页 AI-First 首屏大屏重构与登录页浅色视觉升级 `feat/homepage-ai-first-redesign` `--no-ff` 合并至 `main` 锚点）
  - `post-knowledge-base-p0-p1`（首次启动过期令牌刷屏修复 + AI 知识库 P0/P1 完整版改造 `feat/knowledge-base-p0-p1` `--no-ff` 合并至 `main` 锚点）
  - `post-six-ux-and-agent-fixes`（2026-12-24 六项体验与 Agent 质量修复 `feat/six-ux-and-agent-fixes` `--no-ff` 合并至 `main` 锚点；首页 AI 与工作台新增纯 SVG 评价趋势图，`biz_ai_message.data_sources_json` 兼容承载 `charts`，无迁移）
  - `post-all-role-zero-degradation-fixes`（2026-12-25 全登录角色零降级架构升级与自检修复 `fix/all-role-zero-degradation-and-audit-fixes` `--no-ff` 合并至 `main` 锚点；四角色统一分节事实门禁、宽容解析、瞬时重试与单节确定性修补，同步修复评价趋势截断、365 天 13 月图防重叠、流式滚动竞态、条形图标签截断与两位小数统一，无迁移）
  - `post-fact-grounded-agent-v2`（2026-12-25 全四角色 Fact-ID 锚定轻量写作架构与全站后台无中断弹窗通知 `feat/fact-grounded-agent-v2-and-background-notify` `--no-ff` 合并至 `main` 锚点；新增管理员 v2 分域监测引擎、四角色统一 `FactCatalog`/分层安全门禁 `InsightSafetyGate`/确定性骨架回填渲染器 `FactGroundedReportComposer`、双协议 JSON Mode + 推理模型适配 + HTTP 400 自动降级重试、`AI_AGENT_FACT_GROUNDED_INSIGHTS_ENABLED` 一键回退，以及前端 App 级 `useGlobalAgentRunTracker`、`AgentRunNotificationHost` 全站完成弹窗直达与侧边栏运行呼吸点；真实 `qwen-plus` 四角色冒烟 4/4 零降级、无迁移）
  - `post-multi-role-im-and-feedback`（计划锚点，分支 `feat/multi-role-im-and-feedback`：2026-12-26 多角色类微信实时双向通信与平台个人化通知反馈系统；新增 `V20261225`/`R20261225` 7 张 `utf8mb4_unicode_ci` 表、`spring-boot-starter-websocket` 一次性 Ticket 鉴权、五角色权限矩阵与游客咨询教练路由驾校/登录后认领、两类固定业务群自动同步与群主置顶群精华（上限 5 条且新成员可见）、Native Emoji + 24 枚内置原创 SVG 表情包、服务端校验引用/撤回/表态/已读回执/搜索/白名单转发、4 类防伪造业务卡片、双视角引用感知上下文推荐、平台个人化服务通知反馈与提醒中心联动及全站消息入口/首页浮窗/错题问教练/约车联系闭环；本地开发阶段已废除 448MB 内存硬约束；MySQL 8 Flyway 17 版本全链 11/11 零漂移，后端 1664 / 前端 1177 tests 全绿）
  - `post-pkg1-ai-exam-tutor-smart-drill`（2026-12-26 全五角色微观 AI 赋能 · 包 1 刷题/错题/复盘 AI 闭环 `feat/ai-exam-tutor-and-smart-drill` `--no-ff` 合并至 `main` 锚点；新增独立包 `com.jiakao.ydt.examai`，交付单题 AI 错因定向讲题/速记口诀/3 轮轻量追问 SSE + Redis Hash/本地 LRU 热缓存（`QuestionController.update/delete` 联动失效）+ 跨 chunk `<think>` 剥离与 DashScope 增量输出、严格实战模拟防作弊零后门与游客提交态 30 分钟复盘保留、双引擎 AI 靶向举一反三组卷 `SMART_DRILL`（40/40/20 遗忘权重 + 单次批量 Embedding + 60s 熔断降级词项相似度 + `GET /mock-exams/chapters` 归一化标准章节）及学员 Agent v2 一键靶向开练闭环、交卷 10 秒纯 SVG 失分归因卡 + 6s 异步点评与原地变体巩固；零数据库迁移，全部锁定契约 0 diff，独立审查 2 P0 + 4 P1 收口，后端 1700 / 前端 98 文件 1217 tests 与 Vite 4863 模块构建全绿）
  - `post-pkg2-ai-copilot-actions-review-insights`（2026-12-26 全五角色微观 AI 赋能 · 包 2 对话 Action Copilot 与 AI 口碑维度洞察 `feat/ai-copilot-actions-and-review-insights` `--no-ff` 合并至 `main` 锚点；新增 `V20261227`/`R20261227` 加性迁移 `biz_ai_review_insight`（Flyway 扩展至 18 版本，MySQL 8 实库 13/13 零漂移，本地已同步 `v20261227`）及独立领域包 `com.jiakao.ydt.copilot`、`com.jiakao.ydt.reviewinsight`；交付首页对话 Human-in-the-Loop Action Cards（`SCHOOL_COMPARE` 游客/未报名学员选校对比与报名预填/登录透传/在线咨询、`APPOINTMENT_PREFILL` 已报名学员同校教练+冲突检测+3 空闲候选时段确认预约与跨账号隔离回执、`SMART_DRILL_LAUNCH` 学员薄弱专题一键直达包 1 靶向开练）及 `data_sources_json` 16KB 优雅降级持久化；交付 5 维口碑词典底座 + 三级模型回退单飞异步精炼 + 原子 `ON DUPLICATE KEY UPDATE` + `CoachReviewSubmittedEvent` 自动刷新 + 30s 冷却/每分钟 3 次限流及首页/驾校 `Dashboard`/教练 `CoachStudents`/管理员全端纯 SVG 口碑洞察卡；全部锁定契约 0 diff，独立审查 2 P0 + 5 P1 收口，后端 1733 / 前端 100 文件 1244 tests 与 Vite 4868 模块构建全绿；后续依次推进总路线图包 3–4）
- **阶段 0（SPEC-00）已验收通过并签字**：T0-3（5/5 实跑冒烟）、T0-6（MySQL 8 备份与临时库恢复演练）均通过；T0-4 结论已确认为「本地演示/已使用新 Key，接受风险不清理 Git 历史」。
- **阶段 1（SPEC-01：四角色 Agent 动态模型管理）已全部完成并 `--no-ff` 合并至 `main`（`32bc29e`）且推送 `origin`**（后端 1252 tests、前端 58 文件 / 770 tests）。
- **阶段 2B（SPEC-02B：应用架构与运维清债）已全部完成并 `--no-ff` 合并至 `main`（`e12625c`）且推送 `origin`**：
  - Flyway 9.22.3 + 纯结构基线 `V20260101__baseline_schema.sql` 接入并退役 `ExamRouteSchemaInitializer`；5 个写路径 Controller 业务下沉至 `*CommandService`；Actuator `/actuator/health` & `/actuator/info`（`show-details=never`）；首页问答 `RAG_UNAVAILABLE` 显式能力提示；Jackson 统一 `yyyy-MM-dd HH:mm:ss`（`Asia/Shanghai`）；ADR-0001~0003、Compose 健康检查与环境校验/构建脚本齐备。
- **阶段 2A（SPEC-02A：Agent 正确性、结果页与安全加固）已全部完成并 `--no-ff` 合并至 `main`（`5e75a91`）且推送 `origin`**：
  - 统计窗口统一（`AgentWindowResolver`）、聚合 50 行前去重与优先级截断及 SQL 显式排序、脏章节清洗、90 天固定滞留阈值、final author 比例预留（30%）与同步入口 `@Deprecated`、专家 ReAct 轮次上限、成对事实门禁试点、`advice` 去截断、结果页 U1–U5 全量改造、异步短窗 Redis 去重、JWT ≥32 字节 fail-fast 与 `sys_user.token_version`（`V20261207`）用户级吊销、CORS 白名单收紧、敏感正则扩展；
  - 最终门禁全绿：后端 **1310** tests（0F/0E/14 外部环境跳过）+ MySQL 8.0.46 实库 Flyway 12 版本全链 **9/9** 通过（零模式漂移，本地 `jiakao_yidiantong` 已同步至 `V20261207`）、`mvn package` 成功；前端 **59 文件 / 794** tests、`npm run build` 成功。
- **阶段 3（SPEC-03 v2.0：观测、黄金评测集与管理员诊断可视化）已全部完成，随 `chore/agent-observability-eval` `--no-ff` 合并至 `main`（`8ed8db9`，锚点 `post-stage-3`）并推送 `origin`**：
  - `V20261208__agent_run_metrics.sql` / `R20261208__agent_run_metrics.sql` 在 `biz_ai_agent_run` 追加 10 列可空观测指标（历史行保持 `NULL`）、`System.nanoTime()` 单调时钟分段 Span、`PROVIDER`/`ESTIMATE` 严格分口径 Token 账本、仅 `ADMIN` 可读 `GET /admin/agent-observability/runs/{runId}`、纯合成黄金集 `v1`（104 条，四角色各 26 条，零 PII）与 `-Xmx448m` `GoldenSetEvaluationIT` + `JvmResourceSampler`、管理员纯 SVG/CSS 运行诊断台（零新增图表依赖）以及非管理员（`STUDENT`/`COACH`/`SCHOOL`）彻底隐藏图编排与图轨迹；
  - 最终门禁全绿：后端 **1334** tests（0F/0E/14 外部环境跳过）+ MySQL 8.0.46 实库 Flyway 13 版本全链 **9/9** 通过（零模式漂移，本地 `jiakao_yidiantong` 已同步至 `V20261208`）、`mvn package` 成功；前端 **60 文件 / 813** tests、`npm run build` 成功；`-Xmx448m` 黄金集 `c=1` 与 `c=4` 均为 **104/104** 通过（堆峰值 `68.3 MB / 14.54%` 与 `114.6 MB / 24.40%`，`oomObserved = false`，真实模型状态诚实记为 `"未执行"`）。
- **阶段 4（SPEC-04 v2.0：Agent 极速编排与角色通俗化视图）已全部完成，随 `refactor/agent-l2-and-ux` `--no-ff` 合并至 `main`（锚点 `post-stage-4`）并推送 `origin`**：
  - 后端交付：`DeterministicFactCollector`（四角色纯只读 SQL 有界并发 `<= 2`，0 LLM）、`ConditionalKnowledgeSearchNode`（0–1 条件 RAG）、`ToolResultProjector`（工具结果蒸馏）、`agent-graphs.yml` 共享写作契约（`${contract:writing}`）+ DAG `execution_group`/`depends_on` 环路校验、`ExpertInputProjector` / `StablePrefixPromptBuilder`（上下文隔离与静态稳定前缀）、`StructuredAuthorContract` / `StructuredAuthorRenderer`（JSON Schema + `FactPair` 键值成对校验 + 唯一 Markdown 渲染）、`BusinessDashboardView` / `BusinessDashboardAssembler`（100% 确定性事实数值装配，加性挂接兼容旧历史）、`L2GraphExecutionPipeline`（`AI_AGENT_DETERMINISTIC_FACTS_ENABLED` 默认 `false`）、`AgentModelTieringPolicy` / `BatchSupervisorRouting` 与 `GET /ai/agent-runs/{runId}/events` SSE 进度流（有界连接/15s 心跳/非管理员大白话零英文节点名）；
  - 前端交付：`streamAgentRunEvents` + `useAgentRunEvents.js`（SSE 订阅 + 1 秒轮询兜底）、零新增依赖纯 SVG/CSS 看板组件库 `vue/src/components/ai/dashboard/`（`StatusBannerCard`/`MetricCardStrip`/`SimpleBarChart`/`RiskSegmentBar`/`HighlightActionList`/`dashboardFallback.js`）、学员/教练/驾校「3 秒看懂」彻底去技术化页面重构及管理员双 Tab（`平台经营概览` + `运行诊断可视化`）；
  - 最终门禁全绿：后端 **1402** tests（0F/0E/14 外部环境跳过）+ `Stage4RollbackAndTieringDrillTest` **7/7** 通过 + MySQL 8.0.46 实库 Flyway 13 版本全链 **9/9** 通过（零模式漂移，阶段 4 零表结构破坏性变更）+ `mvn package` 成功；前端 **62 文件 / 822** tests、`npm run build` 成功（`vue/package.json` 零新增依赖）；`-Xmx448m` 冻结黄金集 `v1` A/B（`supervisor` vs `l2`，`c=1` 与 `c=4` 各 2 轮共 8 轮）全部 **104/104** 通过：事实一致率/章节齐全率/空态正确率均 **100%**、越权 **0**、平均 LLM 调用 **`11.43 → 1.0`**（-91.25%）、`ESTIMATE` 总 Token **`4025.21 → 1170.15`**（-70.93%）、降级率 **`14.29% → 7.14%`**、`c=4` 堆峰值 **`24.53% → 10.64%`**（`~50 MB / 448 MiB`，`oomObserved = false`，真实模型状态诚实记为 `"未执行"`）。
- **阶段 5（SPEC-05 v2.0：依赖升级 POC）已签字 `GO` 并随 `chore/saa-1.1.2-upgrade` `--no-ff` 合并至 `main`（锚点 `post-saa-upgrade` / `post-stage-5`）且推送 `origin`**：
  - 依赖底座：`Spring Boot 3.5.16` + `Spring AI 1.1.2` + `Spring AI Alibaba 1.1.2.4-security-fix` + `SAA Extensions 1.1.2.4-security-fix`（保持 `Java 17.0.18`）；零 `1.1.0.0-RC2` 残留、`mybatis-plus:3.5.6`（`mybatis-spring:3.0.3` / `mybatis:3.5.16`）实库验证兼容、`flyway-core/mysql:11.7.2`、`spring-ai-deepseek:1.1.2`（无 autoconfigure）、`spring-ai-openai:1.1.2` 仅核心库（无 `spring-ai-autoconfigure-model-openai`）。
  - 框架适配与 Workaround 处置：`GraphExpertFactory` 适配 `InstructionAgentHook` + `AgentInstructionMessage.rendered(true)` 与 `AgentToolNode` 异常单层传播（`DefaultToolExecutionExceptionProcessor(true)`）；移除 `<jackson-bom.version>2.19.4</jackson-bom.version>`（改用 Boot `3.5.16` 原生 Jackson `2.21.4`）；保留 6 处 MCP exclusion（防止 `0.14.0` vs `0.17.0` 版本分裂）；保留 `@Primary RestClient.Builder` 180s 超时并修复 `application.yml` 中未绑定的 `spring.retry.*` 为 `spring.ai.retry.*`（+ `AgentGraphHttpClientConfigurationTest` 锚点）。
  - 门禁与评估：后端 **1415** tests（0F/0E/16 外部环境门禁跳过）+ MySQL 8.0.46 Flyway 13 版本 & `MybatisPlusTransactionalRollbackIT` **11/11** 通过（零模式漂移）+ `mvn package`（13 `V*.sql`）+ `-Xmx448m` 独立 JAR（`12.741s`–`14.467s`、G1 堆 `~51.6 MB`、`/api/actuator/health` `200 UP`）+ `-Xmx448m` 黄金集 `v1`（`supervisor` & `l2`，`c=1`/`c=4`）**104/104** 全过（零 OOM）+ **真实模型在线验收补跑 `7/7` 全绿**（`RealDashScopeGraphAcceptanceTest` 5/5 + `RealDualProtocolModelAcceptanceTest` 2/2，实证 `DASHSCOPE_NATIVE` `qwen-plus` 与 `OPENAI_COMPATIBLE` `qwen3.8-flash` 四门工具往返与真实 `PROVIDER` Token）；L1 原生并行图评估为 **`DEFER_TO_STAGE_6`**（`NOT_NEEDED_FOR_L2_ROLES`，`parallel-graph-enabled` 保持 `false`）。
- **阶段 6（SPEC-06 v2.0：契约统一与结构收敛）已全部完成并随 `refactor/contracts-and-structure` `--no-ff` 合并至 `main`（锚点 `post-stage-6`）且推送 `origin`**：
  - 后端收敛：新增统一双层契约 `com.jiakao.ydt.agent.contract`（`AgentAnalysisOutcome`、`OutcomeState`、`AdminDiagnosticView`、`FailureView`、`StudentResponseAdapter`、`RoleResponseAdapter`）、统一失败分类 `com.jiakao.ydt.agent.failure`（`FailureClassifier`、`FailureCategory`、`ClassifiedFailure`）、共享装配核心 `com.jiakao.ydt.agent.assembly`（`FactGate`、`DegradationPolicy`、`DeliveryComposer`、`ChapterSanitizer`、`FinalAuthorRetryPolicy`、`AggregateLabelCatalog`、`RolePresentationProfile`）、规则化校验 `com.jiakao.ydt.agent.role.service.narrative`（`NarrativeVerifier` + 7 条 `NarrativeRule`）、数据驱动工具注册（`RoleToolDefinition`、`RoleToolCatalog`、`GraphToolDefinitions`、`GraphToolPermissionGate`，删除 14 个同形 `*Tool.java`）；拆分 6 个核心巨型类（合计 `8875 → 2346` 行，-73.6%）：`AgentGraphExecutionService`（1893→432，拆出 `AgentRunPreparationService`/`AgentGraphRunService`/`AgentRunPersistenceService`）、`AgentGraphResultAssembler`（1683→164）、`RoleAgentNarrativeVerifier`（2144→136）、`RoleAgentResultAssembler`（1143→913）、`GraphToolCallbackFactory`（923→445）、`AiAgentRunService`（1089→256，拆出 `AgentRunCreationService`/`AgentRunQueryService`/`AgentRunLifecycleService`/`AgentRunTrajectoryWriter`）并接入历史 `AdminDiagnosticView`。
  - 前端收敛与债务清理：`vue/src/components/ai/dashboard/AgentDashboardResult.vue` + `dashboardFallback.js`（`toAgentDashboardView`，含 `NO_DATA`/`FAILED` 空态与扁平历史回退）、`RoleAgentWorkspace`/`DrivingAgentPanel` 统一 `mainState`、`vue/src/features/role-agent/catalog.js` 以 `CAPABILITIES` 替代 `ROLE_KEYS`、`MainLayout.vue` 路由派生菜单、`labelMaps.js` 共享 `ROLE_LABELS`/`formatRole`；删除 8 个 `@Deprecated(forRemoval=true)` 类及 7 个专属测试、清理 `/auth/register` 链路 + `RegisterRequest` + `permitAll`（新增 `AuthRegisterSecurityTest`）、删除 `vue/src/utils/request.js` 与 `application.yml`/`AiAgentProperties.java` 死配置，保留 `@Deprecated` 同步入口（`DrivingAgentController.advice`、`RoleAgentController.analyze`）一个发布周期及 `ai.agent.graph.parallel-graph-enabled=false`。
  - 最终门禁全绿（`02c4da4`）：后端 **1400** tests（0F/0E/15 外部环境门禁跳过）+ `AgentGraphAsyncExecutorHandoffTest` 10 连跑 **10/10** + MySQL 8.0.46 Flyway 13 版本 & `MybatisPlusTransactionalRollbackIT` **11/11**（零模式漂移）+ `mvn package`（13 `V*.sql`）+ `-Xmx448m` 黄金集 `v1`（`supervisor` & `l2`，`c=1`/`c=4`）全部 **104/104** 通过（零 OOM，真实模型状态诚实记为 `"未执行"`）；前端 **63 文件 / 842** tests、`npm run build`（2460 模块）成功。
- **v2.0 重构主线（阶段 0–6）已全部完成并合并至 `main`（`post-stage-6`）**：后续收尾已将 `AI_AGENT_DETERMINISTIC_FACTS_ENABLED`（L2 极速编排）与 `AI_AGENT_MODEL_CONFIG_ENABLED`（动态模型管理）在 `application.yml` / Compose / `.env.example` 中切为默认开启（保留显式 `false` 一键回退），修复 L2 异步终稿等待窗口、驾校/管理员聚合标签汉化与 SSE `DispatcherType.ASYNC` 安全分发；保持 `ai.agent.graph.parallel-graph-enabled=false`，并在下个发布周期确认无兼容调用后评估 `@Deprecated` 同步分析入口下线。
- **五角色真实工作台走查与 P0/P1/P2 全面修复（2026-12-19）已全部完成并随 `fix/five-role-audit-p0-p1-p2` `--no-ff` 合并至 `main` 且推送 `origin`**（验收证据见 `docs/superpowers/evidence/2026-12-19-five-role-audit-fixes.md`）：
  - **P0**：修复 `BizQuestion.qType` Jackson 序列化映射（`DEF-01`）；`AgentRunQueryService.detail()` 严格裁剪非管理员 `graphId`/`orchestration`/`trajectory`/`toolTrace`/`modelName`/`modelAudit`/`adminDiagnostics` 与 `result`/`request` 嵌套技术键（`DEF-02`）；清理本机脏测试驾校 `sys_school.id=9` 与测试账号并修复 `SchoolQueryService` 中文编码（`DEF-05`）。
  - **P1**：打通门户报名（`POST /api/student/enroll`）事务内同步写入 `biz_enrollment`（`DEF-03`）与 `/app/exam-reg` 标记「考试通过（`PASSED`）」自动单调推进 `sys_student.learning_stage`（`DEF-04`）；`GlobalExceptionHandler` 处理 `405`；补齐驾校编辑/启停、账号启停、学员阶段调整、级联驾校/教练下拉选择、驾校端隐藏越权角色筛选项与教练端学员抽屉调阶段（`DEF-05`/`DEF-11` 等）。
  - **P2**：统一状态码中文映射与 `NonAdminNarrativeSanitizer` 非管理员 AI 报告去技术化（`DEF-06`/`SCHOOL-UX-02`/`COACH-UX-03`）、`GLOBAL` ENV 模型回退显式标识与连通性测试（`DEF-07`）、错题巩固全链路（默认题量=错题数、隐藏模考模式、错题本直达，`DEF-08`/`STUDENT-UX-01`）、本地矢量考场示意图替代失效外链（`DEF-10`）、跨账号官方信息缓存清理（`DEF-17`）、登录注册与移动端导航/表单/日期禁选/服务端检索体验打磨（`DEF-09`/`DEF-12`–`DEF-16`）。
  - **全量回归门禁**：后端 **1416** tests（0F/0E/15 外部环境跳过）+ `mvn package` 成功；前端 **75 文件 / 1029** tests + `npm run build`（4821 模块）全绿。
- **学员端 Agent v2（全量学车画像、个性化预算与可视化直达闭环，2026-12-20）已全部完成并随 `feat/student-agent-portrait-and-personalization` `--no-ff` 合并至 `main`（锚点 `post-student-agent-v2`）且推送 `origin`**（规格 `docs/superpowers/specs/2026-12-19-student-agent-portrait-personalization-design.md`，验收证据 `docs/superpowers/evidence/2026-12-19-student-agent-v2-verification.md`）：
  - **后端交付**：`StudentPreferences` 个性化偏好与 `ai.agent.graph.student-report-version` 开关（Java 默认 `v1`、生产默认 `v2`，支持一键回退）、5 支路 `Semaphore(<= 2)` 全量画像并发取证（扩充 `MockExamStatsTool`/`WrongBookTool`/`StudentProfileTool`，新增 `StudentQuestionActionTool`/`StudentProgressContextTool`）、确定性诊断与预算引擎（`StudentDiagnosticEngine`/`StudentPlanBudgetCalculator`）、分节双域防幻觉校验与 `StudentAuthorPromptV2`、升级条件 RAG、`BusinessDashboardAssembler.assembleStudentV2`（5 卡 + 90 分参考线趋势图 + 白名单路由直达）与 `WrongBookController` 章节筛选；零数据库表结构变更。
  - **前端交付**：零新增依赖纯 SVG `ScoreTrendChart.vue`、用户隔离 `localStorage` 偏好模块 `studentPreferences.js`、`DrivingAgentPanel.vue` 可折叠个性化备考设置与 `planBudget` 副标题稳定渲染、以及 `WrongBook.vue`/`MockExam.vue`/`MockExamSetup.vue` 的 `<KeepAlive>` 路由隔离与 `wrong-book ↔ simulation` 切换闭环。
  - **全量回归门禁**：冻结资产零改动；`-Xmx448m` 冻结黄金集 `v1`（`l2`/`supervisor`，`c=1`/`c=4`）4 轮 **104/104** 全过（零 OOM，真实模型状态 `"未执行"`）；后端 **1459** tests（0F/0E/15 外部环境跳过，含 `fix/role-agent-migration-readme-test` 对齐新版 Flyway `README.md` 迁移说明）+ `mvn package` 成功；前端 **78 文件 / 1055** tests + `npm run build`（4824 模块）全绿。
- **驾校/教练 Agent v2、方案 A 站内实时提醒中心、全角色零降级体验治理与个人资料编辑（2026-12-20）已全部完成并按 4 个独立分支 `--no-ff` 合并至 `main`（锚点 `post-role-agents-alerts-v2`）且推送 `origin`**（规格 `docs/superpowers/specs/2026-12-20-role-agents-alerts-zero-degradation-profile-design.md`，验收证据 `docs/superpowers/evidence/2026-12-20-role-agents-alerts-zero-degradation-profile-verification.md`）：
  - **包 1（零降级体验治理，`f24245a`）**：修复 `StatusClaimRule`/`DeliveryFacts`/`NumberConsistencyRule`/`FactPairRule`/`ToolResultProjector` 8 类误杀并保持防幻觉拦截；升级平衡花括号 JSON 提取、末节标点补齐与 `StructuredAuthorRenderer.renderAndVerifyPerSection` 章节级定点修复；解耦学员端可选 RAG 与全局 `degraded`；补全降级原因码中文标签；`NonAdminNarrativeSanitizer`/`AgentDashboardResult.vue`/`AgentRunHistory.vue` 彻底消除非管理员端 `[降级]`/黄色恐慌条/「基础报告」标签，同时完整保留 `biz_ai_agent_run` 与管理员诊断台遥测。
  - **包 2（左下角个人资料与改密，`2de4b26`）**：`GET /api/auth/me` 加性返回脱敏身份证与四角色档案；`PUT /api/auth/me` 严格 `JsonNode` 角色白名单更新并驱逐公开缓存；`PUT /api/auth/password` 校验旧密、递增 `sys_user.token_version` 吊销旧设备并无感刷新当前会话 JWT；左下角 `.ws-user-card` 点击弹出双 Tab `<UserProfileDialog>`，保持 4 组菜单零改动。
  - **包 3（实考 `FAILED` + 方案 A 实时提醒中心 + 教练端 Agent v2，`bd06490`）**：`V20261220`/`R20261220` 加性扩展 `biz_exam_registration.exam_score` 并新建 `biz_alert_notification`/`sys_alert_preference`（162 号令分科及格线强校验：科二 `80`、科一/三/四 `90`）；异步领域事件 + `AlertSseHub`（全局 `<=128`/单用户 `<=2`）+ 顶栏铃铛抽屉 `<AlertCenterDrawer>` + 一键提醒弹窗 `<RemindDialog>` + `auto_forward_enabled` 高危自动直发；教练端 Agent v2（`CoachStudentDetailCollector`/`CoachStudentMonitorEngine` 5 规则/分科模考与实考统计/5 卡 + 风险条 + 2 图 + `RemindTarget(STUDENT)` + 4 节报告，支持 `AI_AGENT_COACH_REPORT_VERSION=v1` 一键回退）。
  - **包 4（驾校端 Agent v2，`ed5ddbb`）**：补全 `OPERATIONS_PULSE` 的 `SCHOOL_COACH_LOAD`；`SchoolCoachQualityCollector` 与 `SchoolCoachMonitorEngine` 6 规则覆盖教练评价星级/脱敏差评摘要、在训学员量（闲置/不足/过载）、近 14 天签到、停滞占比及多名学员同科复考统计；`SchoolAlertMonitorService` 接入实时事件与定时巡检钩子；驾校端 Agent v2 交付 5 卡 + 3 纯 SVG 图 + `RemindTarget(COACH)`「提醒教练整改」高亮卡 + 4 节报告（支持 `AI_AGENT_SCHOOL_REPORT_VERSION=v1` 一键回退）。
  - **最终全量回归门禁**：冻结资产（`vue/package.json`/`agent-graphs.yml`/`golden/v1`）零改动；后端 **1485** tests（0F/0E/15 外部环境跳过）+ `mvn package`（JAR 含 14 `V*.sql` / 0 `R*.sql`）+ MySQL 8.0.46 隔离库正反向演练 & Flyway 14 版本全链 **9/9** 零漂移（本地 `jiakao_yidiantong` 已同步 `V20261220`）+ `-Xmx448m` 冻结黄金集 `v1`（`l2` c=4 & `supervisor` c=1）**104/104** 全绿（零 OOM，真实模型状态 `"未执行"`）；前端 **80 文件 / 1065** tests + `npm run build`（4831 模块）全绿。
- **首页只读数据库智能体、管理员独立模型配置（`HOME_CHAT`）与动态推荐提示词（2026-12-22）已全部完成并按 3 个独立分支 `--no-ff` 合并至 `main`（锚点 `post-home-chat-agent-v1`）且推送 `origin`**（规格 `docs/superpowers/specs/2026-12-20-home-readonly-chat-agent-design.md`，验收证据 `docs/superpowers/evidence/2026-12-20-home-readonly-chat-agent-verification.md`；含前置首页驾校详情弹窗 `append-to-body` + 对话框回车即刻发送清空与快捷提问直发修复 `2cbb3bd`）：
  - **包 1（首页独立模型配置 `HOME_CHAT`，`6346e79`）**：扩展 `AgentModelScope.HOME_CHAT` / `AgentModelConfigSource.HOME_CHAT` 与 `HomeChatModelResolver`（`HOME_CHAT > GLOBAL > dashscope.chat.*` 字段级继承、AES-256-GCM AAD、Origin 绑定、SSRF 校验与对话+`ping_probe` 工具双预检）；`/app/agent-model-settings` 新增首页智能体独立配置卡片，零表结构变更且与工作台四角色 Agent 隔离。
  - **包 2（Streaming-First 受控只读数据库智能体，`51bd8da`）**：交付 `HomeChatToolCatalog`（五类身份 13 个零 Text-to-SQL 只读工具与 `LABEL_*` 单一真相）、`HomeChatReadRepository`、`HomeChatToolExecutor`（有界守护池 + `Semaphore(2)` + 非叠加 `3000ms` 超时 + 字符预算 + 去重脱敏）、`StreamToolCallAccumulator`（双协议同步增量聚合）与 `HomeChatAgentService`；纯常识首轮直接流式吐字，数据问题按需查库并推中文 SSE `status` 与 `dataSources`；`AI_CHAT_AGENT_ENABLED=false` 纯净回退未改动的 `OpenAiChatService`。
  - **包 3（冷启动画像推荐、对话动态追问与元数据持久化）**：新增 `V20261221` / `R20261221`（`biz_ai_message.data_sources_json` / `suggestions_json` 可空列）、`HomeChatSuggestionService`（`GET /api/ai/chat/suggestions/initial` 0-LLM 冷启动 + 主答后 `Future.cancel(true)` 3s 硬超时动态追问、多段平衡括号解析、自然措辞角色/敏感词正则清洗与规则兜底）、SSE 后置 `event: suggestions` 与 best-effort 回写、幂等恢复保留 `dataSources`/`suggestions`；前端 `useAiChatSession.js` / `guestChatStorage.js` / `AiChatPanel.vue` 展示实时查库进度、中文数据依据徽章与动态追问芯片直发，严防跨会话与同轮次重试竞态。
  - **最终全量回归门禁**：`OpenAiChatService.java`/`vue/package.json`/`agent-graphs.yml`/`golden/v1` 零改动；后端 **1548** tests（0F/0E/15 外部环境跳过）+ `mvn package`（JAR 含 15 `V*.sql` / 0 `R*.sql`）+ MySQL 8.0.46 隔离库正反向演练 & Flyway 15 版本全链 **11/11** 零漂移（本地 `jiakao_yidiantong` 已同步 `V20261221`）+ `-Xmx448m` 冻结黄金集 `v1`（`l2` c=4 & `supervisor` c=1）**104/104** 全绿（零 OOM，真实模型状态 `"未执行"`）；前端 **82 文件 / 1106** tests + `npx vite build`（4831 模块）全绿。
- **首页 AI-First 重构与登录页浅色视觉升级（2026-12-22）已全部完成并随 `feat/homepage-ai-first-redesign` `--no-ff` 合并至 `main`（锚点 `post-homepage-ai-first-redesign`）且推送 `origin`**（规格 `docs/superpowers/specs/2026-12-22-homepage-ai-first-redesign-design.md`，计划 `docs/superpowers/plans/2026-12-22-homepage-ai-first-redesign.md`，验收证据 `docs/superpowers/evidence/2026-12-22-homepage-ai-first-redesign-verification.md`）：
  - **首页 AI-First 与浅色大厂配色**：精简 `HomeHero.vue` 为单行命令状态栏（移除大图），`HomeAiSection.vue` + `AiChatPanel.vue`（`variant="hero"`）将 AI 问答工作台置顶并大幅放大（最高 `1560px` 全视口舞台、访客无重复侧栏、2×2 欢迎卡片、多轮追问条、880px 阅读列与一体化输入坞站），三角色 AI 卡片顺延至下方浅色轻卡片区；`HomePage.vue` 及全量首页板块（含全屏模考与驾校详情弹窗）统一为 `#f7f8fa`/`#ffffff`/`#0f172a`/`#2563eb` 浅色大厂钴蓝体系，`useHomeMotion.js` 默认顺序切换为 `['top', 'ai', 'flow', 'exam', 'schools', 'enroll']`。
  - **登录页建筑感分栏与低饱和背景**：`Login.vue` 重构为浅色左右分栏布局，将原 `home-hero.jpg` 移至左栏底层以低透明低饱和实拍（`opacity: 0.14`）叠加日光渐变面纱，并搭配真实数据依据的 AI 问答预览卡片；新增 `Login.test.js`。
  - **边界与全量回归门禁**：`springboot/`、`database/`、`vue/package.json`、`global.css` `--ydt-*`、`BrandMark.vue`、`favicon.svg` 与 `/app/*`、`Register*.vue` 零改动；前端 **83 文件 / 1122** tests + `npx vite build`（4831 模块）全绿，并通过 `1920×1080`、`1440×900`、`1280×720`、`375×812` 真机多端视觉验收与独立整分支代码审查修复。
- **首次启动过期令牌连续弹窗修复 & AI 知识库 P0 + P1 完整版改造（2026-12-23）已全部完成并依次 `--no-ff` 合并至 `main`（锚点 `post-knowledge-base-p0-p1`）**（规格 `docs/superpowers/specs/2026-12-23-knowledge-base-p0-p1-design.md`，计划 `docs/superpowers/plans/2026-12-23-knowledge-base-p0-p1.md`，验收证据 `docs/superpowers/evidence/2026-12-23-knowledge-base-p0-p1-verification.md`）：
  - **首次启动登录过期刷屏修复（`fix/login-expired-toast-storm` → `611d88c`）**：新增 `vue/src/utils/jwt.js` 本地 `exp` 过期预判，启动自动清理过期 `ydt_token`；`request.js` 发请求前静默剔除过期令牌并实施 `401` 并发防抖单次提示；公开页（`/` 等）不再强跳 `/login`，静默回退访客态。
  - **AI 知识库 P0 夯实与 P1 通用文档双集合架构（`feat/knowledge-base-p0-p1`）**：新增 `V20261223`/`R20261223`（新建 `biz_rag_question_index_map`/`biz_knowledge_document`/`biz_knowledge_chunk` 并为 `sys_ai_rag_index_state` 追加实时进度 3 列）；实现基于 SHA-256 的真增量题库同步、单题容错隔离、`<=200` ID 分批向量清理、有界后台异步索引执行器（`POST /api/ai/rag/index/async`）与 Milvus 实时探活状态；引入 `pdfbox:3.0.3`（DOCX 复用 POI 5.4.0，前端零新增依赖），交付 PDF/DOCX/MD/TXT 安全魔数/膨胀率校验解析器、结构感知滑窗分块器、隔离文档集合 `ydt_driving_documents`、管理员文档管理 API（`/api/ai/rag/documents/**`）、双集合统一融合检索、`AiSource` 文档来源兼容、题库写路径脏数据联动与 `RAG_EMBEDDING` 加密模型治理（彻底消除 DashScope `Constants.apiKey` 静态污染，补齐 `dimension` 传参与 OpenAI 兼容 `/embeddings` 双协议及维度探活）；前端升级 `KnowledgeBase.vue` 为无障碍三 Tab 工作台（题库向量索引 / 通用文档知识库 / 在线召回测试），联动 `QuestionList.vue`、`AgentModelSettings.vue` 与 `AiChatPanel.vue`。
  - **最终全量回归门禁**：`vue/package.json`/`agent-graphs.yml`/`golden/v1` 零改动；后端 **1576** tests（0F/0E/15 外部环境跳过）+ `mvn package`（JAR 含 16 `V*.sql` / 0 `R*.sql`）+ MySQL 8.0.46 隔离库正反向演练 & Flyway 16 版本全链 **12/12** 零漂移（本地 `jiakao_yidiantong` 已同步 `V20261223`）+ `-Xmx448m` 冻结黄金集 `v1`（`l2` c=4 & `supervisor` c=1）**104/104** 全绿（零 OOM，真实模型状态 `"未执行"`）；前端 **87 文件 / 1145** tests + `npx vite build`（4835 模块）全绿。

## 关键已确认技术决策（勿重复推翻）

- 阶段 2A：同步分析接口标记 `@Deprecated`（下个周期退役）；修学员窗口双来源、比例预留、聚合 50 行去重排序、脏章节清洗、90 天固定滞留阈值、JWT fail-fast、结果页 U1–U5。
- 阶段 2B：空库迁移采用「纯结构基线 + 增量链 + 独立数据导入」（AC-2B-10），主脚本与 `DROP TABLE` 禁入 Flyway；2A 与 2B 并行时按 README §2.6，2B 的配置/compose/构建改动先合并。
- **阶段 3–6 重规划（2026-12-07 负责人确认）**：
  - **顺位优化**：阶段 3（观测 + 黄金集 + 管理员可视化诊断）→ 阶段 4（**L2 确定性取证极速编排 + 非管理员通俗化看板**）→ 阶段 5（**Boot 3.5.x + Spring AI 1.1.2 + SAA 1.1.2.x 依赖升级 POC**，不跨 Boot 4 追 2.x）→ 阶段 6（双层契约统一 + 巨型类拆分 + 债务退役）。
  - **非管理员彻底去技术化**：学员 / 教练 / 驾校页面**完全隐藏**图编排摘要、终稿节点、轮次、Token、护栏与图轨迹（不保留折叠入口），首屏仅呈现通俗指标卡、轻量图表、重点名单和大白话行动建议（完整报告按需展开）。
  - **纯 SVG / CSS 轻量可视化**：非管理员业务看板与管理员诊断视图（阶段耗时瀑布条、Token 构成条、简化节点流向图）均采用零外部重型图表库依赖的纯 SVG / CSS 组件。

## Git 分支、中文提交与远程同步纪律（用户明确要求）

- **独立分支开发**：每次开发或文档修改必须从最新 `main` 切出新分支，全部测试验收通过后再以 `--no-ff` 合并回 `main`；**严禁在 `main` 或同一分支上无休止堆叠不同阶段改动**。
- **中文提交说明**：每次本地 Git 提交信息必须使用**中文**清楚说明本次提交完成了什么工作。
- **定期推送远端**：每个大类/里程碑测试验证通过后，及时推送至远程仓库 `origin`（`DrivingPlatePilot-LiHG.git`）。
- **阶段收尾强制更新交接入口（用户明确要求）**：每个阶段完成并通过全量验收后，**必须**同步完成三项收尾动作，否则不视为阶段完成：① 在 `docs/superpowers/evidence/` 落盘该阶段的验收证据文档（逐条记录 AC 结论、真实命令、退出码、测试数与迁移演练）；② 更新 `AGENTS.md` 与 `CODEBUDDY.md` 中的「当前状态」「已完成阶段验收证据」「回滚锚点标签」及「下一阶段启动要求」；③ 独立分支 `--no-ff` 合并回 `main`、打锚点标签并推送 `origin`，确保下一次新对话一开场即可无损接力。
- **多智能体协同**：用户偏好后续多任务阶段由主 Agent 规划、子 Agent 执行（如 `/teamwork`），阶段内无需逐任务停顿确认，仅在硬阻塞时暂停请示。

## 本机执行约定（README §七）

在 `springboot/` 下执行 Maven 时加 `-s ../.tools/maven-settings.xml`；该 settings 被 `.gitignore` 忽略、只在本机存在，**不得写入 SPEC 命令、脚本或 CI 配置**。本地仓库实际为 `D:/maven/mavenrepos`。其他机器 / CI 使用各 SPEC 的字面命令。

## 不可破坏的约束（摘要，完整版见 CODEBUDDY.md）

- 四角色数据范围只能由服务端登录身份确定，客户端不能传人员/组织范围。
- API Key、JWT、SQL、完整 prompt、完整上游响应不得进入响应、日志或轨迹；API Key 永不回显；`.env` / `.env.local.ps1` 内容严禁泄露。
- 降级必须返回非空中文结果；数据库迁移 additive-only；历史运行、轨迹、旧前端客户端在迁移期保持可读。
- 先有验收测试再写实现（TDD 红→绿），不能删测试换绿；不换 Spring AI Alibaba 底座，不拆微服务，不引入 Dify。
- 模型配置权威在数据库；Nacos 不是前置依赖。

## 计划执行纪律

- **计划来源唯一**：规格与实施计划的唯一依据是 `docs/项目重构计划书.md`（v1.6）与 `docs/refactor-specs/` 当前版本（v2.0）及其任务拆分表；不重新头脑风暴需求、不另写重复规格。
- **冲突优先级**：`CODEBUDDY.md` → 计划书 → SPEC → 交接文档；通用方法论 / skill 与之冲突时先列出冲突点并等待确认，不自行裁决。
- 执行纪律（TDD 红绿、两段式评审、完成前验证）见 `.qoder/rules/engineering-discipline.md`。

工作区：`d:/Projects/IdeaProjects/DrivingTest-snapshot`。
