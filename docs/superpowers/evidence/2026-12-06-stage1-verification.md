# 阶段 1 验收报告（SPEC-01：四角色 Agent 模型管理）

| 项 | 内容 |
|---|---|
| 报告日期 | 2026-12-06 |
| 对应规格 | `docs/项目重构计划书.md` v1.5、`docs/refactor-specs/01-阶段1-Agent模型管理.md`（`SPEC-01` v1.2）、`docs/refactor-specs/README.md` v1.2 |
| 工作分支 | `feat/agent-model-config`（基线合并自 `main`，回滚锚点标签 `pre-agent-model-config` @ `9625af3`） |
| 评估基线提交 | `2e30a99`（含 `bb9d86e`、`06f3087`、`8bb0a0e` 及 Gate 2 安全加固回归与 T1-10 收尾实证） |
| 总开关默认值 | `AI_AGENT_MODEL_CONFIG_ENABLED=false`（`ai.agent.model.config-enabled: false`） |
| 阶段 1 结论 | **离线全量自动化测试、前端构建、Spring AI 依赖树检查、MySQL 8.0.46 隔离迁移/回滚演练与四角色集成展示全部通过；真实外网 DashScope 实跑因环境账号欠费（HTTP 400 Arrearage）受阻，已如实记录，已就绪进入 T1-10 收尾与主干合并门禁。** |

---

## 1. 结论摘要

- **全量回归绿**：
  - 后端：`mvn -B test`（按 `docs/refactor-specs/README.md §七` 本机采用未跟踪本地仓库 settings 覆盖，仓库内不写参数）通过：**Tests run: 1252, Failures: 0, Errors: 0, Skipped: 11**（较阶段 0 基线 `1188` 新增 `64` 个自动化测试），耗时 `43.980s`，退出码 `0`。
  - 后端依赖守卫：`mvn -B dependency:tree -Dincludes=org.springframework.ai` 退出码 `0`，确认仅引入核心库 `org.springframework.ai:spring-ai-openai:1.1.0`，不存在 `spring-ai-starter-model-openai` 或 `spring-ai-autoconfigure-model-openai`。
  - 前端测试：`npm run test`（Vitest）退出码 `0`，**58 files / 770 tests passed**（较阶段 0 基线 `55 files / 746 tests` 新增 `3 files / 24 tests`），耗时 `37.38s`。
  - 前端构建：`npm run build`（Vite）退出码 `0`，构建耗时 `15.76s`，产出 `AgentModelSettings` 独立 chunk；存在既有 >500kB chunk 体积提示，无错误。
- **MySQL 8.0.46 迁移与回滚演练通过**：
  - 在隔离临时库 `ydt_stage1_drill_tmp` 完成 `V20261124__agent_model_config.sql` 正向建表/加列与 `R20261124__agent_model_config.sql` 回滚清表/删列演练，退出码均为 `0`，演练后已清理临时库。
  - 在本地开发库 `jiakao_yidiantong` 经 `INFORMATION_SCHEMA` 前置检查确认缺失后幂等执行 `V20261124__agent_model_config.sql`（退出码 `0`）；既有 `200` 条 `biz_ai_agent_run` 历史行均可读且新增列保持 `NULL`。
- **四角色动态模型覆盖、普通问答隔离与脱敏展示通过（确定性集成环境）**：
  - `AgentModelShowcaseIntegrationTest` 在完整 `YdtApplication` Spring Boot 上下文 + JDK `HttpServer` OpenAI 兼容桩 + 内存 Mapper 桩下实跑通过：覆盖 `GLOBAL` + `COACH`（独立网关/模型/密钥）+ `ADMIN`（仅覆盖模型名并继承 `GLOBAL` 网关/密钥）+ `STUDENT`/`SCHOOL`（继承 `GLOBAL`）四角色执行与 `KNOWLEDGE_SEARCH` / `COACH_FACTS` / `SCHOOL_COACH_LOAD` / `ADMIN_AI_GOVERNANCE` 工具调用往返、`/ai/chat` 普通问答与 RAG 隔离、`config-enabled=false` 零 DB 读取回退 `ENV`、以及响应/运行记录/轨迹/捕获日志零明文密钥校验。
