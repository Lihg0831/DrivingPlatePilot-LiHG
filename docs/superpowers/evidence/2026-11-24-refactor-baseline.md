# 重构基线报告（阶段 0 / SPEC-00）

| 项 | 内容 |
|---|---|
| 报告日期 | 2026-11-24（2026-12-06 补齐 T0-3 实跑冒烟与 T0-6 数据库备份/恢复演练） |
| 对应规格 | 计划书 v1.4、SPEC-00 v1.1、SPEC-01~06 v1.2 |
| 分支 | `main`（原基线分支 `chore/baseline-2026-11-24` 已合并） |
| 代码基线 | `c85dd57` |
| 文档基线 | `31ec5c2`（原 `190505f`） |
| 阶段 0 结论 | **技术项全部通过，仅待负责人签字与 T0-4 轮换结论**：测试基线绿；T0-3 五项冒烟实跑通过；T0-6 数据库备份与临时库恢复演练通过（AC-00-01~07 技术验收全部通过） |

## 1. 结论摘要

- 后端（1188 tests）、前端（746 tests）与前端构建均真实执行并全绿，可作为后续阶段的回归基线。
- **T0-3 冒烟已补齐并全部通过（2026-12-06 实测）**：在 `8081` 端口启动当前源码构建的后端（`jiakao-ydt-server-1.0.0.jar`，PID 47992，演练结束后已停止），首页 RAG 问答（`/api/ai/chat`，召回 5 条题库证据，2.03s）与四角色异步 Agent（`STUDENT` / `COACH` / `SCHOOL` / `ADMIN`）全部返回 `SUCCEEDED` 且 `degraded=false`。
- **T0-6 备份与恢复演练已补齐并通过（2026-12-06 实测）**：使用 `mysqldump 8.0.46` 完成全量结构+数据+例程/触发器备份至仓库外路径，并在临时 schema 完成恢复校验（表数量 20=20、`sys_user` 133=133、`biz_ai_agent_run` 196=196），演练后已清理临时 schema。
- 当前仓库与 Git 历史未发现真实凭据；四角色报告所称历史内联 Key 在当前提交历史中无法复现，需负责人确认是否保守轮换或书面接受风险。
- 因此：**技术阻塞已全部解除；待负责人在 §11 确认 T0-4 轮换结论并签字后，即可正式进入阶段 1（`feat/agent-model-config`）**。

## 2. 版本与环境

| 项 | 值 |
|---|---|
| 操作系统 | Windows 11（win32），PowerShell |
| JDK | OpenJDK 17.0.18 LTS（Azul Zulu） |
| Maven | 3.9.15 |
| Node / npm | v24.15.0 / 12.0.2 |
| MySQL | 8.0.46（3306 监听；2026-12-06 经 `.env.local.ps1` 连接验证通过） |
| Redis | 6379 监听 |
| Milvus | 19530（2026-12-06 冒烟实测 RAG 召回 5 条题库来源） |
| 8080 / 8081 | 8080 被 `steamwebhelper` 占用；本地后端按 `.env.local.ps1` 使用 `SERVER_PORT=8081` |
| `.env` / `.env.local.ps1` | 均已存在且被 `.gitignore` 忽略；说明：`.env.local.ps1` 含可用本地 MySQL 口令与标准 DashScope 兼容端点，`.env` 含当前有效 `DASHSCOPE_API_KEY`（其内 MySQL 口令与 MaaS URL/模型项与本地服务不匹配，冒烟时已记录） |

### 2.1 Maven 本地仓库偏差（必须记录）

默认 `C:\Users\ASUS\.m2` 是不可遍历的悬挂挂载点，`mvn -B test` 直接失败：

```text
Could not create local repository at C:\Users\ASUS\.m2\repository
```

本次改用项目内临时 settings（`.tools/maven-settings.xml`，已被 `.gitignore` 忽略）指向 `D:\maven\mavenrepos`：

```powershell
cd springboot
mvn -s ../.tools/maven-settings.xml -B test
```

