# 驾考一点通项目规则与交接入口

## 先读

开始任何工作前，依次阅读：

1. `docs/项目重构计划书.md`（v1.6）
2. `docs/refactor-specs/README.md`（v2.0）
3. 已完成阶段验收证据：`docs/superpowers/evidence/2026-12-06-stage1-verification.md`、`docs/superpowers/evidence/2026-12-07-stage2b-verification.md`、`docs/superpowers/evidence/2026-12-07-stage2a-verification.md`
4. 当前待推进阶段对应的 `docs/refactor-specs/xx-*.md`（下一阶段为 `04-阶段3-观测与黄金评测.md` v2.0；随后依次为 `05-阶段4-Agent极速编排与角色通俗化视图.md`、`06-阶段5-依赖升级POC.md`、`07-阶段6-契约统一与结构收敛.md`）

总计划负责路线和边界；SPEC 负责需求 ID、接口、数据、测试与验收。不要只读总计划就开始编码。

## 当前状态（2026-12-07 更新）

- **已完成阶段**：
  - **阶段 0（基线冻结与安全止血）**：已完成并经负责人签字验收（[2026-11-24-refactor-baseline.md](docs/superpowers/evidence/2026-11-24-refactor-baseline.md)）。回滚标签 `pre-agent-model-config`（`9625af3`）。
  - **阶段 1（SPEC-01：四角色 Agent 动态模型管理）**：已完成 `T1-1`–`T1-10`，以 `--no-ff` 合并至 `main`（`32bc29e`），打标签 `post-agent-model-config` 并推送 `origin`。验收证据见 `docs/superpowers/evidence/2026-12-06-stage1-verification.md`。
  - **阶段 2B（SPEC-02B：应用架构与运维清债）**：已完成 `T2B-1`–`T2B-12`，以 `--no-ff` 合并至 `main`（`e12625c`），打标签 `post-stage-2b` 并推送 `origin`。验收证据见 `docs/superpowers/evidence/2026-12-07-stage2b-verification.md`（Flyway 9.22.3 纯结构基线 + 零漂移、5 写路径 CommandService、Actuator 健康检查、`RAG_UNAVAILABLE`、Jackson 统一日期格式、ADR-0001~0003 与运维脚本）。
  - **阶段 2A（SPEC-02A：Agent 正确性、结果页与安全加固）**：已完成 `T2A-1`–`T2A-11`，以 `--no-ff` 合并至 `main`（`5e75a91`），打标签 `post-stage-2a` 并推送 `origin`。验收证据见 `docs/superpowers/evidence/2026-12-07-stage2a-verification.md`：
    - 后端回归：**1310 tests**（0F/0E/14 外部环境跳过）+ MySQL 8.0.46 实库 Flyway 12 版本全链 **9/9** 通过（零模式漂移，本地开发库已同步 `V20261207`）+ `mvn package` 成功；
    - 前端回归：**59 files / 794 tests** 与 `npm run build` 全绿（含结果页 U1–U5 改造与全量中文标签映射）。
- **文档版本**：`docs/项目重构计划书.md` **v1.6**、`docs/refactor-specs/README.md` **v2.0**、`SPEC-03`~`SPEC-06` 均为 **v2.0**（已落实 2026-12-07 阶段 2 复盘重规划：阶段 3 增管理员纯 SVG/CSS 可视化诊断与非管理员隐藏技术块，阶段 4 前置 L2 极速编排与角色通俗化看板，阶段 5 顺延依赖升级 POC，阶段 6 收敛双层视图契约）。
- **本机 Maven 约定**：在 `springboot/` 下执行需加 `-s ../.tools/maven-settings.xml`（详见 `docs/refactor-specs/README.md` §七，不得写入 SPEC/脚本/CI）。
- **下一阶段**：进入 **阶段 3（`SPEC-03` v2.0：观测、黄金评测集与管理员诊断可视化）**。

## 阶段 1 已交付能力（不可破坏）

管理员可在 `/app/agent-model-settings` 配置 `STUDENT`、`COACH`、`SCHOOL`、`ADMIN` 四个角色 Agent 的模型：