- **真实外网 DashScope 实跑状态（诚实边界）**：
  - 探活本地环境文件注入 `DASHSCOPE_API_KEY` 后执行 `RealDashScopeGraphAcceptanceTest`（`RUN_REAL_DASHSCOPE_TESTS=true`），外网 HTTPS 可达但 DashScope 返回 `HTTP 400`（`code=Arrearage`，账户欠费），`5` 项中 `1` 项因真实模型调用受阻失败（退出码 `1`）。因此**真实外部 LLM 端到端链路在本机当前账务状态下不可用**；双协议工具调用契约已由 JDK `HttpServer` 真实 `OpenAiChatModel` / `DashScopeChatModel` 集成测试（`AgentChatModelFactoryTest`、`AgentConnectionProbeTest`、`AgentModelShowcaseIntegrationTest`）完整覆盖。
- **零敏感信息扫描通过**：全仓追踪与未跟踪文本扫描确认无任何真实 API Key、数据库口令、JWT 或私钥泄漏（`SECRET_SCAN_HITS=0`）。

---

## 2. 执行环境与本地 Maven 约定

| 项 | 值 |
|---|---|
| 操作系统 | Windows 11（PowerShell） |
| JDK | OpenJDK 17.0.18 LTS |
| Maven | 3.9.15（按 `docs/refactor-specs/README.md §七` 使用本机未跟踪 settings 指向 `D:/maven/mavenrepos`，SPEC 字面命令为 `mvn -B test`） |
| Node / npm | v24.15.0 / 12.0.2 |
| MySQL | 8.0.46（本地 `127.0.0.1:3306` 可达，通过未跟踪本地环境文件校验连接，日志不输出口令） |

---

## 3. 测试、依赖与构建矩阵

| 项 | 规格命令（注记） | 退出码 | 结果 |
|---|---|---|---|
| 后端全量回归 | `mvn -B test`（`springboot/`，本地按 `README.md §七`） | 0 | **Tests run: 1252, Failures: 0, Errors: 0, Skipped: 11**（43.980s） |
| 阶段 1 黑盒集成展示 | `mvn -B test -Dtest=AgentModelShowcaseIntegrationTest`（`springboot/`） | 0 | **Tests run: 2, Failures: 0, Errors: 0, Skipped: 0**（含启动期与四角色全链路） |
| Spring AI 依赖树检查 | `mvn -B dependency:tree -Dincludes=org.springframework.ai`（`springboot/`） | 0 | 仅含 `spring-ai-openai:1.1.0`，无 `spring-ai-starter-model-openai` 与 `spring-ai-autoconfigure-model-openai` |
| 前端单元测试 | `npm run test`（`vue/`，Vitest） | 0 | **58 files / 770 tests passed**（37.38s） |
| 前端生产构建 | `npm run build`（`vue/`，Vite） | 0 | **构建成功**（15.76s，生成 `AgentModelSettings` 产物） |
| 真实外网 DashScope 探活 | `RUN_REAL_DASHSCOPE_TESTS=true` 执行 `RealDashScopeGraphAcceptanceTest` | 1 | 4 passed / 1 failed；上游返回 `HTTP 400 Arrearage`（账户欠费，非代码故障） |

### 3.1 后端默认套件跳过项（11 个，与基线一致）

| 测试类 | 跳过数 | 原因 |
|---|---|---|
| `NoLegacyOrchestrationOnDegradeTest` | 1 | JVM 未加 `--add-opens java.base/java.lang`，与阶段 0 基线一致 |
| `RealDashScopeGraphAcceptanceTest` | 5 | 默认离线门控（需 `RUN_REAL_DASHSCOPE_TESTS=true` 且有效 `DASHSCOPE_API_KEY`） |
| `RoleAgentFactMapperMySqlIntegrationTest` | 5 | 显式只读 MySQL 集成测试环境变量未开启 |

---

## 4. `SPEC-01` 验收标准矩阵（`AC-01-01`–`AC-01-12`）

> 说明：`SPEC-01 §20` 共定义 `AC-01-01` 至 `AC-01-12` 十二条验收标准；下表逐条给出自动化测试类、前端测试或数据库实测证据。