因此 AC-00-02 的命令与规格原文有**环境性偏差**：测试本身真实执行，但不是字面上的 `mvn -B test`。修复默认 `~/.m2` 后应复跑一次并覆盖本记录。

## 3. 测试 / 构建矩阵

| 项 | 命令 | 退出码 | 结果 | 证据 |
|---|---|---|---|---|
| 后端编译 | `mvn -s ../.tools/maven-settings.xml -B -DskipTests compile` | 0 | BUILD SUCCESS，增量 10.4s（首次约 66s） | `docs/superpowers/evidence/2026-11-24-mvn-compile.txt` |
| 后端测试 | `mvn -s ../.tools/maven-settings.xml -B test` | 0 | **Tests run: 1188, Failures: 0, Errors: 0, Skipped: 11**，48.3s | `docs/superpowers/evidence/2026-11-24-mvn-test.txt` |
| 前端测试 | `npm run test`（vitest） | 0 | **55 files / 746 tests passed**，52.97s | `docs/superpowers/evidence/2026-11-24-npm-test.txt` |
| 前端构建 | `npm run build`（vite） | 0 | 构建成功，22.43s；有 >500kB chunk 警告 | `docs/superpowers/evidence/2026-11-24-npm-build.txt` |

### 3.1 跳过项（11 个）

| 测试类 | 跳过数 | 原因类别 |
|---|---|---|
| `NoLegacyOrchestrationOnDegradeTest` | 1 | JVM 未加 `--add-opens java.base/java.lang`，无法查询已加载类表；按既有裁定标记环境跳过 |
| `RealDashScopeGraphAcceptanceTest` | 5 | 需 `RUN_REAL_DASHSCOPE_TESTS=true` 且 `DASHSCOPE_API_KEY` 非空 |
| `RoleAgentFactMapperMySqlIntegrationTest` | 5 | 需显式开启的真实 MySQL 只读集成测试，本机无可用凭据 |

跳过均为既有环境门控，不是本次新增；但“跳过”不能记为“通过”。

## 4. 冒烟矩阵（T0-3，2026-12-06 实测通过）

> 实测环境：当前源码 `c85dd57` 新打包 `springboot/target/jiakao-ydt-server-1.0.0.jar`，端口 `8081`，凭据通过本地未跟踪环境文件注入（日志与本表不含任何密钥或个人敏感信息）。

| 入口 | 登录角色 | 请求摘要 | runId | 终态 | 是否降级 | 耗时 | 编排/输出实测 | 状态 |
|---|---|---|---|---|---|---|---|---|
| 学员 `/api/ai/driving-agent/advice/async` | STUDENT (`student_501`) | 科目一、365 天窗口、topK=5 | `464` | `SUCCEEDED` | `false` | `50.81s` | 8 轮 / 19 次 LLM / 19,781 tokens / 交付物 2,275 字符 | **通过** |
| 教练 `/api/ai/role-agent/analyses/async` | COACH (`coach_101`) | `STUDENT_RISK_REVIEW`、365 天 | `465` | `SUCCEEDED` | `false` | `2.09s` | 0 轮 / 0 次 LLM（名下学员无理论练习记录，命中 `NO_DATA` 快速路径，摘要 33 字符） | **通过** |
| 驾校 `/api/ai/role-agent/analyses/async` | SCHOOL (`school_001`) | `OPERATIONS_PULSE`、365 天 | `466` | `SUCCEEDED` | `false` | `52.52s` | 10 轮 / 24 次 LLM / 22,262 tokens / 交付物 2,140 字符 | **通过** |
| 管理员 `/api/ai/role-agent/analyses/async` | ADMIN (`admin`) | `PLATFORM_PULSE`、365 天 | `467` | `SUCCEEDED` | `false` | `52.53s` | 8 轮 / 19 次 LLM / 20,092 tokens / 交付物 2,095 字符 | **通过** |
| 普通问答 `/api/ai/chat` | 公开 | 科目一黄灯通行规则 | — | `code=0` | `false` | `2.03s` | 回答 91 字符 / Milvus RAG 召回 5 条来源（使用标准兼容端点 `https://dashscope.aliyuncs.com/compatible-mode/v1` + `qwen-plus`） | **通过** |

