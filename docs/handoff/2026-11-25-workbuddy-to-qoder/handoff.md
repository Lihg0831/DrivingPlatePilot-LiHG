# WorkBuddy → Qoder 项目交接

| 项 | 内容 |
|---|---|
| 交接日期 / 最近刷新 | 2026-11-25 / 2026-11-25 20:06 |
| 源 / 目标 | WorkBuddy 会话「规划项目重构与角色模型配置功能」 → Qoder |
| 工作目录 | `C:/Users/ASUS/IdeaProjects/DrivingTest-snapshot` |
| 分支 / HEAD | `main` / `59e8252`（`docs: correct stage 0 acceptance-item status`） |
| 代码基线 | `c85dd57` |
| 回滚标签 | `pre-agent-model-config`（已建） |
| 文档版本 | 计划书 **v1.4**；`docs/refactor-specs/` **v1.2**（SPEC-00/02A/06 仍为 v1.1） |
| 文档修订状态 | **8 个已跟踪文件为未提交的本地修改**（2026-11-25 可行性复审），HEAD 未变 |
| 阶段状态 | 阶段 0 已执行并合并，**未验收**；业务代码未重构 |
| 交接口径 | 分层组合：`AGENTS.md` 索引自动加载；完整对话存档按需 `@file` 查阅 |
| 桥接文件 | 根目录 `AGENTS.md` |

`CODEBUDDY.md` 不会被 Qoder 自动读取，Qoder 原生识别项目根目录的 `AGENTS.md` 与 `.qoder/rules/`。因此本次交接的核心是把阅读顺序与约束写进 `AGENTS.md`，而不是复制一份规则。

## 1. 口径与分工

- **自动加载层**：`AGENTS.md`（索引与约束）+ 按阅读顺序打开的 `CODEBUDDY.md`、计划书、SPEC、基线报告。这是实际编码使用的「有效上下文」。
- **按需查阅层**：完整对话导出与历史存档。Qoder 每次会话只加载一次 `AGENTS.md`，全文不塞进入口文件；需要追溯「为什么这么定」时用 `@file` 引用。

## 2. 待补充的导出文件（尚未生成，勿视为已有）

在 WorkBuddy 会话中导出后放入本目录，并在此登记文件名与导出时间：

| 文件 | 状态 | 说明 |
|---|---|---|
| `transcript.md` | 待导出 | 本会话完整可见对话，需覆盖 2026-11-24 22:13 之后的部分（含本次文档修订讨论） |
| `transcript.json` | 待导出（可选） | JSON 保留完整时间线 |

导出注意：官方 `/export` 的 ZIP 归档可能包含提示词、本地路径和敏感信息；提交仓库前须检查并脱敏，禁止把 API Key、JWT、SQL、完整 prompt 写入仓库。

既有存档（只读参考，不覆盖）：`docs/handoff/2026-11-24-workbuddy-to-codebuddy/transcript.md` / `.json`，导出于 2026-11-24 22:13，35 条可见消息；按该目录 `handoff.md` §8，已剔除系统提示、内部推理、工具参数与结果原文并做脱敏。**它是「可见对话存档」，不是「全部内容」，也不含其后的对话。**

## 3. 已有资产索引

- `CODEBUDDY.md` — 规则与当前启动要求（权威）；本轮新增可行性复审结论与本机 Maven 提示
- `docs/handoff/2026-11-24-workbuddy-to-codebuddy/handoff.md` — 需求、设计决策、代码事实、首次启动提示词
- `docs/项目重构计划书.md` **v1.4** — §0.1 文档审阅、§0.2 可行性复审证据
- `docs/refactor-specs/README.md` **v1.2** — §五 文档审阅、§六 可行性复审、§七 本机 Maven 调用约定
- `docs/refactor-specs/00-…07-` 共 8 份阶段规格，版本见各文件头
- `docs/superpowers/evidence/2026-11-24-refactor-baseline.md` — §2.1 Maven 环境、§9 验收状态、§10 风险、§11 签字
- `docs/superpowers/evidence/2026-11-24-credential-scan.md` — 凭据扫描

注意：2026-11-24 的 `handoff.md` 记录 HEAD 为 `190505f`、工作目录为 `d:\Projects\…`，均为当时值；以本表为准。

### 3.1 本次文档修订（2026-11-25 可行性复审，v1.4 / v1.2）

本轮回答「按文档照做能否做成」，取证对象是代码、本地依赖仓库、数据库脚本与框架字节码；结论为技术路线成立、阶段顺序不变，但 **2 项按原文执行会失败**。`git diff --stat` 为 8 个文件、282 行新增 / 53 行删除，**均未提交**。

