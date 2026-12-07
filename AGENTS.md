# AGENTS.md — 驾考一点通（DrivingTest-snapshot）

新会话自动加载入口。本项目完整规则以 `CODEBUDDY.md` 为准，本文件负责导航、当前阶段状态与强约束摘要。

## 开工前必读（按顺序）

1. `CODEBUDDY.md` — 项目规则、当前状态、不可破坏约束、下一阶段启动要求
2. `docs/项目重构计划书.md` **v1.5** — 总路线与边界（含 §0.2 可行性复审与 2026-12-06 L1→L2 编排演进更新）
3. `docs/refactor-specs/README.md` **v1.2** — 需求 ID / AC 编号、使用规则、并行分支协调（§2.6）、本机 Maven 调用约定（§七）
4. 已完成阶段验收证据：
   - 阶段 0：`docs/superpowers/evidence/2026-11-24-refactor-baseline.md`（已签字通过）
   - 阶段 1：`docs/superpowers/evidence/2026-12-06-stage1-verification.md`（已全量验收合并，含 `AC-01-01`~`AC-01-12` 与数据库迁移记录）
   - 阶段 2B：`docs/superpowers/evidence/2026-12-07-stage2b-verification.md`（已全量验收合并，含 `AC-2B-01`~`AC-2B-10`、Flyway 实库零漂移验证）
   - 阶段 2A：`docs/superpowers/evidence/2026-12-07-stage2a-verification.md`（已全量验收合并，含 `AC-2A-01`~`AC-2A-13`、`V20261207` 正反向演练与结果页 U1–U5）
5. 下一阶段规格：
   - 阶段 3：`docs/refactor-specs/04-阶段3-观测与黄金评测.md`（或按总计划进入后续阶段）
6. 阶段 1 运维手册：`docs/ops/agent-model-key-rotation-runbook.md`

## 当前状态（2026-12-07 刷新）

- 主干分支：`main`；远程仓库 `origin` 为 `https://github.com/Lihg0831/DrivingPlatePilot-LiHG.git`（旧库地址保留为 `upstream-old`）。
- 回滚锚点标签：
  - `pre-agent-model-config`（`9625af3`，阶段 0 基线锚点）
  - `post-agent-model-config`（`32bc29e`，阶段 1 合并锚点）
  - `post-stage-2b`（`e12625c`，阶段 2B 合并锚点）
  - `post-stage-2a`（`5e75a91`，阶段 2A 合并锚点）
- **阶段 0（SPEC-00）已验收通过并签字**：T0-3（5/5 实跑冒烟）、T0-6（MySQL 8 备份与临时库恢复演练）均通过；T0-4 结论已确认为「本地演示/已使用新 Key，接受风险不清理 Git 历史」。
- **阶段 1（SPEC-01：四角色 Agent 动态模型管理）已全部完成并 `--no-ff` 合并至 `main`（`32bc29e`）且推送 `origin`**（后端 1252 tests、前端 58 文件 / 770 tests）。
- **阶段 2B（SPEC-02B：应用架构与运维清债）已全部完成并 `--no-ff` 合并至 `main`（`e12625c`）且推送 `origin`**：
  - Flyway 9.22.3 + 纯结构基线 `V20260101__baseline_schema.sql` 接入并退役 `ExamRouteSchemaInitializer`；5 个写路径 Controller 业务下沉至 `*CommandService`；Actuator `/actuator/health` & `/actuator/info`（`show-details=never`）；首页问答 `RAG_UNAVAILABLE` 显式能力提示；Jackson 统一 `yyyy-MM-dd HH:mm:ss`（`Asia/Shanghai`）；ADR-0001~0003、Compose 健康检查与环境校验/构建脚本齐备。
- **阶段 2A（SPEC-02A：Agent 正确性、结果页与安全加固）已全部完成并 `--no-ff` 合并至 `main`（`5e75a91`）且推送 `origin`**：
  - 统计窗口统一（`AgentWindowResolver`）、聚合 50 行前去重与优先级截断及 SQL 显式排序、脏章节清洗、90 天固定滞留阈值、final author 比例预留（30%）与同步入口 `@Deprecated`、专家 ReAct 轮次上限、成对事实门禁试点、`advice` 去截断、结果页 U1–U5 全量改造、异步短窗 Redis 去重、JWT ≥32 字节 fail-fast 与 `sys_user.token_version`（`V20261207`）用户级吊销、CORS 白名单收紧、敏感正则扩展；
  - 最终门禁全绿：后端 **1310** tests（0F/0E/14 外部环境跳过）+ MySQL 8.0.46 实库 Flyway 12 版本全链 **9/9** 通过（零模式漂移，本地 `jiakao_yidiantong` 已同步至 `V20261207`）、`mvn package` 成功；前端 **59 文件 / 794** tests、`npm run build` 成功。
- **当前允许直接进入下一阶段**：**阶段 3（`SPEC-03`，观测与黄金评测）**。

## 关键已确认技术决策（勿重复推翻）

- 阶段 2A：同步分析接口标记 `@Deprecated`（下个周期退役）；修学员窗口双来源、比例预留、聚合 50 行去重排序、脏章节清洗、90 天固定滞留阈值、JWT fail-fast、结果页 U1–U5。
- 阶段 2B：空库迁移采用「纯结构基线 + 增量链 + 独立数据导入」（AC-2B-10），主脚本与 `DROP TABLE` 禁入 Flyway；2A 与 2B 并行时按 README §2.6，2B 的配置/compose/构建改动先合并。
- 阶段 4：底座升级目标为 `Spring Boot 3.5.x + Spring AI 1.1.2 + SAA 1.1.2.x`（如 `1.1.2.4-security-fix`），不跨 Boot 4 追 2.x。
- 阶段 5：已批准采用 **L1（并行专家图）→ L2（纯只读 SQL 确定性并发取证 + 结构化 JSON 流式合成）** 两步演进（见计划书 v1.5 与 `SPEC-05` v1.3）。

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

- **计划来源唯一**：规格与实施计划的唯一依据是 `docs/项目重构计划书.md`（v1.5）与 `docs/refactor-specs/` 当前版本及其任务拆分表；不重新头脑风暴需求、不另写重复规格。
- **冲突优先级**：`CODEBUDDY.md` → 计划书 → SPEC → 交接文档；通用方法论 / skill 与之冲突时先列出冲突点并等待确认，不自行裁决。
- 执行纪律（TDD 红绿、两段式评审、完成前验证）见 `.qoder/rules/engineering-discipline.md`。

工作区：`d:/Projects/IdeaProjects/DrivingTest-snapshot`。