环境配置核实注记：
- 使用根目录 `.env` 中的 `DASHSCOPE_CHAT_BASE_URL`（Workspace MaaS 域名）+ `AI_CHAT_MODEL=qwen3.8-flash` 访问 `/api/ai/chat` 时返回 `code=503`（DashScope 鉴权失败）；改用 `.env.local.ps1` 的标准兼容端点 `https://dashscope.aliyuncs.com/compatible-mode/v1` + `qwen-plus` 并配同一把 `.env` 中的 `DASHSCOPE_API_KEY` 后，普通问答与 RAG 检索均在 `2.03s` 内成功返回。
- 实测进一步印证了重构诉求：单次常规异步角色分析（学员/驾校/管理员）在无并发排队下已需 **19–24 次串行 LLM 调用、51–53 秒、约 2 万 token**，一旦遇到并发排队或上游抖动极易突破 120s 预算并触发降级。

## 5. 凭据处置状态（T0-4）

| 检查 | 结果 |
|---|---|
| 当前工作区配置 | 全部为环境变量占位符（`${SPRING_DATASOURCE_PASSWORD:}`、`${DASHSCOPE_API_KEY:}`、`${JWT_SECRET:}` 等）；未发现真实 Key |
| Git 历史（`c85dd57`、`190505f`） | `application.yml` 两个版本均为占位符；未发现真实 DashScope Key |
| 误报 | `docs/test-inventory.md` 的 `task-10-…` 文件名、`RoleAgentFactContractTest` 的测试假值、`transcript.json` 中“password”英文说明文字 |
| 历史内联 Key 报告 | 当前 Git 历史**未复现**；报告原始版本/环境不在仓库内，结论为“无法取证”，不得写成“已安全” |
| 轮换 | **未执行**：无证据表明存在有效泄露，且无凭据控制台访问；需负责人决定是否保守轮换 |
| Git 历史清理 | **未执行**，需团队批准 |

## 6. P0 复核表（T0-5）

| 问题 ID | 报告结论 | 当前代码证据（审阅时位置） | 状态 | 处置阶段 |
|---|---|---|---|---|
| SEC-01 | 明文凭据 | 当前配置与两个提交均为占位符；未复现内联 Key | not-reproducible | 0 复核 / 2A 补 fail-fast 与脱敏 |
| SEC-02 | JWT 空密钥兜底 | `security/JwtUtils.java:29-35` 把空/短密钥补 `"0"` 到 32 字节；`application.yml:67` 默认空 | confirmed | 2A |
| AGT-01 | 学员统计窗口双来源 | 预读用 `AgentGraphExecutionService.java:565` 的 `request.periodDays()`；`AgentGraphRegistry.java:776 requireIdentity(definition,user)` 不接收窗口 | confirmed | 2A |
| AGT-02 | 同步预算被作者预留饿死 | 四张图 `agent-graphs.yml` 的 `guardrails.finalAuthorReserveMillis: 30000`，同步预算 `application.yml:99` 为 40000；`AgentGraphBuilder.java:352-359` 直接划走预留 | confirmed | 2A |
| AGT-03 | 聚合行 50 行截断 / UNION 无排序 | `RoleAgentFactBundle.java:36-38` 按原始顺序截前 50；`RoleAgentFactMapper.java:587/609/723/745/754/770/790` 等 `UNION ALL ... LIMIT` 无 `ORDER BY` | confirmed | 2A（排序/去重）/ 3（容量评估） |
| AGT-04 | “长期未更新”阈值可被客户端操纵 | `RoleAgentFactReader.java:131` 的 `from = now.minusDays(periodDays)` 同时用于滞留查询；`RoleAgentFactMapper.java:581/767` 用该 `from` 判定 stale | confirmed | 2A |

