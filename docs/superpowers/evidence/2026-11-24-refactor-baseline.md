# 重构基线报告（阶段 0 / SPEC-00）

| 项 | 内容 |
|---|---|
| 报告日期 | 2026-11-24 |
| 对应规格 | 计划书 v1.3、SPEC-00 v1.1、SPEC-01~06 v1.1 |
| 分支 | `chore/baseline-2026-11-24` |
| 代码基线 | `c85dd57` |
| 文档基线 | `190505f` |
| 阶段 0 结论 | **未完全验收**：测试基线绿；冒烟已记录为环境阻塞；数据库备份/恢复未执行；轮换决定待负责人 |

## 1. 结论摘要

- 后端、前端测试与前端构建均真实执行并全绿，可作为后续阶段的回归基线。
- 四角色与普通问答冒烟**未执行**：本机缺少数据库口令与模型 API Key，且 8080 被无关进程占用；不得把“测试绿”当作“运行可用”。
- 当前仓库与 Git 历史未发现真实凭据；四角色报告所称历史内联 Key 在当前两个提交中无法复现，需外部取证。
- 数据库备份/恢复演练**未执行**：MySQL 在 3306 监听，但无可用账号口令。
- 因此：**不满足 SPEC-00 §15 的全部出口条件，不开始阶段 1**。

## 2. 版本与环境

| 项 | 值 |
|---|---|
| 操作系统 | Windows 11（win32），PowerShell |
| JDK | OpenJDK 17.0.18 LTS（Azul Zulu） |
| Maven | 3.9.15 |
| Node / npm | v24.15.0 / 12.0.2 |
| MySQL | 8.0.46（3306 监听；无可用口令） |
| Redis | 6379 监听 |
| Milvus | 19530 未监听 |
| 8080 | 被 `steamwebhelper` 占用，不是本项目后端 |
| `.env` | 不存在；仅有 `.env.example`、`deploy/.env.deploy.example`、`vue/.env.example` |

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

## 4. 冒烟矩阵（T0-3）

| 入口 | 登录角色 | 状态 | 原因 |
|---|---|---|---|
| 学员 `/ai/driving-agent/advice/async` | STUDENT | 未执行（环境阻塞） | 无数据库口令、无模型 Key；后端未启动 |
| 教练 `/ai/role-agent/analyses/async` | COACH | 未执行（环境阻塞） | 同上 |
| 驾校 `/ai/role-agent/analyses/async` | SCHOOL | 未执行（环境阻塞） | 同上 |
| 管理员 `/ai/role-agent/analyses/async` | ADMIN | 未执行（环境阻塞） | 同上 |
| 普通问答 `/ai/chat` | 公开 | 未执行（环境阻塞） | 同上 |

补充：前端构建成功只证明静态产物可生成；后端单测证明装配与合同，不证明“真实模型可调用”。阶段 1 发布前必须补真实或模拟供应商的工具调用证据（AC-01-07）。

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

## 8. 回滚锚点与备份

| 项 | 状态 |
|---|---|
| 分支 | `chore/baseline-2026-11-24` |
| 标签 | `pre-agent-model-config`（阶段 0 合并提交上创建） |
| 数据库备份 | **未执行**：无可用 MySQL 口令；`mysqldump 8.0.46` 已安装 |
| 恢复演练 | **未执行** |
| 备份路径 | 未产生 |

## 9. 验收项状态

| AC | 状态 | 说明 |
|---|---|---|
| AC-00-01 | 通过 | 本报告包含 commit、环境、测试结果 |
| AC-00-02 | 通过（有环境偏差） | 测试/构建真实执行、退出码齐全；`mvn` 使用了本地仓库覆盖，不是字面命令，已记录 |
| AC-00-03 | 通过 | 冒烟状态明确：全部“未执行（环境阻塞）”，原因齐全，未伪报通过 |
| AC-00-04 | 通过（结论待负责人） | 扫描有明确结论：未发现真实凭据、报告所述泄露无法复现；是否保守轮换待决定 |
| AC-00-05 | 通过 | P0 表 6 条均有状态与证据 |
| AC-00-06 | **未通过** | 标签已建；数据库备份/恢复演练未执行（无 MySQL 口令） |
| AC-00-07 | 通过 | §7 清单已交接 |

## 10. 未验证项与风险

- 四角色与普通问答真实运行未验证；不能据此判断降级合同、数据边界在运行期仍成立。
- 数据库备份/恢复未验证；阶段 1 的迁移回滚演练没有基线备份可用。
- 历史内联 Key 无法取证；若曾泄露，当前轮换状态未知。
- 前端构建有 >500kB chunk 警告，属于既有体积问题，阶段 2B/6 评估，不影响本次结论。

## 11. 负责人确认

- 阶段 0 是否接受为“测试基线绿、运行与备份待补”的中间状态：**待确认**
- 是否保守轮换 DashScope Key / 数据库口令：**待确认**
- 是否允许清理 Git 历史：**待确认**
- 签字/日期：**待填写**
