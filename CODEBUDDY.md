# 驾考一点通项目规则与交接入口

## 先读

开始任何工作前，依次阅读：

1. `docs/handoff/2026-11-24-workbuddy-to-codebuddy/handoff.md`
2. `docs/项目重构计划书.md`
3. `docs/refactor-specs/README.md`
4. 当前阶段对应的 `docs/refactor-specs/xx-*.md`

总计划负责路线和边界；SPEC 负责需求 ID、接口、数据、测试与验收。不要只读总计划就开始编码。

## 当前状态

- 当前阶段：阶段 0 已执行并合并到 `main`，但**未完全验收**；业务代码尚未重构。
- 文档版本：`docs/项目重构计划书.md` v1.4、`docs/refactor-specs/` v1.2；审阅记录见 `docs/refactor-specs/README.md` §五（文档审阅）与 §六（可行性复审）。
- 可行性复审（2026-11-25）改了两处会按原文执行失败的设计：阶段 2B 的空库迁移改为“纯结构基线 + 增量链 + 独立数据导入”；阶段 1 只引 `spring-ai-openai` 核心库、禁引 starter。以规格当前文本为准。
- 本机执行 Maven 需加 `-s ../.tools/maven-settings.xml`（在 `springboot/` 下），详见 `docs/refactor-specs/README.md` §七。
- 基线报告：`docs/superpowers/evidence/2026-11-24-refactor-baseline.md`；凭据扫描：`2026-11-24-credential-scan.md`。
- 已执行：T0-1/T0-2/T0-4/T0-5/T0-7；后端 1188 tests（0F/0E/11 skipped）、前端 746 tests、前端构建均通过。
- 未完成（阻塞）：T0-3 四角色冒烟（无数据库口令/模型 Key）、T0-6 数据库备份与恢复演练（无 MySQL 口令）。
- 代码基线 `c85dd57`，回滚标签 `pre-agent-model-config`（阶段 0 合并提交）。
- 下一阶段：补齐 T0-3/T0-4/T0-6 并取得负责人签字；**阶段 0 未验收，不开始阶段 1**。
- 当前不允许提前开始 SPEC-01 模型配置开发。

## 已确认需求

正式重构前，管理员需要能配置 STUDENT、COACH、SCHOOL、ADMIN 四个角色 Agent 的模型：

- 支持自定义 `baseUrl`、`apiKey`、`modelName`；
- 全局默认 + 单角色字段级覆盖；
- 配置仅对新提交任务生效，运行中/排队任务锁定提交时修订；
- 不影响首页普通问答、RAG、Embedding；
- API Key 永不回显，使用 AES-256-GCM 加密；
- API Key 绑定 URL Origin，更换地址必须重新录入 Key；
- 首版同时适配 `DASHSCOPE_NATIVE` 与 `OPENAI_COMPATIBLE`，但必须通过工具调用预检。

## 不可破坏的约束

- 四角色数据范围只能由服务端登录身份确定，客户端不能传人员/组织范围。
- API Key、JWT、SQL、完整 prompt、完整上游响应不得进入响应、日志或轨迹。
- 降级必须返回非空中文结果，不能把失败变成空白或 500。
- 数据库迁移 additive-only；破坏性变更必须单列审批。
- 历史运行、历史轨迹、旧前端客户端在迁移期保持可读。
- 先有验收测试再写实现；不能删测试换绿。
- 不换 Spring AI Alibaba 底座，不拆微服务，不引入 Dify。
- Nacos 不是前置依赖；模型配置走数据库，Nacos 最多作为后续可选 Prompt 源。

## 工作方式

1. 开始前读对应 SPEC，确认“待确认”项是否关闭。
2. 先检查真实代码、调用入口和工作区状态，不照抄历史报告行号。
3. 每个改动对应 FR ID；每个验收对应 AC ID。
4. 只做当前阶段，不顺手优化无关债务。
5. 代码完成后运行规格中指定的测试/命令，记录真实退出状态。
6. 数据库变更同时提供回滚方案，并在真实 MySQL 8 验证。
7. 完成后更新阶段证据，不把“已修改”说成“已验证”。

## 第一批任务

按 `docs/refactor-specs/00-阶段0-基线冻结与安全止血.md` 执行：

- T0-1 工作区与版本盘点；
- T0-2 测试/构建基线；
- T0-3 四角色与普通问答冒烟；
- T0-4 凭据扫描与轮换；
- T0-5 P0 复核；
- T0-6 标签、备份、恢复演练；
- T0-7 基线报告。

阶段 0 未验收，不开始阶段 1。

## 当前启动要求

阶段 0 已执行但未验收。接手时先不要改业务代码。请：

1. 先读基线报告 `docs/superpowers/evidence/2026-11-24-refactor-baseline.md` §9/§10，确认哪些 AC 未通过；
2. 检查 `git status`，确认未跟踪项仍只有 `.workbuddy/`、`docs/报告/…docx`、`docs/验收演示-全流程脚本.md`；
3. 补齐阻塞项：T0-3 冒烟（数据库口令 + 模型 Key）、T0-6 数据库备份/恢复、T0-4 轮换结论；
4. 取得负责人对基线报告的签字后，才允许开始阶段 1。