| AC ID | 验收标准（`SPEC-01 §20`） | 关键覆盖类 / 实测证据 | 用例数 / 结果 | 状态 |
|---|---|---|---|---|
| `AC-01-01` | 非 ADMIN 无法访问查看/保存/测试/历史接口 | `AgentModelConfigControllerTest`（真实 `SecurityConfig` + `@EnableMethodSecurity` 过滤链拦截未登录 401、STUDENT/COACH/SCHOOL 403 `无权限访问`）；`agentModelRoute.test.js`（6）+ `MainLayout.test.js`（15）验证仅 `ADMIN` 路由/菜单可见 | 后端 4/4 + 前端 21/21 通过 | **通过** |
| `AC-01-02` | 全局 + 四角色配置都能生效，字段级继承正确 | `AgentModelResolverTest`（8）、`AgentModelConfigServiceTest`（6）、`AgentModelShowcaseIntegrationTest`（2：验证 `GLOBAL` + `COACH` 全覆盖 + `ADMIN` 仅覆盖模型名继承 `GLOBAL` URL/Key + `STUDENT`/`SCHOOL` 继承 `GLOBAL`）、`agentModelForm.spec.js`（8） | 后端 16/16 + 前端 8/8 通过 | **通过** |
| `AC-01-03` | 角色改 URL 不重录 Key 被拒绝；全局换 URL 不会把旧 Key 发新地址 | `AgentModelConfigValidatorTest`（6）、`AgentModelConfigValidatorEdgeCaseTest`（3：IPv6 嵌入地址 SSRF、`%63ompatible-mode` 编码绕过与多斜杠根路径归一化）、`AgentModelResolverTest`（8：跨 Origin 拒绝）、`AgentModelConfigServiceTest`（6：`KEEP` 改 Origin 拒绝 + `testConnection` 先验 Origin）、`AgentChatModelFactoryTest`（5：工厂层复核 Origin 一致性）、`AgentModelSettings.spec.js`（6）+ `agentModelForm.spec.js`（8） | 后端 28/28 + 前端 14/14 通过 | **通过** |
| `AC-01-04` | Key 以密文存储；页面、日志、轨迹、错误响应均无明文 | `AgentModelConfigCryptoTest`（5：AES-256-GCM + AAD + HMAC 指纹）、`AgentModelConfigSchemaContractTest`（5：`toString` 脱敏）、`AgentModelConfigControllerTest`（4）、`AgentRunHistoryModelFieldsTest`（3：非 ADMIN 不返回 `modelAudit`）、`AgentModelShowcaseIntegrationTest`（2：`CapturedOutput` 日志/响应/运行行/轨迹全扫描）、`AgentModelSettings.spec.js`（6：保存后清空明文输入） | 后端 19/19 + 前端 6/6 通过 | **通过** |
| `AC-01-05` | 保存后新任务用新配置；排队/运行中任务保持旧修订 | `AgentGraphAsyncExecutorModelPinningTest`（3：队列中任务固定提交时快照与修订，后续保存新修订不影响已入队任务）、`AgentGraphExecutionServiceModelPinningTest`（5：提交解析一次、解析失败不建孤儿 `RUNNING`）、`AgentRunHistoryModelFieldsTest`（3） | 11/11 通过 | **通过** |
| `AC-01-06` | 同一 run 的专家、作者、格式化、重试使用同一模型 | `AgentGraphExecutionServiceModelPinningTest`（5：路由/专家/作者/门禁重试/兼容格式化全链路同一 `TracedChatModel` 与模型选项，两角色并发零串扰）、`AgentModelShowcaseIntegrationTest`（2） | 7/7 通过 | **通过** |
| `AC-01-07` | 两种协议至少各有一次真实/模拟工具调用成功证据 | `AgentChatModelFactoryTest`（5：JDK `HttpServer` + `OpenAiChatModel` + `AgentGraphBuilder`/`ReactAgent` 工具调用往返；`DashScopeChatModel` 构建与选项校验）、`AgentConnectionProbeTest`（5：`OPENAI_COMPATIBLE` 与 `DASHSCOPE_NATIVE` 均完成 `ping_probe` 工具往返及 401/429/超时/重定向/不支持工具分类）、`TracedChatModelTest`（6）、`AgentModelAutoConfigurationGuardTest`（1）、`AgentModelShowcaseIntegrationTest`（2）。注：真实外网 DashScope 实跑因账户 `HTTP 400 Arrearage` 受阻，本项由模拟容器内真实协议客户端证据满足 | 19/19 通过（模拟）；真实外网受阻 | **通过（模拟实跑）** |
| `AC-01-08` | 普通问答、RAG、Embedding 行为不变 | `AgentModelShowcaseIntegrationTest`（2：`/ai/chat` 经 `OpenAiChatService` 走独立 `dashscope.chat.*` 端点与 `qwen-public-fixed` 且正常召回 RAG 来源，完全不受 `sys_agent_model_config` 覆盖影响）+ 原有 `OpenAiChatServiceRoleAgentTest`（5）、`OpenAiChatServiceSpringConstructionTest`（1）、`OpenAiChatServiceStreamingTest`（15） | 23/23 通过 | **通过** |
| `AC-01-09` | 修订冲突返回信封 code 409（HTTP 200），不覆盖他人修改 | `AgentModelConfigServiceTest`（6：乐观锁冲突抛 409 `配置已被其他管理员修改，请刷新`）、`AgentModelConfigControllerTest`（4：HTTP 200 + `$.code=409`）、`AgentModelSettings.spec.js`（6：409 提示且不覆盖草稿） | 后端 10/10 + 前端 6/6 通过 | **通过** |
| `AC-01-10` | 总开关关闭后四角色回退行为与改造前一致 | `AgentModelAutoConfigurationGuardTest`（1：`config-enabled=false` 无 OpenAI Key 正常启动并保留 `dashScopeChatModel`）、`AgentGraphExecutionServiceModelPinningTest`（5：`configEnabled=false` 零 DB 访问回退 `ENV`）、`AgentModelShowcaseIntegrationTest`（2：开关关闭时不读 `sys_agent_model_config` 且管理端可预保存修订） | 8/8 通过 | **通过** |
| `AC-01-11` | 迁移和回滚在 MySQL 8 成功；历史行可读 | `AgentModelConfigSchemaContractTest`（5）、`AiHistorySchemaContractTest`（6）、`AgentRunHistoryModelFieldsTest`（3）；**MySQL 8.0.46 实测**：临时库 `ydt_stage1_drill_tmp` 正向+回滚演练均退出码 `0`；开发库 `jiakao_yidiantong` 幂等迁移后 `200` 条历史 `biz_ai_agent_run` 行均保持可读 | 14/14 自动化 + MySQL 8.0.46 实测通过 | **通过** |
| `AC-01-12` | 主密钥轮换 dry-run 成功 | `AgentModelKeyRotationTest`（1：`keyVersion=1` 加密 → 切 `keyVersion=2` + `legacyMasterKeys` → `KEEP` 重加密至 v2 → `AgentModelClientCache` 按 `keyVersion` 失效 → 移除 v1 旧密钥 → 四角色解析与新客户端重建成功） | 1/1 通过 | **通过** |