- 支持自定义 `baseUrl`、`apiKey`、`modelName`；
- 全局默认 + 单角色字段级覆盖；
- 配置仅对新提交任务生效，运行中/排队任务通过 `Prepared` 锁定提交时快照与修订；
- 不影响首页普通问答、RAG、Embedding；
- API Key 永不回显，使用 AES-256-GCM + AAD 加密，支持 `key_version` 轮换；
- API Key 绑定 URL Origin，更换地址必须重新录入 Key，拦截私网/回环/元数据/IPv6 内嵌 IPv4 SSRF；
- 同时适配 `DASHSCOPE_NATIVE` 与 `OPENAI_COMPATIBLE`（如 DeepSeek），通过独立短超时客户端执行对话 + 工具调用预检；
- 总开关 `AI_AGENT_MODEL_CONFIG_ENABLED` 默认 `false`，关闭即回退环境变量 `ai.agent.model.*`。

## 不可破坏的约束

- 四角色数据范围只能由服务端登录身份确定，客户端不能传人员/组织范围。
- API Key、JWT、SQL、完整 prompt、完整上游响应不得进入响应、日志或轨迹；`.env` / `.env.local.ps1` 内容严禁泄露。
- 降级必须返回非空中文结果，不能把失败变成空白或 500。
- 数据库迁移 additive-only；破坏性变更必须单列审批。
- 历史运行、历史轨迹、旧前端客户端在迁移期保持可读。
- 先有验收测试再写实现；不能删测试换绿。
- 不换 Spring AI Alibaba 底座，不拆微服务，不引入 Dify。
- Nacos 不是前置依赖；模型配置走数据库，Nacos 最多作为后续可选 Prompt 源。

## 工作方式与 Git 协作要求

1. **分支隔离**：每次开发或文档修订都必须从最新 `main` 切出新分支，测试验收全部通过后再 `--no-ff` 合并回 `main`，不在主干直接持续改代码。
2. **中文提交**：所有 Git 提交信息必须使用中文，清晰说明本次提交做了什么。
3. **定期推送远端**：每个大类/里程碑测试通过后及时推送到远程仓库 `origin`（`https://github.com/Lihg0831/DrivingPlatePilot-LiHG.git`）。
4. **TDD 与证据**：先读对应 SPEC，先写失败测试（RED）再写最小实现（GREEN）；每个改动对应 FR ID、每个验收对应 AC ID；跑真实测试并记录退出码，不把“已修改”说成“已验证”。
5. **并行分支协调**：阶段 2A 与 2B 若并行推进，按 `docs/refactor-specs/README.md` §2.6 执行（2B 的配置/compose/构建改动先合并，2A 仅追加自身键）。
6. **数据库变更**：同时提供正向与回滚脚本，并在真实 MySQL 8 隔离临时库演练。
7. **阶段收尾强制更新交接入口**：每个阶段全部验收通过后，必须在 `docs/superpowers/evidence/` 落盘该阶段验收证据文档，并同步刷新 `AGENTS.md` 与 `CODEBUDDY.md`（当前状态、已完成证据链接、回滚标签、下一阶段启动要求），随 `--no-ff` 合并进 `main` 并推送 `origin`，保证新会话开场自动无损衔接。

## 下一阶段启动要求（阶段 3）

新会话接手阶段 3 时，请：

1. 确认当前处于最新 `main`（含标签 `post-stage-2b` 与 `post-stage-2a`）且工作区干净；
2. 阅读 `docs/refactor-specs/04-阶段3-观测与黄金评测.md`（v2.0），重点关注新增的 `FR-03-08`（管理员纯 SVG/CSS 可视化诊断台）与 `FR-03-09`（学员/教练/驾校彻底隐藏图编排与图轨迹），以及 448m 资源基线与黄金评测集；
3. 从最新 `main` 切出 `chore/agent-observability-eval` 分支开工，测试验收全部通过后落盘验收证据、刷新 `AGENTS.md`/`CODEBUDDY.md`、`--no-ff` 合并回 `main` 并推送 `origin`。
