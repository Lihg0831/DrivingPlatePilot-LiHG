# WorkBuddy → CodeBuddy 项目交接

| 项 | 内容 |
|---|---|
| 交接日期 | 2026-11-24 |
| 项目 | 驾考一点通（DrivingTest） |
| 工作目录 | `C:\Users\ASUS\IdeaProjects\DrivingTest-snapshot` |
| 当前分支 | `main` |
| 当前提交 | `c85dd57` |
| 交接状态 | 规划与阶段规格已完成，业务代码尚未开始重构 |
| 可见对话存档 | `transcript.md` / `transcript.json` |

## 1. 下一阶段目标

用户要求在正式重构前，先完成一项功能：

> 管理员可对 STUDENT、COACH、SCHOOL、ADMIN 四个角色的 Agent 模型进行配置，自定义 `baseUrl`、`apiKey`、`modelName`。

已确认规格：

- 四个角色都可配置；
- 全局默认 + 单角色字段级覆盖；
- 配置只对新提交任务生效；
- 运行中和排队中的任务使用提交时固定的修订；
- 不修改首页普通问答、RAG、Embedding；
- API Key 永不回显；
- 不引入 Nacos 作为前置依赖。

该功能对应 `SPEC-01`。但按总计划，先执行 `SPEC-00` 阶段 0，建立测试/环境/凭据基线，再进入模型配置开发。

## 2. 已完成产物

### 2.1 总计划

- `docs/项目重构计划书.md`（v1.2）

包含：

- 基线冻结；
- 阶段 1 模型配置；
- 阶段 2A 正确性/安全；
- 阶段 2B 应用架构/运维；
- 阶段 3 观测/黄金集；
- 阶段 4 依赖升级 POC；
- 阶段 5 编排/性能；
- 阶段 6 契约/结构收敛；
- 回滚、验证矩阵、风险和完成标准。

### 2.2 阶段规格

入口：`docs/refactor-specs/README.md`

| 阶段 | 文件 |
|---|---|
| 0 | `00-阶段0-基线冻结与安全止血.md` |
| 1 | `01-阶段1-Agent模型管理.md` |
| 2A | `02-阶段2A-Agent正确性与安全.md` |
| 2B | `03-阶段2B-应用架构与运维.md` |
| 3 | `04-阶段3-观测与黄金评测.md` |
| 4 | `05-阶段4-依赖升级POC.md` |
| 5 | `06-阶段5-Agent编排与性能.md` |
| 6 | `07-阶段6-契约统一与结构收敛.md` |

每份均包含：需求、非目标、现状改造点、数据/接口/类/流程设计、测试、验收、任务拆分、风险、阶段出口和需求追踪矩阵。

### 2.3 调研与评审

- `docs/四角色Agent功能评审报告.md`（已跟踪）
- `docs/系统架构评审报告.md`
- `docs/code-quality-audit-report.md`（已跟踪）
- `docs/agent-latency-refactor-research.md`
- `docs/agent-platform-upgrade-compatibility-research.md`
- `docs/agent-config-mapping-and-token-optimization.md`
- `docs/agent-config-poc/`

## 3. 当前代码事实

这些结论来自直接读码，不依赖过期报告行号：

- `AgentGraphModelConfiguration` 当前只创建一个 `@Primary` 图模型 Bean，模型名固定为 `qwen-plus`。
- `AgentGraphRegistry` 与 `AgentGraphExecutionService` 直接依赖该单例模型。
- 异步执行器交接的是 `AgentGraphExecutionService.Prepared`，不是裸 `runId`。
- 普通首页问答走 `OpenAiChatService` 的独立 HTTP 客户端，不经过图模型。
- 当前分支上没有业务代码改动；工作区主要是未跟踪的调研/计划/规格文档。
- 本轮没有运行 `mvn test`、前端测试或构建，因此不得把历史报告中的测试数字当成本次证据。

## 4. 关键设计决策