| 文件 | 版本 | 关键变化 |
|---|---|---|
| `CODEBUDDY.md` | — | 版本改 v1.4 / v1.2；新增复审结论与 Maven 约定 |
| `docs/项目重构计划书.md` | v1.4 | 新增 §0.2 复审证据与结论 |
| `docs/refactor-specs/README.md` | v1.2 | 新增 §六 复审记录、§七 本机 Maven 约定；2B 文档地图改「结构基线 + Flyway」 |
| `01-阶段1-Agent模型管理.md` | v1.2 | **禁引 `spring-ai-openai` starter，只引核心库**；连接测试避开 180 秒 `@Primary RestClient.Builder` |
| `03-阶段2B-应用架构与运维.md` | v1.2 | **空库迁移改「纯结构基线 + 增量链 + 独立数据导入」**；新增 AC-2B-10 |
| `04-阶段3-观测与黄金评测.md` | v1.2 | 新增资源采集 AC-03-09 |
| `05-阶段4-依赖升级POC.md` | v1.2 | 新增依赖检查点 AC-04-10 |
| `06-阶段5-Agent编排与性能.md` | v1.2 | 新增并行上限 AC-05-11 |
| `00-` / `02-` / `07-` 三份 | v1.1 | 本轮未改 |

补充约束：

- `README.md` §6.3 列出 6 项「核实为可行」，不必重复验证；§6.4 的 4 项**仍未验证，不得当作事实引用**（应用上下文缺省启动、工具调用真实往返、存量库结构漂移、MyBatis-Plus 在 Boot 3.5 下的依赖链）。
- 本机 Maven：在 `springboot/` 下加 `-s ../.tools/maven-settings.xml`；该 settings 被 `.gitignore` 忽略，**不得写进任何 SPEC 命令、脚本或 CI 配置**；本地仓库为 `D:/maven/mavenrepos`；其他机器 / CI 用 SPEC 字面命令。

## 4. 阶段 0 未完成项（接手优先核对）

| 项 | 状态 | 依据 |
|---|---|---|
| AC-00-06 | **未通过** | 数据库备份 / 恢复演练未执行，无 MySQL 口令（`mysqldump 8.0.46` 已安装） |
| AC-00-04 | 通过但结论待负责人 | 未发现真实凭据、报告所述历史内联 Key 无法复现；是否保守轮换待决定 |
| 四角色 + 普通问答冒烟 | 未执行（环境阻塞） | 无数据库口令 / 模型 Key；不得伪报通过 |
| 负责人签字 | 待填写 | 基线报告 §11；阶段 0 是否按「测试基线绿、运行与备份待补」接受，待确认 |

阻塞解除、签字完成前不得开始阶段 1 / `SPEC-01`。

## 5. Qoder 首次启动提示词

```text
先读项目根目录 AGENTS.md 与 CODEBUDDY.md，按其中阅读顺序依次读完，再读
docs/superpowers/evidence/2026-11-24-refactor-baseline.md 的 §9/§10/§11。
不要修改任何代码。请：
1) 确认 CODEBUDDY.md、计划书 v1.4、README v1.2 的版本一致，并复述 README §六
   两处阻断修订与 §七 本机 Maven 约定；
2) 20 行内总结目标、已确认决策、当前阶段、未通过的 AC；
3) 给出 git status 与 HEAD，说明哪些文档修订尚未提交、未跟踪项有哪些；
4) 列出 T0-3 / T0-4 / T0-6 的阻塞项与所需凭据；
5) 列出需要我确认的问题，等我确认后再行动。
```

## 6. 边界

- 本次刷新只改动 `AGENTS.md` 与本文件；**未改动用户更新的 8 个文档，也未改动任何业务代码**。
- 8 个文档修订与两个交接文件当前均为 Git 未提交状态，团队共享需显式提交。
- `CODEBUDDY.md`「当前启动要求」第 2 条列出的未跟踪项清单已过时：本次交接额外新增 `AGENTS.md` 与 `docs/handoff/2026-11-25-workbuddy-to-qoder/` 两项。
- 交接不通过 WorkBuddy 分享链接完成：该链接为只读网页快照，Qoder 规则只接受自然语言、不接受链接，且无法保证鉴权后可读。
- 不要把 `~/.workbuddy` 会话数据库复制到 Qoder 配置目录；不要一次性把整份阶段规格粘进对话。