---

## 5. MySQL 8.0.46 迁移与回滚演练记录

### 5.1 隔离临时库正/反向演练（`ydt_stage1_drill_tmp`）

| 步骤 | 操作 | 退出码 | 核对结果 |
|---|---|---|---|
| 1 | 创建临时库 `ydt_stage1_drill_tmp` 并建立最小 `biz_ai_agent_run` 桩表（`id`, `graph_id`, `status`） | 0 | 桩表就绪 |
| 2 | 执行 `database/migrations/V20261124__agent_model_config.sql` | 0 | `INFORMATION_SCHEMA.TABLES` 确认 `sys_agent_model_config=1`；`INFORMATION_SCHEMA.COLUMNS` 确认 `biz_ai_agent_run` 新增 `6` 列（无任何密钥列） |
| 3 | 执行 `database/migrations/R20261124__agent_model_config.sql` | 0 | `sys_agent_model_config=0`、`model_*` 新增列数=`0`；既有列 `id,graph_id,status` 完好 |
| 4 | 执行 `DROP DATABASE IF EXISTS ydt_stage1_drill_tmp` | 0 | 临时库残留数=`0` |

### 5.2 开发库幂等正向迁移（`jiakao_yidiantong`）

| 检查项 | 迁移前 | 迁移后 |
|---|---|---|
| `sys_agent_model_config` 表存在数 | `0` | `1`（退出码 `0`） |
| `biz_ai_agent_run` 新增 6 列存在数 | `0` | `6`（`model_scope_code`, `model_global_revision`, `model_role_revision`, `model_name`, `model_base_url`, `model_config_source`） |
| `biz_ai_agent_run` 历史行总数与新列 `NULL` 兼容性 | `200` | `200`（全部历史行 `model_scope_code IS NULL AND model_name IS NULL`，读取无异常） |