1. **不推倒重写**：保留四张图、19 张专家卡、数据边界、降级契约、轨迹和前端工作台。
2. **阶段 1 配置权威在数据库**：不可变修订 + 全局/角色继承。
3. **Key 与 Origin 绑定**：更换 URL 必须重新录入该地址的 Key；禁止环境 Key 被任意自定义 URL 继承。
4. **运行固定**：`Prepared` 携带不可变配置快照；数据库修订号用于审计。
5. **主密钥独立**：`AI_AGENT_CONFIG_MASTER_KEY`，AES-256-GCM + AAD；不得复用 JWT Secret。
6. **两种协议**：`DASHSCOPE_NATIVE` 与 `OPENAI_COMPATIBLE`，必须先过工具调用预检；若依赖冲突，暂停功能发布做 POC，不能假装支持。
7. **先观测再优化**：阶段 3 建基线，阶段 5 才能并行/换模型/砍调用。
8. **Nacos 不是前置**：模型配置走数据库；Nacos 最多作为后续可选 Prompt 源。

## 5. 不能破坏的约束

- 四角色数据范围只由服务端登录身份确定，客户端不能指定学生/教练/驾校/管理员 ID。
- API Key、JWT、SQL、完整 prompt、完整上游响应不得进入用户响应、日志或轨迹。
- 降级必须返回非空中文结果，不能因为重构把失败变成空白或 500。
- 数据库迁移 additive-only；破坏性变更单独审批。
- 历史运行、历史轨迹、旧前端客户端在迁移期可读。
- 每阶段先有验收测试，再写实现；不能删测试换绿。
- 不在升级分支顺手加业务功能；不在模型配置功能里改普通问答/RAG。

## 6. 已知未完成/待确认

- `SPEC-01` 的生产模型网关域名白名单。
- 主密钥托管位置与轮换窗口。
- 是否允许访问内网模型地址；若允许，由谁维护白名单。
- `SPEC-02A` 的 final author 预留比例默认值、90 天滞留阈值、Token 有效期。
- `SPEC-02B` 的存量数据库实际最高迁移版本、5 个 Controller 是否全做。
- `SPEC-04` 的目标 Boot 3.5 patch 版本与升级窗口。
- `SPEC-05` 的并行上限、SSE 是否需要作者逐字流。
- `SPEC-06` 的旧 DTO/旧客户端兼容周期。

## 7. 第一个开发任务

从 `SPEC-00` 开始，任务 `T0-1`：

1. 记录 `git status`、HEAD、Java/Maven/Node/npm 版本；
2. 确认真实测试基线；
3. 复核凭据和 P0 项；
4. 打 `pre-agent-model-config` 标签；
5. 生成基线报告。

**不要先写模型配置代码。** 阶段 0 未验收，阶段 1 不开工。

## 8. 交接文件范围说明

`transcript.md/json` 由本地会话记录生成，只包含：

- 用户的真实输入；
- WorkBuddy 的可见回复；
- 时间线。

已剔除：

- 系统提示与系统上下文包装；
- 内部推理；
- 工具参数和工具输出原文；
- 应用隐藏状态；
- 常见 API Key/JWT/password 形式（已做替换扫描）。

因此它不是完整运行时二进制导出，而是可安全阅读和检索的对话存档。需要审计底层执行时，应在原 WorkBuddy 环境另行导出，不要从本文件推断被剔除的内容。

## 9. CodeBuddy 首次启动提示词

```text
请先读取项目根目录 CODEBUDDY.md，并依次阅读：
1. docs/handoff/2026-11-24-workbuddy-to-codebuddy/handoff.md
2. docs/项目重构计划书.md
3. docs/refactor-specs/README.md
4. docs/refactor-specs/00-阶段0-基线冻结与安全止血.md

先不要修改代码。请完成：
- 用 20 行以内总结目标、已确认决策和下一阶段；
- 检查 git status，确认是否有业务代码改动；
- 列出 SPEC-00 准备执行的任务和需要我确认的问题；
- 等我确认后，从 T0-1 开始。
```