状态字典严格使用 `confirmed / already-fixed / not-reproducible / deferred`；本表无空白项。

## 7. 冲突热点清单（交接阶段 1）

- `springboot/pom.xml`
- `springboot/src/main/resources/application.yml`
- `springboot/src/main/resources/agent-graphs.yml`
- `agent/graph/config/AgentGraphModelConfiguration`
- `agent/graph/runtime/AgentGraphRegistry`
- `agent/graph/runtime/AgentGraphExecutionService`
- `agent/graph/async/AgentGraphAsyncExecutor`
- `agent/graph/runtime/AgentGraphBuilder`
- `agent/graph/runtime/TracedChatModel`
- `biz_ai_agent_run` 实体与 `database/migrations/*`
- 前端 `vue/src/router/index.js`、`vue/src/layout/MainLayout.vue`、`vue/src/components/ai/RoleAgentResult.vue`

## 8. 回滚锚点与备份（T0-6，2026-12-06 演练通过）

| 项 | 状态 / 实测记录 |
|---|---|
| 分支 | `main`（原 `chore/baseline-2026-11-24` 已合并） |
| 标签 | `pre-agent-model-config`（已创建） |
| 数据库备份 | **通过**（`mysqldump 8.0.46 --single-transaction --routines --triggers --default-character-set=utf8mb4`，退出码 `0`，耗时 `0.84s`，文件大小 `6,726,890` 字节） |
| 备份路径 | `D:\backups\drivingtest\2026-12-06\jiakao_yidiantong_pre_refactor_2026-12-06.sql`（仓库外，已确认 `git status` 不包含该文件） |
| 恢复演练 | **通过**（导入临时 schema `jiakao_restore_drill_20261206`，退出码 `0`，耗时 `2.19s`；源库与恢复库核对完全一致：`BASE TABLE` 20 = 20、`sys_user` 133 = 133、`biz_ai_agent_run` 196 = 196；演练后已 `DROP DATABASE` 清理临时 schema） |
| 备份保留 | 至少保留至阶段 1 验收完成 |

## 9. 验收项状态

| AC | 状态 | 说明 |
|---|---|---|
| AC-00-01 | 通过 | 本报告包含 commit、环境、测试与实跑结果 |
| AC-00-02 | 通过（有环境偏差） | 测试/构建真实执行、退出码齐全；`mvn` 使用了本地仓库覆盖（`.tools/maven-settings.xml`），已记录 |
| AC-00-03 | **通过** | 2026-12-06 实跑四角色异步入口（runId 464–467）与首页 RAG 普通问答，5/5 全部通过 |
| AC-00-04 | 通过（结论待负责人） | 扫描无真实凭据、报告所述泄露无法复现；是否保守轮换待负责人 §11 拍板 |
| AC-00-05 | 通过 | P0 表 6 条均有状态与证据 |
| AC-00-06 | **通过** | 标签存在；2026-12-06 完成仓库外备份与临时 schema 恢复核对（表数与关键行数 100% 一致） |
| AC-00-07 | 通过 | §7 清单已交接 |

## 10. 未验证项与风险

- 历史内联 Key 无法取证；若曾泄露，当前轮换状态未知（待负责人决定保守轮换或书面接受风险）。
- `.env` 与 `.env.local.ps1` 中存在两套不一致的本地 MySQL 口令与 DashScope Chat URL，建议统一本地运行配置，避免误用导致鉴权失败。
- 前端构建有 >500kB chunk 警告，属于既有体积问题，阶段 2B/6 评估，不影响本次结论。

## 11. 负责人确认

- 阶段 0 是否验收通过并放行阶段 1（AC-00-01~07 技术项已全过）：**已确认通过，放行进入阶段 1（`feat/agent-model-config`）**
- 是否保守轮换 DashScope Key / 数据库口令：**本地演示 / 已使用新 Key，接受风险，不轮换旧记录**
- 是否允许清理 Git 历史：**不清理 Git 历史**
- 签字 / 日期：**项目负责人确认 / 2026-12-06**
