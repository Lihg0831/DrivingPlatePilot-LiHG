# AGENTS.md — 驾考一点通（DrivingTest-snapshot）

Qoder 会话入口。本项目完整规则以 `CODEBUDDY.md` 为准，本文件只做导航，不复制其内容。

## 开工前必读（按顺序）

1. `CODEBUDDY.md` — 项目规则、当前状态、不可破坏约束、当前启动要求
2. `docs/handoff/2026-11-24-workbuddy-to-codebuddy/handoff.md` — 已确认需求与设计决策
3. `docs/项目重构计划书.md` **v1.4** — 总路线与边界；§0.2 为 2026-11-25 可行性复审证据
4. `docs/refactor-specs/README.md` **v1.2** — 需求 ID / AC 编号、使用规则；§五 文档审阅、**§六 可行性复审、§七 本机 Maven 调用约定**
5. 当前阶段 `docs/refactor-specs/00-阶段0-基线冻结与安全止血.md`（v1.1）；其余 SPEC 版本见 README §一与各文件头
6. `docs/superpowers/evidence/2026-11-24-refactor-baseline.md` §9 / §10 / §11 — 验收状态、未验证项、签字
7. `docs/handoff/2026-11-25-workbuddy-to-qoder/handoff.md` — 本次交接说明与文档修订清单

## 当前状态（2026-11-25 20:06 刷新）

- 分支 `main`，HEAD `59e8252`；代码基线 `c85dd57`；回滚标签 `pre-agent-model-config`。
- **8 个文档文件存在未提交的本地修订**（可行性复审，计划书 v1.4 / 文档集 v1.2）。以工作区当前文本为准，不要引用 v1.3 / v1.1 旧版内容或行号。
- 阶段 0 已执行并合并，但**未验收**：AC-00-06 未通过（数据库备份/恢复演练未执行，无 MySQL 口令）；AC-00-04 结论待负责人；四角色与普通问答真实运行未验证；负责人签字未填写。
- **阶段 0 未验收前不得开始阶段 1 / SPEC-01，不得提前写模型配置代码；接手时不要改业务代码。**

## 两处按旧文本执行会失败的设计（已修订，见 README §六）

- 阶段 2B：空库迁移不再从 `V20260728` 起跑，改为「纯结构基线 + 增量链 + 独立数据导入」（新增 AC-2B-10）。
- 阶段 1：只引 `spring-ai-openai` 核心库，**禁引 starter**；连接测试须避开 180 秒的 `@Primary RestClient.Builder`。

README §6.4 的 4 项仍属未验证，不得当作事实引用。

## 本机执行约定（README §七）

在 `springboot/` 下执行 Maven 时加 `-s ../.tools/maven-settings.xml`；该 settings 被 `.gitignore` 忽略、只在本机存在，**不得写入 SPEC 命令、脚本或 CI 配置**。本地仓库实际为 `D:/maven/mavenrepos`。其他机器 / CI 使用各 SPEC 的字面命令。

## 不可破坏的约束（摘要，完整版见 CODEBUDDY.md）

- 四角色数据范围只能由服务端登录身份确定，客户端不能传人员/组织范围。
- API Key、JWT、SQL、完整 prompt、完整上游响应不得进入响应、日志或轨迹；API Key 永不回显。
- 降级必须返回非空中文结果；数据库迁移 additive-only；历史运行、轨迹、旧前端客户端在迁移期可读。
- 先有验收测试再写实现，不能删测试换绿；不换 Spring AI Alibaba 底座，不拆微服务，不引入 Dify。
- 模型配置权威在数据库；Nacos 不是前置依赖。

## 对话存档（按需查阅，不自动加载）

- `docs/handoff/2026-11-24-workbuddy-to-codebuddy/transcript.md` / `.json`：2026-11-24 22:13 的可见对话快照（35 条），已剔除系统提示、内部推理、工具输出并脱敏；不是完整运行时导出，也不含其后的对话。
- 本会话导出文件清单见 `docs/handoff/2026-11-25-workbuddy-to-qoder/handoff.md` §2（尚未生成）。
- 需要追溯上下文时用 `@file` 精确引用；不要把整份规格或 transcript 一次性粘进对话。

## 工作方式

每个改动对应 FR ID，每个验收对应 AC ID；只做当前阶段，不顺手优化无关债务；代码完成后运行规格指定测试并记录真实退出状态；不把「已修改」说成「已验证」。

## 计划执行纪律

- **计划来源唯一**：规格与实施计划的唯一依据是 `docs/项目重构计划书.md` 与 `docs/refactor-specs/` 当前版本及其任务拆分表（T1-1…）；不重新头脑风暴需求、不另写规格或实施计划、不新建 worktree。
- **单任务推进**：一次对话只执行一个任务 ID，用 `@file` 引用对应 SPEC 章节；完成后输出证据并停止，等确认后再下发下一个任务。
- **冲突优先级**：`CODEBUDDY.md` → 计划书 → SPEC → 交接文档；通用方法论 / skill 与之冲突时先列出冲突点并等待确认，不自行裁决。
- 阶段门禁未满足（阶段 0 验收签字、本阶段待确认项关闭、分支从最新 main 切出）时只输出阻塞清单，不写代码。
- 执行纪律（TDD 红绿、两段式评审、完成前验证）见 `.qoder/rules/engineering-discipline.md`；规则内容与本文件冲突时以规则为准。

注意：`CODEBUDDY.md`「当前启动要求」第 2 条列出的未跟踪项清单已过时——本次交接额外新增 `AGENTS.md`、`.qoder/rules/`、`docs/handoff/2026-11-25-workbuddy-to-qoder/` 三项。

工作区：`C:/Users/ASUS/IdeaProjects/DrivingTest-snapshot`。