> 注：`R20261124__agent_model_config.sql` 仅在隔离临时库演练，**未在**开发库 `jiakao_yidiantong` 执行。

---

## 6. 零密钥泄漏与安全校验记录

- **代码与配置扫描**：对当前工作区全部已追踪与新增文本文件执行密钥特征扫描（`sk-*` 长串、私钥头、`AI_AGENT_CONFIG_MASTER_KEY` / `DASHSCOPE_API_KEY` / `SPRING_DATASOURCE_PASSWORD` 明文赋值），命中数 `SECRET_SCAN_HITS=0`。
- **运行时与接口脱敏**：
  - `AgentModelShowcaseIntegrationTest` 通过 Spring Boot `OutputCaptureExtension` 捕获全过程日志，确认测试过程中使用的全部模拟密钥均未出现在 HTTP 响应、持久化运行行、轨迹 JSON 及控制台日志中。
  - `AgentModelConfigServiceTest`、`AgentModelConfigControllerTest` 与 `AgentModelSettings.spec.js` 验证非 `ADMIN` 返回 `code=403`（`无权限访问`），`ADMIN` 响应不含密文/nonce/指纹/BoundOrigin，且前端保存成功后立即清空组件内存中的密钥输入。

---

## 7. 交付与变更测试文件清单（本阶段验证新增）

- 新增集成展示测试：`springboot/src/test/java/com/jiakao/ydt/agent/modelconfig/AgentModelShowcaseIntegrationTest.java`
- 新增 Gate 2 SSRF 与 URL 归一化边界回归测试：`springboot/src/test/java/com/jiakao/ydt/agent/modelconfig/AgentModelConfigValidatorEdgeCaseTest.java`
- 主密钥轮换与应急回滚运维手册：`docs/ops/agent-model-key-rotation-runbook.md`
- 阶段 1 验收报告：`docs/superpowers/evidence/2026-12-06-stage1-verification.md`

---

## 8. T1-10 开关灰度、密钥轮换干跑与 Gate 2 安全复检

### 8.1 Gate 2 审查与挑战者复检修复验证

针对 Gate 2 安全审查与对抗挑战发现的三类校验边界漏洞，已在 `2e30a99` 修复 `AgentModelConfigValidator`，并由独立边界回归测试 `AgentModelConfigValidatorEdgeCaseTest`（**3/3 通过**，耗时 `0.002s`）在最终代码上固化验证：

1. **IPv6 嵌入 IPv4 地址 SSRF 绕过**：补全对 IPv4 兼容 IPv6（`::/96`）、NAT64（`64:ff9b::/96` 与 `64:ff9b:1::/48`）、6to4（`2002::/16`）与 Teredo（`2001:0000::/32`，按 `0xFF` 异或解包）中内嵌私有/回环/元数据 IPv4 地址（如 `[::127.0.0.1]`、`[::169.254.169.254]`、`[64:ff9b::169.254.169.254]`、`[2002:7f00:0001::]`）的递归阻断，同时延续 `::ffff:0:0/96` 拦截。
2. **`DASHSCOPE_NATIVE` 百分号编码路径绕过**：`validateProviderAndUrlConsistency` 改用 `uri.normalize().getPath()` 校验路径语义，阻断 `https://dashscope.aliyuncs.com/%63ompatible-mode/v1` 绕过协议一致性检查。
3. **根路径多斜杠归一化**：`validateAndNormalizeBaseUrl` 在根路径仅含连续斜杠（如 `HTTPS://API.DeepSeek.com:443///`）时准确剥离多余尾部斜杠并归一化为 `https://api.deepseek.com`。

### 8.2 开关灰度（`AI_AGENT_MODEL_CONFIG_ENABLED=false`）与主密钥轮换干跑最终实测

在 `2e30a99` 最终代码基线上重新执行全量回归，开关灰度与主密钥轮换关键自动化门禁全部通过（0 失败 / 0 错误）：

- **开关灰度回退（`AC-01-10`）**：
  - `AgentGraphExecutionServiceModelPinningTest`（**5/5 通过**，`0.812s`）与 `AgentModelShowcaseIntegrationTest`（**2/2 通过**，`2.632s`）实测确认：当 `AI_AGENT_MODEL_CONFIG_ENABLED=false`（`ai.agent.model.config-enabled=false`）时，四角色执行路径零读取 `sys_agent_model_config`，直接回退 `ENV`（`ai.agent.model.*` / `dashscope.chat.*`）配置并记录 `modelConfigSource=ENV`；同时管理员仍可在管理页预保存配置修订，开启开关后生效。
  - `AgentGraphAsyncExecutorModelPinningTest`（**3/3 通过**，`1.192s`）与 `AgentGraphExecutionServiceModelPinningTest` 确认提交级快照固定与同一 run 内跨阶段同模型不变量。
- **主密钥轮换干跑与运维手册（`AC-01-12`）**：
  - 运维手册 `docs/ops/agent-model-key-rotation-runbook.md`（于 `8bb0a0e` 交付）固化了 `v1 -> v2`（`AI_AGENT_CONFIG_LEGACY_MASTER_KEYS` 过渡期、`KEEP` 逐作用域重加密、验证后移除旧密钥及应急回滚）标准流程。
  - `AgentModelKeyRotationTest`（**1/1 通过**，`0.025s`）在最终代码上实测通过：`keyVersion=1` 加密 `GLOBAL` 与 `COACH` → 切换至 `keyVersion=2` + `legacyMasterKeys[1]` 过渡期兼容读取 → `KEEP` 动作重加密至 `keyVersion=2` 并触发 `AgentModelClientCache` 按 `keyVersion` 驱逐旧客户端 → 移除 `v1` 旧密钥后 `STUDENT`/`COACH`/`SCHOOL`/`ADMIN` 四角色解析与客户端重建正常，且对已下线 `v1` 历史修订的 `resolvePinned` 受控拒绝。

### 8.3 修复后全量回归与构建实测汇总

| 检查项 | 规格命令（注记） | 退出码 | 实测结果 |
|---|---|---|---|
| Spring AI 依赖树检查 | `mvn -B dependency:tree -Dincludes=org.springframework.ai`（`springboot/`，本地按 `README.md §七`） | 0 | 仅引入 `org.springframework.ai:spring-ai-openai:1.1.0`（及传递 `spring-ai-model`/`spring-ai-retry`），无 starter/autoconfigure（`5.076s`） |
| 后端全量回归 | `mvn -B test`（`springboot/`，本地按 `README.md §七`） | 0 | **Tests run: 1252, Failures: 0, Errors: 0, Skipped: 11**（`43.980s`；含 `AgentModelConfigValidatorEdgeCaseTest` 3/3、`AgentModelConfigValidatorTest` 6/6、`AgentModelKeyRotationTest` 1/1、`AgentModelShowcaseIntegrationTest` 2/2、`AgentGraphExecutionServiceModelPinningTest` 5/5、`AgentGraphAsyncExecutorModelPinningTest` 3/3） |
| 前端全量单测 | `npm run test`（`vue/`，Vitest） | 0 | **58 files / 770 tests passed**（`37.38s`） |
| 前端生产构建 | `npm run build`（`vue/`，Vite） | 0 | **built in 15.76s**（`AgentModelSettings` chunk 正常产出，0 错误） |
