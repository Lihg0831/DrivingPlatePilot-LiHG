# 自动化测试资产清单（用于「系统实现与测试」章节）

> 采集方式：对工作区 `C:\Users\ASUS\IdeaProjects\DrivingTest-main` 的静态清点（文件枚举、正则计数、逐文件读取）。所有数字均为实测；凡未实测或不存在的内容均显式标注。
> 采集时点：静态清点基于当前工作树；日志数字来自 `docs\superpowers\evidence\` 中的原始日志文件（逐字引用）。

---

## 0. 总览（一句话结论）

| 维度 | 规模 |
|---|---|
| 后端测试目录 | `springboot\src\test\java\com\jiakao\ydt\` |
| 后端测试源文件总数 | **128** 个 `.java`（其中 **123** 个含测试方法，**5** 个是纯 fixture/上下文辅助类） |
| 后端 `@Test` 注解总数 | **1139** |
| 后端 `@ParameterizedTest` | **9**（分布在 4 个类中） |
| 后端 `@RepeatedTest` | **0**（不存在） |
| 后端包/模块分组 | **26** 组（含根包） |
| 前端单元测试文件 | **54** 个 `*.test.js` |
| 前端 `it(` 用例 | **638**；`test(` = **0**；`describe(` = **71** |
| 前端 E2E | Playwright，`vue\e2e\` 下 **3** 个 `.spec.js` + 1 个 HTML harness，共 **7** 个 `test()` |
| 测试证据文件 | `evidence\` **28** 个；`reports\` **5** 个 |

---

## 1. 后端 JUnit / Mockito 测试

### 1.1 总量

```
TOTAL_JAVA_FILES_IN_TEST_DIR: 128
TOTAL_@Test: 1139
TOTAL_@ParameterizedTest: 9
TOTAL_@RepeatedTest: 0
```

**注意一个统计口径差异（不得混用）**：`@Test` 注解数 **1139** 是*源代码里的注解个数*；Maven Surefire 输出的 `Tests run` 是*实际执行的方法数*，两者会因为参数化测试展开（1 个 `@ParameterizedTest` 展开为多例）而不相等。证据文件里见过的最新 Surefire 全量数字是 **1164**（见 §3.3），另有文档正文声称 1098（见 §3.3 说明）。**这三个数字口径不同，报告中不要互相换算。**

### 1.2 按包/模块分组的类清单与验证内容

下方每组的 `@Test` 数为该组实测合计。

#### 组 1：根包 `com.jiakao.ydt`（3 文件 / 14 个 `@Test`）

| 类 | `@Test` | 验证内容 |
|---|---|---|
| `BizWrongBookMappingTest` | 4 | 错题本业务字段（`wrongTimes`/`lastWrongAt`/`lastWrongAnswer`/`correctAnswer`）到当前 SQL 列的映射一致性 |
| `ProductionLoggingConfigurationTest` | 2 | 生产日志默认不打开 MyBatis stdout；第三方 graph logger 挂载敏感数据闸门 |
| `RedisCacheBehaviorTest` | 8 | Redis 失效时核心请求回退到数据源；缓存读失败不抛错；缓存失败日志不含完整业务键；本地默认用进程内缓存故不依赖 Redis |

#### 组 2：`agent`（2 文件 / 20 个 `@Test`）

| 类 | `@Test` | 验证内容 |
|---|---|---|
| `DrivingAgentControllerTest` | 9 | 学员专属入口；SecurityContext 用户透传给 advice service；同步 URI 不变、降级仍返回 200；异步入口只对学员开放 |
| `DrivingAgentWorkflowTest` | 11 | 学员理论建议计划的稳定性与有界性；执行器在工具调用上限处停止并记录失败；不重规划意外运行时异常/未知工具请求 |

#### 组 3：`agent\executor`（1 文件 / 1 个 `@Test`）

| 类 | `@Test` | 验证内容 |
|---|---|---|
| `DrivingAgentExecutorSpringConstructionTest` | 1 | Spring 能按运行时属性构造执行器（构造契约/依赖注入正确性） |

#### 组 4：`agent\graph`（33 文件 / 373 个 `@Test` / 5 个 `@ParameterizedTest`）—— 最大模块

| 类 | `@Test` | `@Param` | 验证内容 |
|---|---|---|---|
| `AgentGraphExecutionServiceTest` | 49 | 0 | 图执行服务总入口：旧学员入口映射到学生图、窗口默认整年、角色入口映射全部 agent 类型；RAG 关闭时如实上报而非伪造证据 |
| `FinalAuthorTrustedDataVerifierTest` | 64 | 0 | 最终作者的受信数据校验：交付物长度与换行结构不变、内联标题归一为逐行小节、代码围栏内标题不被破坏、无事实行支撑的状态词被拒 |
| `SupervisorRoutingContractTest` | 32 | 0 | 主管路由契约：闭合集渲染进 system message、非法值重试两次后失败而不选固定专家、第三次合法值仍成功 |
| `NarrativeFormatterFieldVerificationTest` | 27 | 0 | 叙事格式化器：只接收声明的输入边界、只降级违反事实约束的那个字段、绑定到其他事实行数字的字段被降级 |
| `GuardrailTest` | 22 | 2 | 护栏静态提示模板的中文本地化；每种护栏分类在前端字典里有中文标签；未识别类型按构造也渲染中文 |
| `GraphToolCallbackFactoryTest` | 18 | 0 | 工具回调工厂的角色卡白名单门禁：拒绝不在白名单的工具、拒绝跨角色工具、拒绝 owner 与 scope 不一致、拒绝未知/写类/空白工具名 |
| `RoleCardConfigTest` | 19 | 3 | 生产 YAML 的图/角色卡/最终作者数量与结构；角色卡携带共享历史提示与最终作者覆盖要求；最终作者卡不指示缺口叙事 |
| `TrajectoryRecorderTest` | 18 | 0 | 轨迹记录：模型事件含哈希/用量/调用序号；provider 缺失用量标为估算且不混用；存储事件绝不含 JWT/SQL/手机号/口令/完整 prompt；system prompt 哈希稳定 |
| `ContextWindowBudgetTest` | 11 | 0 | 上下文窗口预算：保留最新 N 条历史、专家指令恒在窗口之后、超预算先丢最旧、极紧预算下所有专家输出键存活 |
| `AgentGraphTopologyTest` | 10 | 0 | 图拓扑：placeholder 只存在于测试注册表而生产只有四张图；placeholder 运行两个专家并输出轨迹骨架；生产图启动时对真实 Spring 工具 bean 校验 |
| `SyncLatencyBudgetTest` | 10 | 0 | 同步延迟预算：超时公式为 25s 与 60% 剩余预算取小；随剩余预算收缩；每次调用不耗尽整个同步截止时间 |
| `ExpertInstructionInjectionTest` | 8 | 0 | 专家指令注入：已知输出注入专家描述而非内部输出键、渲染为扁平字符串、模板携带 input/turn/knownOutputs 且不含 messages |
| `TrajectoryReplayTest` | 8 | 0 | 轨迹回放：可读日志恢复调用顺序与 FINISH；每行携带回放字段且单行；含换行的决策不破坏"一事件一行"；token/耗时取自脱敏事件 |
| `GraphToolAuthorizationTest` | 7 | 0 | 图工具授权：管理员可调数据质量/AI 治理；教练可调公共知识证据工具；学员调管理员事工具被拒且原工具零调用；学员事实工具全需学员 scope 且无写工具 |
| `LlmParticipationTest` | 7 | 0 | 模型真实参与：每个决策/专家/最终作者都产生模型事件；专家顺序来自模型而非固定步骤表；单专家 provider 失败降级为降级而非写入哨兵值 |
| `PlaceholderGraphAcceptanceTest` | 7 | 0 | placeholder 图验收：走完带工具的完整序列、工具步骤是真实注册的只读工具调用、兼容格式化器在 finalize 后运行、生产注册表绝不含 placeholder |
| `AsyncRunRecoveryTest` | 6 | 0 | 异步运行恢复：每次提交自建 running 记录、预留最坏排队等待、过期排队行被跳过而不烧预算、外层事务内提交仍先提交行再交接 |
| `FinalAuthorLockoutTest` | 6 | 0 | 最终作者锁定：锁定后最终输出不可替换、锁定作者在任何模型调用前被拒、闭合集不再含锁定作者、真实图上二次路由仍保持原输出 |
| `TrajectoryStructuredLoggerTest` | 5 | 0 | 结构化轨迹日志：真实模型生产者按文档格式立即输出一次、非 route/model 事件不输出、真实工具生产者保留既有前缀、requestId 来自记录器并以 "-" 兜底 |
| `AsyncExecutorCapacityTest` | 5 | 0 | 异步容量：准入 4 运行 + 8 排队后立即拒绝；创建后交接失败把运行标失败并释放容量；学员异步运行保留服务端知识主体；无服务端知识时诚实降级 |
| `StudentScopeTest` | 5 | 0 | 学员 scope：只返回已认证学员本人；窗口天数按后端默认整年归一；拒绝一切非学员角色而非回退；拒绝缺失身份与停用账号 |
| `KnowledgeQueryInputPolicyTest` | 5 | 0 | 知识查询入参策略：学员/教练图知识检索在工具运行前拒绝模型提供的 query；公共知识工具仍可用空参数调用；学员工具对外暴露空参数对象 |
| `RealDashScopeGraphAcceptanceTest` | 5 | 0 | **真实 DashScope 验收**（六条断言：唯一 TracedQwenPlus 注入点、真实 provider 用量三类 token、placeholder 覆盖全工具轨迹、四角色各一次真实 scope 冒烟、交付物来自锁定作者且事实字段服务端所有、凭据不回显）。**默认跳过**，见 §1.3 |
| `TrajectoryBatchExportTest` | 9 | 0 | 轨迹批量导出：至少导出三个以 FINISH 结尾的独立场景、空场景文件如实上报、每行携带批次形状与运行证据、三场景互异且导出确定性 |
| `NoLegacyOrchestrationOnDegradeTest` | 3 | 0 | 降级路径不启用旧编排：所有降级出口不引用 legacy planner/executor/replanner；图运行时生产字节码绝不引用 legacy 类；legacy 入口不引用已退役类 |
| `StateMergeContractTest` | 3 | 0 | 状态合并契约：messages/decisions/trajectory 追加而 outputs 替换；每个专家输出键注册为 replace 且不追加；初始图状态携带 M1 键与字符串 knownOutputs |
| `ChatModelAvailabilityTest` | 1 | 0 | 图运行时唯一解析到一个图模型候选 |
| `GraphDependencyContractTest` | 1 | 0 | pom 使用 DashScope starter 且禁用 MCP 制品依赖 |
| `ExpertToolAuthorizationSeamTest` | 2 | 0 | 声明工具的每个生产专家都能用真实工厂构造；超出角色卡身份 scope 的工具被身份闸门拒绝且零调用 |
| `AsyncExecutorTestFixture` | 0 | 0 | **辅助类**（非测试类，无 `@Test`） |
| `DegradeTestHarness` | 0 | 0 | **辅助类**（降级测试夹具） |
| `GraphExecutionFixtures` | 0 | 0 | **辅助类**（图执行夹具） |
| `GraphTestContext` | 0 | 0 | **辅助类**（`StubChatModelConfiguration` / `GraphYamlBindingConfiguration` 等测试上下文，显式不启用 MySQL/Redis/Milvus 自动配置） |

#### 组 5：`agent\graph\model`（1 文件 / 14 个 `@Test`）

| 类 | `@Test` | 验证内容 |
|---|---|---|
| `AgentGraphRunContextTest` | 14 | 运行上下文预算：预留授予 60%、释放只退还未用部分；失败调用保留整笔授予；被拒调用不扣预算且不触达 provider；预算外消费被拒 |

#### 组 6：`agent\graph\runtime`（4 文件 / 17 个 `@Test`）

| 类 | `@Test` | 验证内容 |
|---|---|---|
| `GraphExpertFactoryTest` | 6 | 专家工厂：父消息在窗口中传递、丢失消息类型的元素被过滤、父无消息时仍产生可渲染指令、输入缺失时仍追加指令 |
| `AgentModelInvokerTest` | 5 | 模型调用器：慢 provider 以真实 scope 身份超时；调用器如实上报被授予的身份；普通 provider 失败原样上抛；无界预算在调用线程直接调 provider |
| `TracedChatModelTest` | 4 | TracedChatModel：默认与每个请求都钉住 qwen-plus；保留不同名的可移植 maxTokens 选项；钉住时保留工具调用选项；不别名化调用方选项与委托默认值 |
| `AgentGraphAsyncExecutorHandoffTest` | 2 | 异步交接：丢失 permit 释放竞争的提交被重试而非失败（**证据中标注为已知 flaky**）；关闭后拒绝新提交且不建行 |

#### 组 7：`agent\role`（6 文件 / 31 个 `@Test`）

| 类 | `@Test` | 验证内容 |
|---|---|---|
| `RoleAgentRequestParserTest` | 11 | 角色 Agent 请求解析：只接受三个公开字段、拒绝 null/非对象载荷、拒绝缺失或空 analysisType、拒绝未知与规范化身份属性 |
| `RoleAgentContractTest` | 10 | 角色 Agent 契约：安全角色映射到稳定 agent 类型、分析项按角色稳定顺序暴露、开关嵌套默认关闭且不改学员设置、公开学员请求格式不变且不含身份/工具字段 |
| `RoleAgentSecurityAcceptanceTest` | 5 | 角色 Agent 安全验收：跨角色夹具仍在教练学校与管理员边界内、历史不能跨用户/角色/agent 类型、角色工具只依赖只读事实读取器、解析器在运行时前拒写类字段 |
| `RoleAgentEndpointSecurityTest` | 3 | 端点安全：使用 API context-path 约定与角色允许列表、学员被实时方法安全代理在端点运行前拒绝、入口委托统一执行服务并使用服务端拥有的图 |
| `RoleAgentConfigurationTest` | 2 | 角色 Agent 特性开关默认关闭，需全局与角色两级开关同时满足；四个显式开关绑定正确 |
| `RoleAgentTestFixtures` | 0 | **辅助类**（测试夹具） |

#### 组 8：`agent\role\executor`（1 文件 / 7 个 `@Test`）

| 类 | `@Test` | 验证内容 |
|---|---|---|
| `RoleAgentExecutorTest` | 7 | 按序执行计划且只计实际调用；调用预算耗尽时为剩余步骤记超时；截止时间已过时全部记超时；禁止项轨迹用权限标签且不可重试 |

#### 组 9：`agent\role\facts`（7 文件 / 63 个 `@Test` / 1 个 `@ParameterizedTest`）

| 类 | `@Test` | `@Param` | 验证内容 |
|---|---|---|---|
| `RoleAgentScopeSqlContractTest` | 25 | 0 | 事实 SQL 契约：所有查询使用显式安全投影与有界结果；人员查询绑定必需 scope、管理员查询仅聚合；规划与最新字段使用有界读取与时间并列打断；教学计划投影带 scope 的时间序最新训练科目 |
| `RoleAgentFactReaderTest` | 21 | 0 | 事实读取器：教练风险只带已解析的学校+教练 scope；学校负载只带学校 scope；教学计划读取"截至现在最新"的事实而不用未来窗口；teachingPlan 原样返回 mapper 行不做时间过滤 |
| `RoleAgentFactMapperMySqlIntegrationTest` | 5 | 0 | **真实 MySQL 集成验证**（opt-in）：会话只用 ONLY_FULL_GROUP_BY；真实查询强制 scope/时间/主题/上限/空值/敏感字段边界；教学计划在旧窗口外仍读到最新事实；教学计划绝不返回教练学校 scope 外的学员。**默认跳过**，见 §1.3 |
| `RoleAgentFactContractTest` | 7 | 1 | 事实契约：事实行只序列化安全展示与聚合字段；bundle 防御性复制列表并限制事实行数；普通姓名在每个人员投影中保持可区分；displayName 脱敏邮箱但保留普通姓名可区分 |
| `RoleAgentIndexMigrationTest` | 2 | 0 | 迁移：前滚与回滚迁移各自恰好包含每个角色 Agent 读取索引一次；新 MySQL 卷要求先执行 history 与 rag 迁移及其建表 |
| `RoleAgentFactCutoffThreadingTest` | 2 | 0 | 事实截止时间穿透：事实采集器把运行截止时间交给每个 pre-read 工具上下文；截止时间在重试上下文中保持 |
| `RoleAgentFactReaderSpringConstructionTest` | 1 | 0 | Spring 能用其 mapper 依赖构造事实读取器 |

#### 组 10：`agent\role\planner`（1 文件 / 16 个 `@Test`）

| 类 | `@Test` | 验证内容 |
|---|---|---|
| `RoleAgentPlannerTest` | 16 | 角色规划器：教练计划只用固定的理论薄弱与备考度工具；学校为每个业务分析使用固定工具集；管理员使用固定的入职/报名/质量/治理工具 |

#### 组 11：`agent\role\profile`（1 文件 / 6 个 `@Test`）

| 类 | `@Test` | 验证内容 |
|---|---|---|
| `RoleAgentProfileRegistryTest` | 6 | 配置档案注册表：每个角色恰好暴露三个固定分析；档案从规范分析目录派生事实工具别名；只接受所选档案拥有的分析；档案分析列表不可变 |

#### 组 12：`agent\role\replanner`（1 文件 / 4 个 `@Test`）

| 类 | `@Test` | 验证内容 |
|---|---|---|
| `RoleAgentReplannerTest` | 4 | 重规划：只按原序重试失败/空/超时步骤；任一候选为 forbidden 时拒绝重规划；拒绝第二轮重规划；无可重试结果时返回空 |

#### 组 13：`agent\role\scope`（1 文件 / 8 个 `@Test`）

| 类 | `@Test` | 验证内容 |
|---|---|---|
| `AgentScopeResolverTest` | 8 | scope 解析器：仅当档案与 JWT 学校匹配且学校有效才解析教练；教练学校与 JWT scope 不匹配时 fail-closed；停用教练/非活跃学校 fail-closed；非规范非零学校状态 fail-closed |

#### 组 14：`agent\role\service`（7 文件 / 148 个 `@Test`）—— 角色服务层最大模块

| 类 | `@Test` | 验证内容 |
|---|---|---|
| `RoleAgentNarrativeVerifierTest` | 61 | 叙事事实校验器：接受无日的年月字面量；标题词不被误判为人名；字段标签+值不被误判为人名；只接受有界词汇表内的断言（另见 §3.4 表格掩码修复的 RED 证据） |
| `RoleAgentResultAssemblerTest` | 45 | 结果装配：空事实产出 NO_DATA 且不虚构优先级/建议；拒绝与分析请求不匹配的 scope 与事实类型；阈值化学员事实产出有界优先级且不含内部 ID；管理员聚合事实绝不变成个人化或写建议 |
| `RoleAgentNarrativeServiceTest` | 20 | 叙事服务：确定性模板从类型化事实汇总三个角色；空事实返回有界确定性摘要且不调模型/RAG；可选模型增强对三角色开放且携带有界事实；provider 错误回退到角色模板并附一条有界免责说明 |
| `RoleAgentSituationAssemblerTest` | 10 | 状态装配：空教练事实返回 NO_DATA；存在高优先级学员标为教练 RISK；中等优先级标学校 ATTENTION 而仅低聚合为 HEALTHY；管理员应用数据质量与 AI 治理阈值且不含人名 |
| `RoleAgentRuntimeTest` | 8 | 运行时：共享夹具匹配 Task 4 精确契约；每个角色映射到服务端拥有的图与目标；学校与管理员保留各自图；原样返回执行服务响应 |
| `RoleAgentExecutionBoundaryTest` | 3 | 执行边界：关闭后拒绝新工作；legacy 回退使用守护 worker；嵌套截止时间使用独立 MDC 感知 worker 并释放容量 |
| `RoleAgentNarrativeVerifierSpringConstructionTest` | 1 | Spring 能构造叙事校验器 |

#### 组 15：`agent\role\tool`（2 文件 / 23 个 `@Test` / 3 个 `@ParameterizedTest`）

| 类 | `@Test` | `@Param` | 验证内容 |
|---|---|---|---|
| `RoleAgentBusinessToolTest` | 13 | 3 | 业务工具：教练理论统计返回科目一/四练习事实；教练备考度返回考试就绪与学员风险且不读理论练习；学校教练评价/学校报名返回对应事实与聚合；管理员工具只返回聚合事实并拒绝 organizationId |
| `RoleAgentToolRegistryTest` | 10 | 0 | 工具注册表：只执行当前 scope 拥有的固定工具；未知或跨角色工具在执行前被拒；同角色但非所选分析的工具被判 forbidden；所有规范计划工具都能带其分析角色注册 |

#### 组 16：`agent\service`（1 文件 / 5 个 `@Test`）

| 类 | `@Test` | 验证内容 |
|---|---|---|
| `DrivingAdviceAgentServiceTest` | 5 | 把学员请求映射到固定图与内部目标；客户端未传窗口时省略使服务端默认；匿名与非学员调用者在任何图运行前被拒；委托前校验学员字段 |

#### 组 17：`agent\tool`（5 文件 / 10 个 `@Test`）

| 类 | `@Test` | 验证内容 |
|---|---|---|
| `DrivingKnowledgeToolTest` | 3 | RAG 命中时返回 READY 状态与证据；不可用时暴露 disabled 状态而不假装没有知识；向量服务失败时暴露 unavailable 状态 |
| `MockExamStatsToolTest` | 2 | 拒绝理论范围外的科目；只聚合当前用户的考试历史 |
| `StudentProfileToolTest` | 2 | 返回当前学员的服务端侧档案；拒绝非学员身份运行 |
| `WrongBookToolTest` | 2 | 拒绝不支持的科目；只返回当前用户的错题并联接题目元数据 |
| `DrivingAgentToolRegistryTest` | 1 | 拒绝未知工具与 userId 覆盖输入 |

#### 组 18：`ai`（6 文件 / 31 个 `@Test`）

| 类 | `@Test` | 验证内容 |
|---|---|---|
| `AiRequestGuardTest` | 11 | 请求守卫：拒绝超长 chat 消息；拒绝超条数/超单条长度的历史；按已认证用户做 chat 限流；不同用户限流桶互相隔离 |
| `AiRoleContextServiceTest` | 12 | 角色上下文：学员可查当前学校与教练；无报名学员得到显式 NO_DATA；不匹配的学员行不能暴露他人学校；游客不能读私有学校数据 |
| `AiControllerGuardTest` | 3 | 控制器守卫：chat/agent 控制器在调用服务前先检查请求；chat 控制器允许访客且不把伪造用户传给服务 |
| `AiRolePolicyTest` | 2 | 角色策略：游客只有公开能力；每个已认证角色获得独立数据边界 |
| `AiRequestContextFilterTest` | 2 | AI 请求上下文过滤器：AI 请求期间传播已校验的 requestId 并事后清理；不安全 requestId 被替换为服务端生成标识 |
| `AiRequestGuardSpringConstructionTest` | 1 | Spring 能按运行时属性构造守卫 |

#### 组 19：`ai\history`（9 文件 / 104 个 `@Test`）

| 类 | `@Test` | 验证内容 |
|---|---|---|
| `AiAgentRunServiceTest` | 33 | 运行历史服务：学员只能启动与读取自己的学生驾驶运行；过期 running 行在 owner scope 内变为失败的中断运行；分页查询只投影摘要列且绝不取轨迹载荷；过期恢复从持久化请求摘要回填 graphId |
| `AiConversationChatServiceTest` | 27 | 会话聊天服务：已认证聊天用 DB 历史替换客户端历史；已完成轮次复用持久化回复而不调 provider；成功回复持久化一次交换并返回 ID；同轮次单次 provider 飞行并共享已完成回复 |
| `AiConversationStoreTest` | 14 | 会话存储：appendExchange 写入两种角色并原子更新元数据；返回原子更新实际保留的标题；首标题空白归一；Spring 事务代理在第二条消息插入失败时回滚 |
| `AiAgentRunControllerTest` | 11 | 运行历史控制器：列表/详情只用已认证身份；分页恢复按 agent 类型/状态/页大小过滤；无状态参数时保持未过滤契约 |
| `AiHistorySchemaContractTest` | 6 | 历史 schema 契约：轨迹迁移新增图元数据且不删旧 tool trace；轨迹回滚只删新索引与列；前滚迁移建历史表与分页索引；回滚按依赖序只删三张历史表 |
| `AiConversationControllerTest` | 4 | 会话控制器：为已认证所有者创建会话；只列其会话；消息委托已认证所有者与游标；删除委托已认证所有者 |
| `AiConversationServiceTest` | 4 | 会话服务：列表总按当前用户+角色并夹取页大小；消息分页用 owner-before-id 且返回展示顺序；prompt 历史只用已完成的 user/assistant 行；删除不泄露也不删他人会话 |
| `AiHistoryJsonCodecTest` | 3 | 历史 JSON 编解码：结构化 JSON 读写往返；拒绝超大 agent 请求；损坏 JSON 返回受控错误 |
| `AiChatControllerPersistenceTest` | 2 | 已认证聊天在守卫后走持久化编排器；游客聊天仍走既有无状态服务 |

#### 组 20：`config`（4 文件 / 15 个 `@Test`）

| 类 | `@Test` | 验证内容 |
|---|---|---|
| `SensitiveDataLogbackFilterTest` | 9 | 敏感数据日志闸门：生产日志配置注册该闸门；provider 异常不落盘；JWT 与邮箱形态也被拦；无敏感值的 provider 异常仍正常记录 |
| `BootLoggingDefaultsPreservedTest` | 3 | 配置仍包含 Boot 基础日志；logging.file.name 仍产生文件 appender；敏感数据闸门仍注册且作用域收窄 |
| `SecurityConfigAiStreamTest` | 2 | 匿名流式请求走控制器路由并经过真实安全链；agent runs 对匿名请求仍受保护 |
| `AiAgentPropertiesTest` | 1 | 图默认值与已批准预算一致 |

#### 组 21：`controller`（10 文件 / 67 个 `@Test`）

| 类 | `@Test` | 验证内容 |
|---|---|---|
| `AiChatControllerStreamingTest` | 28 | SSE 流式聊天端点；游客流式走无状态 provider 服务；游客流式走 stream-result 状态机；游客部分响应只发 partial 作为唯一内容终态 |
| `MockExamControllerContractTest` | 11 | 模拟考控制器契约：使用 mock-exams 基础路径；公开 check/start/progress 使用公开路径且不提供 userId |
| `RoleAgentControllerTest` | 9 | 角色 Agent 控制器：按序解析-守卫-运行服务端拥有的运行时；运行时前拒绝身份/动作/工具/agent 类型覆盖；解析或运行前要求已认证用户；同步 URI 不变且降级仍返回 200 |
| `AppointmentControllerP1Test` | 4 | 预约控制器（P1）：插入前拒绝过去时间与不支持科目；拒绝非法分页并允许最大页；拒绝同教练同时段活跃重复；完成预约时不吞掉自动训练失败 |
| `ReportControllerP1Test` | 4 | 报表控制器（P1）：缺学校 scope 时拒绝查全局数据；空状态归为 unknown 而不抛错；导出转义公式单元格并脱敏用户字段；报名申请人/电话的公式转义 |
| `QuestionControllerP1Test` | 3 | 题目控制器（P1）：插入前拒绝不支持科目/答案与超长字段；拒绝非法分页并允许最大页；Excel 导入声明为事务性使任一行失败整批回滚 |
| `TrainingControllerP1Test` | 3 | 训练控制器（P1）：插入前拒绝非法时长/成绩/科目/未来日期；拒绝非法分页并允许最大页；拒绝未完成或不匹配训练 scope 的预约 |
| `StudentControllerScopeTest` | 2 | 学员选项查询限定当前学员；不支持的角色不能把学员选项当未过滤回退 |
| `UserSecurityResponseTest` | 2 | 用户序列化绝不含口令哈希；列表允许字段含 profile 字段但无 password 字段 |
| `MockQuestionActionControllerTest` | 1 | 题目动作端点仅学员可用且经校验 |

#### 组 22：`database`（1 文件 / 1 个 `@Test`）

| 类 | `@Test` | 验证内容 |
|---|---|---|
| `QuestionActionMigrationTest` | 1 | 迁移脚本与 dump 声明同一套 question_action schema |

#### 组 23：`rag`（8 文件 / 35 个 `@Test`）

| 类 | `@Test` | 验证内容 |
|---|---|---|
| `RagContextAssemblerTest` | 8 | RAG 上下文装配：装配证据并由问题推断科目；使用显式科目并截断长证据；整个检索 prompt 在配置上下文预算内；RAG 关闭时返回空上下文；Milvus 不可用时返回空上下文 |
| `RagSearchServiceTest` | 8 | 检索服务：转发科目并丢弃低于最低分的命中；丢弃不属于请求科目的命中（即使存储返回）；按配置上限封顶 topK；embedding 前拒绝非正 topK |
| `RagIndexServiceTest` | 7 | 索引服务：按 embedding 批次索引题目并使用稳定 ID；重建只删请求的科目再写入；失败的重建保留既有向量且不清理旧数据；失败的 embedding 批次被计数而后续批次仍运行 |
| `RagIndexStateStoreTest` | 4 | 索引状态存储：加载单例快照；更新既有单例行而不插入新行；状态表不可用时报告所需迁移；可空快照字段总是覆盖陈旧 DB 值 |
| `QuestionKnowledgeDocumentBuilderTest` | 3 | 题目知识文档构建：生成稳定且可读的驾考标签文档；空的可选字段省略而不写 null 文本；拒绝无 ID 的题目 |
| `RagControllerTest` | 2 | RAG 控制器：状态端点仅管理员；状态端点返回索引服务快照 |
| `RagRequestValidationTest` | 2 | 请求校验：空检索词有业务消息；可空科目与 topK 允许用于默认检索 |
| `RagFeatureConfigurationTest` | 1 | 默认保持 RAG 关闭并限制检索成本 |

#### 组 24：`rag\service`（3 文件 / 6 个 `@Test`）

| 类 | `@Test` | 验证内容 |
|---|---|---|
| `MilvusRagVectorStoreTest` | 3 | Milvus 向量存储：Int8 字段序列化为 SDK 接受的类型；使用原子 upsert 而非先删旧证据；连接失败后用重建客户端重试向量操作（**纯静态/SDK 契约测试，不连真实 Milvus**） |
| `MybatisQuestionKnowledgeSourceTest` | 2 | 知识源：按题目升序加载两个支持科目；查询 mapper 前拒绝不支持的科目 |
| `RagExternalClientLazyTest` | 1 | 适配器构造期间不调用外部 SDK 工厂（懒初始化，避免启动即连 Milvus） |

#### 组 25：`security`（1 文件 / 3 个 `@Test`）

| 类 | `@Test` | 验证内容 |
|---|---|---|
| `JwtAuthFilterTest` | 3 | 令牌签发后被停用的用户被拒；接受当前 DB 角色与学校 scope；令牌签发后存储角色被改则拒绝 |

#### 组 26：`service`（9 文件 / 117 个 `@Test`）

| 类 | `@Test` | 验证内容 |
|---|---|---|
| `MockExamSessionTest` | 64 | 模拟考会话：有效会话只能提交一次；游客 start 返回令牌但不持久化会话；游客可提交一次且重复提交返回稳定状态错误且不写会话；科目四 start 使用科目四题库并保持会话科目 |
| `OpenAiChatServiceRagTest` | 19 | 聊天服务 RAG 集成：使用 DashScope 兼容 chat 默认值；缺 API key 时清楚上报；RAG 证据放入 system message 且在历史与当前问题之前；无证据时不加 RAG 消息 |
| `OpenAiChatServiceStreamingTest` | 15 | 流式：streamResult 拒绝 null 响应；流式 delta 并返回完整回复；缺 done 帧时 finishReason 完结回复；无 JSON 信封或 finishReason 时 done 帧完结回复 |
| `MockExamActionTest` | 7 | 模拟考动作：更新动作保持收藏与标记互相独立；两个标记都清除时删除动作行；会话外题目的动作被拒；null userId 被拒 |
| `OpenAiChatServiceRoleAgentTest` | 5 | 角色 Agent 集成：保留普通聊天原有双参构造路径；把受信事实 HTTP 请求夹取到剩余角色 Agent 预算；保留 RAG 上下文耗时兼容重载；把有界 provider 超时映射为角色 Agent 超时 |
| `AmapDirectionServiceP1Test` | 2 | 高德路径规划：驾车请求必须提交构建的参数；步行回退必须提交构建的参数 |
| `AmapGeocodeServiceP1Test` | 2 | 高德地理编码：请求必须携带参数与显式超时；地理编码失败降级为无坐标而不破坏调用方 |
| `QuestionQueryServiceCacheCompatibilityTest` | 2 | 缓存兼容：Redis JSON 把数字型 map key 反序列化为字符串时仍能查到题目；保留数字型 map key 查找并对缺失题目返回 null |
| `OpenAiChatServiceSpringConstructionTest` | 1 | Spring 能用注入依赖构造聊天服务 |

### 1.3 需要外部服务的测试（实测清单）

**只有三个类**带有"需要外部依赖/条件跳过"的注解或假设。**不存在 `@Disabled`、`@Tag`、`@ActiveProfiles`、`@EnabledIfSystemProperty`、`@EnabledOnOs`**（全文搜索确认）。

#### (a) `RoleAgentFactMapperMySqlIntegrationTest` —— 需要真实 MySQL

实测注解与守卫（源码逐字）：

```java
// springboot\src\test\java\com\jiakao\ydt\agent\role\facts\RoleAgentFactMapperMySqlIntegrationTest.java:38-39
@EnabledIf(value = "isEnabled",
        disabledReason = "SKIPPED: set ROLE_AGENT_IT_JDBC_URL, ROLE_AGENT_IT_USERNAME and ROLE_AGENT_IT_PASSWORD")
```

类注释（L29-34）逐字：

> Required environment variables are ROLE_AGENT_IT_JDBC_URL, ROLE_AGENT_IT_USERNAME and ROLE_AGENT_IT_PASSWORD. The test deliberately skips without them because the default application schema is not a fixture and must not be mutated or treated as a deterministic test database.

- 另有 10 处 `Assumptions.assumeTrue(...)` 细粒度守卫（L52/56/65/72/160/207/247/254/269/314/320/410），例如
  `Assumptions.assumeTrue(!runs.isEmpty(), "SKIPPED: schema has no finished Agent run to freeze against");`
- 实测在默认套件（不设环境变量）下 **5 个方法全部 skip**，见 §3.3 日志：`[WARNING] Tests run: 2, ... Skipped: 2 -- in ...RoleAgentFactMapperMySqlIntegrationTest`（该次为 2 个方法版本）。

#### (b) `RealDashScopeGraphAcceptanceTest` —— 需要真实 DashScope API

实测注解（源码逐字）：

```java
// springboot\src\test\java\com\jiakao\ydt\agent\graph\RealDashScopeGraphAcceptanceTest.java:115-117
@EnabledIfEnvironmentVariable(named = RealDashScopeGraphAcceptanceTest.RUN_SWITCH, matches = "true",
...
@EnabledIfEnvironmentVariable(named = RealDashScopeGraphAcceptanceTest.API_KEY_ENV, matches = ".+",
```

类 Javadoc（L77-82）逐字：

> 双重开关，默认离线
> 本类带两个 JUnit 5 *可重复*条件：`RUN_REAL_DASHSCOPE_TESTS=true` **且** `DASHSCOPE_API_KEY` 非空。两者缺一，整个类在 JUnit 的条件求值阶段就被跳过——Spring 上下文根本不会建立（条件的求值早于 `BeforeAllCallback`），因此默认 `mvn test` 既不起这个（较重的）上下文，也不可能产生任何 DashScope 流量。

该类共 **5** 个 `@Test`（六条断言，见 §1.2 组 4）。另有一处断言用于确保凭据形状不出现在交付物中（L514-518 读取环境变量后 assertThat(...).doesNotContain(environmentKey)）。

#### (c) `NoLegacyOrchestrationOnDegradeTest` —— 条件性跳过（非外部服务）

```java
// springboot\src\test\java\com\jiakao\ydt\agent\graph\NoLegacyOrchestrationOnDegradeTest.java:340
Assumptions.abort("本 JVM 未 opens java.base/java.lang，无法查询已加载类表；"
```

原因是不满足 JVM `--add-opens` 时无法查询已加载类表，**不是外部服务依赖**。这在证据里对应 `task-10-full-suite.txt` L1001 的 `Skipped: 1`。

#### (d) Milvus：**没有任何测试需要真实 Milvus**

`MilvusRagVectorStoreTest` 只做源码/字节码级契约断言（读取 `MilvusRagVectorStore.java` 源文件与调用静态方法），`RagExternalClientLazyTest` 只断言 SDK 工厂"不被调用"（用原子计数验证 0 次），`RagContextAssemblerTest`/`DrivingKnowledgeToolTest` 用 mock 抛 `new IllegalStateException("Milvus unavailable")` 验证降级。**真实 Milvus 只出现在端到端验收报告正文里（见 §3.2），不在 JUnit 套件里。**

#### (e) Redis：**不需要真实 Redis**

`RedisCacheBehaviorTest` 明确包含 `localDefaultUsesInProcessCacheSoRedisIsNotRequiredForCorePages`，即断言核心页面不依赖 Redis。

#### (f) 测试资源文件

`springboot\src\test\resources\` 下只有 **1** 个文件：`agent-graphs-test.yml`（`src/test/java` 与 `src/test/resources` 之外没有其它测试资源目录）。

---

## 2. 前端测试

### 2.1 单元测试（Vitest）

- 目录：`vue\src`（**注意**：有 1 个测试文件位于 `vue\src\vite.config.test.js`，即"配置即测试"）
- 文件数：**54**

计数实测：

```
FRONTEND_TEST_FILES: 54
it( count: 638
test( count: 0
describe( count: 71
```

即：全部用例都用 `it(...)` 书写，**`test(` 出现 0 次**。

54 个文件的分类与用例数：

| 领域 | 文件 | `it` 数 |
|---|---|---|
| API 层 | `api/ai.test.js` | 1 |
| API 层 | `api/biz.test.js` | 2 |
| 样式 token | `assets/css/tokens.test.js` | 1 |
| 配置 | `vite.config.test.js` | 1 |
| 通用组件 | `components/MockExamPanel.test.js` | 14 |
| AI 组件 | `components/ai/AgentDelivery.test.js` | 16 |
| AI 组件 | `components/ai/AgentRunHistory.test.js` | 21 |
| AI 组件 | `components/ai/AgentTrajectoryTimeline.test.js` | 20 |
| AI 组件 | `components/ai/AiChatPanel.test.js` | 4 |
| AI 组件 | `components/ai/RoleAgentResult.test.js` | 24 |
| AI 组件 | `components/ai/RoleAgentShortcut.test.js` | 3 |
| AI 组件 | `components/ai/RoleAgentWorkspace.test.js` | 14 |
| 首页组件 | `components/home/EnrollmentSection.test.js` | 21 |
| 首页组件 | `components/home/ExamHub.integration.test.js` | 3 |
| 首页组件 | `components/home/ExamHub.test.js` | 19 |
| 首页组件 | `components/home/HomeAiSection.test.js` | 1 |
| 首页组件 | `components/home/HomeHero.test.js` | 10 |
| 首页组件 | `components/home/HomeStateBlock.test.js` | 4 |
| 首页组件 | `components/home/LearningFlowSection.test.js` | 8 |
| 首页组件 | `components/home/SchoolDiscoverySection.test.js` | 39 |
| 模拟考组件 | `components/mock/ExamAnswerSheet.test.js` | 2 |
| 模拟考组件 | `components/mock/ExamFeedback.test.js` | 2 |
| 模拟考组件 | `components/mock/ExamQuestion.test.js` | 4 |
| 模拟考组件 | `components/mock/ExamResult.test.js` | 3 |
| 模拟考组件 | `components/mock/ExamWorkspace.test.js` | 13 |
| 模拟考组件 | `components/mock/MockExamSetup.test.js` | 1 |
| agent feature | `features/agent/safeMarkdown.test.js` | 43 |
| agent feature | `features/agent/useAgentRunSession.test.js` | 38 |
| ai feature | `features/ai/guestChatStorage.test.js` | 6 |
| ai feature | `features/ai/sseClient.test.js` | 7 |
| ai feature | `features/ai/useAiChatSession.test.js` | 27 |
| home feature | `features/home/homeData.test.js` | 11 |
| mock feature | `features/mock/questionActions.test.js` | 8 |
| mock feature | `features/mock/useMockExamSession.api.test.js` | 1 |
| mock feature | `features/mock/useMockExamSession.test.js` | **63**（单文件最大） |
| role-agent feature | `features/role-agent/catalog.test.js` | 8 |
| 布局 | `layout/MainLayout.test.js` | 9 |
| 路由 | `router/roleAgentRoute.test.js` | 4 |
| 工具 | `utils/amapLoader.test.js` | 5 |
| 视图 | `views/Dashboard.test.js` | 4 |
| 视图 | `views/HomePage.test.js` | 35 |
| 视图 admin | `views/admin/QuestionList.test.js` | 9 |
| 视图 admin | `views/admin/SchoolList.test.js` | 4 |
| 视图 admin | `views/admin/UserList.test.js` | 5 |
| 视图 ai | `views/ai/RoleAgentWorkspacePage.test.js` | 3 |
| 视图 enrollment | `views/enrollment/EnrollmentList.test.js` | 6 |
| 视图 exam | `views/exam/ExamRegistration.test.js` | 18 |
| 视图 exam | `views/exam/VenueList.test.js` | 43 |
| 视图 mock | `views/mock/MockRecords.test.js` | 1 |
| 视图 mock | `views/mock/WrongBook.test.js` | 3 |
| 视图 student | `views/student/StudentDriving.test.js` | 15 |
| 视图 teaching | `views/teaching/AppointmentList.test.js` | 5 |
| 视图 teaching | `views/teaching/CoachStudents.test.js` | 4 |
| 视图 teaching | `views/teaching/TrainingList.test.js` | 2 |

> 口径提醒：静态 `it(` 计数 = **638**；证据文件里 Vitest 实际报告的是 `Tests 688 passed (688)`（见 §3.3）。差异来自 `it.each`/表格驱动展开与少数遍历生成用例，**不要混用**。

### 2.2 E2E（Playwright）

`vue\playwright.config.js` 实测全文要点：

- `testDir: './e2e'`
- `timeout: 30_000`
- `baseURL: 'http://127.0.0.1:5173'`，`headless: true`，`trace: 'retain-on-failure'`
- `webServer.command: 'npm run dev -- --host 127.0.0.1'`，`url: 'http://127.0.0.1:5173'`，`reuseExistingServer: true`，`timeout: 120_000`

`vue\e2e\` 目录内容（实测）：

| 文件 | 类型 | `test()` | 用例名 |
|---|---|---|---|
| `vue\e2e\agent-trajectory-timeline.spec.js` | spec | 1 | `opens the trajectory panel on a real click and keeps it open` |
| `vue\e2e\home-exam.spec.js` | spec | 5 | `guest can start practice and see answer feedback`；`guest AI chat renders the streamed assistant response`；`simulation does not expose answer before submit`；`guest sees public rankings and recent reviews`；`${roleCode.toLowerCase()} sees public rankings and recent reviews` |
| `vue\e2e\live-workspace.spec.js` | spec | 1 | `${role.name} workspace routes stay healthy` |
| `vue\e2e\harness\trajectory-timeline.html` | **harness**（非 spec，是给 spec 加载的静态页面） | — | — |

合计 **3 个 spec 文件 / 7 个 `test()`**。`vue\e2e` 下**不存在** `.spec.ts`、`fixtures` 目录或其它 spec。

### 2.3 `vue\package.json` 测试脚本（逐字）

```json
"dev": "vite",
"build": "vite build",
"preview": "vite preview",
"test": "vitest run",
"test:e2e": "playwright test"
```

测试相关依赖（逐字）：`"@playwright/test": "^1.52.0"`、`"@vue/test-utils": "^2.4.6"`、`"jsdom": "^25.0.1"`、`"vitest": "^2.1.9"`。

> 实测环境细节（来自证据正文，`2026-09-20-role-agent-output-quality-acceptance.md:802`）：`npm`/`npx` 在本机受 PowerShell ExecutionPolicy 限制，必须用 `cmd /c` 调用。

---

## 3. 测试证据文件

### 3.1 `docs\superpowers\evidence\`（28 个文件）

#### A 组：Maven Surefire / 构建原始日志（`.txt`，可直接引用数字）

| 文件 | 行数 | 内容 |
|---|---|---|
| `2026-09-16-agent-supervisor-graph-baseline.txt` | 634 | graph 特性开发**基线**全量 `mvn test` 原始日志 |
| `2026-09-16-agent-supervisor-graph-finaltest.txt` | 637 | graph 特性**最终**全量 `mvn test` 原始日志（与上者构成前后对照） |
| `2026-09-16-agent-supervisor-graph-fulltest-plain.txt` | 634 | 同一次全量运行的纯文本变体（去掉 PowerShell 包装噪声） |
| `2026-09-16-agent-supervisor-graph-task8-full.txt` | 912 | Task 8 阶段的全量回归日志（784 tests） |
| `2026-09-16-agent-supervisor-graph-task8-green.txt` | 41 | Task 8 聚焦子集的 GREEN 日志（16 tests） |
| `2026-09-16-agent-supervisor-graph-task8-red.txt` | 89 | Task 8 聚焦子集的 **RED** 日志（TDD 失败先写） |
| `2026-09-16-agent-supervisor-graph-task8-step4.txt` | 54 | Task 8 第 4 步的聚焦回归日志（18 tests） |
| `2026-09-16-agent-supervisor-graph-fullcontext.txt` | 246 | `FullContextWiringCheck` 单测运行日志（1 test，11.98s） |
| `2026-09-16-agent-supervisor-graph-fullcontext-task2.txt` | 257 | 同上 Task 2 版本（1 test，8.972s） |
| `2026-09-16-agent-supervisor-graph-task14-m4-gate.txt` | 165 | Task 14（M4 门禁）离线证据：stub ChatModel、无 DashScope 流量；含一处 **RED→GREEN 收敛**（首跑 7/4 失败 → 复跑 27 tests, Skipped 1） |
| `2026-09-16-agent-supervisor-graph-task4-tdd.txt` | 110 | Task 4 的 TDD + 依赖证据；含 `mvn -o dependency:tree` 结论（无 mcp 制品、Jackson 版本）与 `mvn test -> Tests run: 678` |
| `2026-09-16-agent-supervisor-graph-task3-prompt-verbatim.txt` | 65 | Task 3 —— 19 个角色卡 `system_prompt` 的**逐字比对**证据（源 `docs/agent-supervisor-graph-prompt.md` §0.5.1 → 目标 `springboot/src/main/resources/agent-graphs.yml`）。无 `Tests run` |
| `2026-09-16-agent-supervisor-graph-m1-api.txt` | 562 | M1 RC2 API 核验（Task 4 Step 1），带生成时间戳与 `~/.m2` 中 graph-core / agent-framework 1.1.0.0-RC2 jar 路径。**不是测试日志**，无 `Tests run` |
| `task-10-full-suite.txt` | 1614 | Task 10 **全量套件**回归日志（基线） |
| `task-10-fix1-full-suite.txt` | 1614 | Task 10 fix1 后的全量套件日志 |
| `task-10-fix2-full-suite.txt` | 1614 | Task 10 fix2 后的全量套件日志（三次递增构成收敛证据） |
| `task-10-red-a-compile.txt` | 39 | **编译期 RED**：`FinalAuthorTrustedDataVerifierTest` 找不到符号 `AgentGraphResultAssembler`（TDD 先红） |
| `task-10-red-b-legacy-contract.txt` | 333 | **契约期 RED**：`FinalAuthorTrustedDataVerifierTest` 15 tests / **11 failures** 的断言明细 |
| `task-10-green-focused.txt` | 41 | 聚焦 GREEN 尝试中仍存的 1 处失败（`NarrativeFormatterFieldVerificationTest.degradesAFieldThatBindsANumberOfAnotherFactRow`）——**是失败日志，不是通过证据** |
| `task-10-fix1-red.txt` | 94 | fix1 的 RED 日志（`BUILD FAILURE`） |
| `task-10-fix2-red.txt` | 99 | fix2 的 RED 日志（`BUILD FAILURE`） |
| `task-10-fix1-step6.txt` | 69 | fix1 第 6 步聚焦套件（51 tests 全绿） |
| `task-10-fix2-step6.txt` | 69 | fix2 第 6 步聚焦套件（56 tests 全绿） |
| `task-10-green-step6.txt` | 16 | 第 6 步运行时的结构化 WARN/INFO 日志片段（执行器超时/取消/失败行为），**无 Tests run 汇总** |

#### B 组：端到端验收 / 阻塞报告（`.md`）

| 文件 | 行数 | 内容 |
|---|---|---|
| `final-acceptance.md` | 50 | **四个角色 Agent「不降级」最终验收记录**：runs 421–424 各角色一次运行，四条全 SUCCEEDED / degraded=false，交付物码点 1447/533/1851/943；含回归锁定数字（后端 1098 tests、前端 676 tests）与三条已关闭缺陷的原因分析。**是验收报告** |
| `remaining-degradation-blockers.md` | 207 | **进度与剩余阻塞项交接文档**：runs 232–416 成功矩阵（教练 2/2、管理员 2/2、驾校 1/2、学员 0/2+2 待定）；标注"本轮子代理最终报告尚未收到，三条结论是我从数据库与运行结果反推"、学员 413/414 属 provider 抖动需补跑。**是 blocker 清单** |
| `2026-09-20-role-agent-output-quality-acceptance.md` | 1411 | **四角色 Agent 输出质量端到端验收（Task 8）**：runs 425–432、逐条断言 1–5 的通过/`qualified-PASS`/不通过判定、`Skipped: 0` 的真实 MySQL opt-in 组证据、后端全量 `Tests run: 1164`、前端 `688 passed`、实例关闭与端口核对。**是最完整的验收报告** |
| `2026-09-20-student-plan-depth-acceptance.md` | 未逐行读取全文（文件 23105 字节；已读前 20 行与结构） | **学员练习建议「写厚+换行+版式」端到端取证（Task 6）**：以落库行 `biz_ai_agent_run.result_json` 为唯一判据；含一处已更正的严重误判（症状出在 `result_json.advice` 而非 `delivery`，修复在展示层） |
| `2026-09-20-structural-mask-table-rows-only.md` | 83 | **单个缺陷的修复取证**：事实门禁的结构列掩码只对表格行生效；含 RED 证据（`RoleAgentNarrativeVerifierTest` 42 tests / 2 failures）与"全量 Tests run: 1069, Skipped: 8"的行内记录 |

### 3.2 `docs\superpowers\reports\`（5 个文件）

| 文件 | 行数 | 内容 |
|---|---|---|
| `2026-07-29-ai-history-persistence-acceptance.md` | 119 | **AI 历史持久化验收报告**：登录用户普通对话与 Agent 结果落 MySQL 并按 user_id + role_code 隔离；游客仅存 `ydt.ai.guest.v1` localStorage。含明确的"本结论只覆盖 AI 历史持久化子项目"范围声明 |
| `2026-07-29-driving-ai-acceptance.md` | 58 | **驾考 AI 收口验收与未完成需求清单**：P1 收口完成；游客/学员对话与学员 Agent 已通过**真实 DashScope + MySQL + Milvus 运行时验证**（真实调用返回 READY、3 条来源、1 次考试、7 道错题、5 个步骤、未降级）。明确声明不能据此宣称达到生产运维标准 |
| `2026-08-20-role-agents-acceptance.md` | 93 | **角色 Agent 安全验收报告**：教练/驾校/管理员组织边界（coachId 301/302/401、schoolId 11/22）、历史隔离、只读 Tool 依赖、写字段拒绝、敏感字段排除。**含重要限制声明**：不把 Mock/单测等同生产验收；前端用的是缓存 Playwright API 回退与匿名 fixture，非真实账号/DB |
| `2026-08-21-role-agent-situation-acceptance.md` | 77 | **角色 Agent 状态总结验收报告**：`situation`（HEALTHY/ATTENTION/RISK/NO_DATA）由服务端基于同一份已授权已脱敏事实生成，模型叙事只能改文案不能改状态/信号/优先级；前端兼容旧历史。本轮专项门禁通过 |
| `2026-09-05-homepage-exam-acceptance.md` | 52 | **首页与科目一/科目四重构验收记录**：状态"最终验收完成，已提交"；含 mermaid 流程图 + 工作项/证据对照表（HomeHero、LearningFlowSection、ExamHub、useMockExamSession、ExamWorkspace…）与三视口验收 |

### 3.3 关键量化结果（逐字引用，含文件路径与行号）

#### `docs\superpowers\evidence\final-acceptance.md`

该文件**没有** Surefire 的 `Tests run: X, Failures: Y, Errors: Z, Skipped: W` 行——它给出的是汇总表述（L18，逐字）：

```
- 后端 **1098 tests / 0 failures / 9 skipped / BUILD SUCCESS**（本轮多次复跑一致）
- 前端 676 tests
```

> 说明：此文件**未附原始 Surefire 日志**，1098/676 无法在 evidence 目录内交叉验证（evidence 内可验证的最新全量为 1164，见下）。

#### `docs\superpowers\evidence\2026-09-16-agent-supervisor-graph-finaltest.txt`

L67（逐字，含 MySQL opt-in 组被跳过的证据）：

```
[WARNING] Tests run: 2, Failures: 0, Errors: 0, Skipped: 2, Time elapsed: 0.001 s -- in com.jiakao.ydt.agent.role.facts.RoleAgentFactMapperMySqlIntegrationTest
```

L630-633（逐字，全量汇总与构建结论）：

```
[WARNING] Tests run: 632, Failures: 0, Errors: 0, Skipped: 2
[INFO] ------------------------------------------------------------------------
[INFO] BUILD SUCCESS
```

同文件 L39-630 为逐类明细，例如 `[INFO] Tests run: 64, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.173 s -- in com.jiakao.ydt.service.MockExamSessionTest`。

#### `docs\superpowers\evidence\task-10-full-suite.txt`

L1001 / L1038（两条 Skipped 来源，逐字）：

```
[WARNING] Tests run: 2, Failures: 0, Errors: 0, Skipped: 1, Time elapsed: 0.035 s -- in com.jiakao.ydt.agent.graph.NoLegacyOrchestrationOnDegradeTest
[WARNING] Tests run: 2, Failures: 0, Errors: 0, Skipped: 2, Time elapsed: 0.001 s -- in com.jiakao.ydt.agent.role.facts.RoleAgentFactMapperMySqlIntegrationTest
```

L1607-1610（全量汇总，逐字）：

```
[WARNING] Tests run: 846, Failures: 0, Errors: 0, Skipped: 3
[INFO] ------------------------------------------------------------------------
[INFO] BUILD SUCCESS
```

同系列（同结构，行号同为 L1607/L1610）：

- `docs\superpowers\evidence\task-10-fix1-full-suite.txt`：
  `[WARNING] Tests run: 858, Failures: 0, Errors: 0, Skipped: 3` / `[INFO] BUILD SUCCESS`
- `docs\superpowers\evidence\task-10-fix2-full-suite.txt`：
  `[WARNING] Tests run: 863, Failures: 0, Errors: 0, Skipped: 3` / `[INFO] BUILD SUCCESS`

#### 其余含 Surefire 汇总的日志（全部逐字）

| 文件 | 行号 | 逐字行 |
|---|---|---|
| `evidence\2026-09-16-agent-supervisor-graph-baseline.txt` | L627 | `[WARNING] Tests run: 631, Failures: 0, Errors: 0, Skipped: 2` |
| `evidence\2026-09-16-agent-supervisor-graph-fulltest-plain.txt` | L627 | `[WARNING] Tests run: 632, Failures: 0, Errors: 0, Skipped: 2` |
| `evidence\2026-09-16-agent-supervisor-graph-task8-full.txt` | L905 | `[WARNING] Tests run: 784, Failures: 0, Errors: 0, Skipped: 2` |
| `evidence\2026-09-16-agent-supervisor-graph-task8-green.txt` | L34 | `[INFO] Tests run: 16, Failures: 0, Errors: 0, Skipped: 0` |
| `evidence\2026-09-16-agent-supervisor-graph-task8-step4.txt` | L47 | `[INFO] Tests run: 18, Failures: 0, Errors: 0, Skipped: 0` |
| `evidence\2026-09-16-agent-supervisor-graph-fullcontext.txt` | L239 | `[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0` |
| `evidence\2026-09-16-agent-supervisor-graph-fullcontext-task2.txt` | L250 | `[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0` |
| `evidence\2026-09-16-agent-supervisor-graph-task14-m4-gate.txt` | L72 | `[WARNING] Tests run: 27, Failures: 0, Errors: 0, Skipped: 1` |
| `evidence\2026-09-16-agent-supervisor-graph-task4-tdd.txt` | L46 | `mvn test                                 -> Tests run: 678, Failures: 0, Errors: 0, Skipped: 2` |
| `evidence\task-10-fix1-step6.txt` | L62 | `[INFO] Tests run: 51, Failures: 0, Errors: 0, Skipped: 0` |
| `evidence\task-10-fix2-step6.txt` | L62 | `[INFO] Tests run: 56, Failures: 0, Errors: 0, Skipped: 0` |
| `evidence\2026-09-20-role-agent-output-quality-acceptance.md` | L764 | `[INFO] Tests run: 51, Failures: 0, Errors: 0, Skipped: 0` |
| `evidence\2026-09-20-role-agent-output-quality-acceptance.md` | L780 | `[WARNING] Tests run: 1164, Failures: 0, Errors: 0, Skipped: 11` |

**最新且可交叉验证的后端全量结果（1164）** 的上下文（`2026-09-20-role-agent-output-quality-acceptance.md` L778-786，逐字）：

```
MAVEN_EXIT=0
[WARNING] Tests run: 1164, Failures: 0, Errors: 0, Skipped: 11
[INFO] BUILD SUCCESS
```
> 已知 flaky 的 `AgentGraphAsyncExecutorHandoffTest.aSubmissionThatLosesThePermitReleaseRaceIsRetriedInsteadOfFailed` 本轮**没有红**（`Failures: 0`、`Errors: 0`），因此无需复跑，也未修改该文件。
> `Skipped: 11` = 基线 9 + Task 3 新增的两个 opt-in MySQL 用例（§8.1 已让它们真跑并通过）。

**真实 MySQL opt-in 组真正执行（Skipped: 0）的证据**（同文件 L759-766，逐字）：

```
MAVEN_EXIT=0
[INFO] Tests run: 5,  Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 1.939 s -- in com.jiakao.ydt.agent.role.facts.RoleAgentFactMapperMySqlIntegrationTest
[INFO] Tests run: 21, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.872 s -- in com.jiakao.ydt.agent.role.facts.RoleAgentFactReaderTest
[INFO] Tests run: 25, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.080 s -- in com.jiakao.ydt.agent.role.facts.RoleAgentScopeSqlContractTest
[INFO] Tests run: 51, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

**前端全量（Vitest）证据**（同文件 L796-802，逐字）：

```
VITEST_EXIT=0
 Test Files  54 passed (54)
      Tests  688 passed (688)
   Duration  27.01s
```

**行内记录（非 Surefire 格式）**：`evidence\2026-09-20-structural-mask-table-rows-only.md` L43（逐字）：

```
- 全量：**Tests run: 1069, Failures: 0, Errors: 0, Skipped: 8 + BUILD SUCCESS**（基线 1065 + 新增 4）。
```

#### RED / FAILURE 证据（必须如实并列，不能只报通过数）

| 文件 | 行号 | 逐字行 |
|---|---|---|
| `evidence\task-10-red-b-legacy-contract.txt` | L1 | `[ERROR] Tests run: 15, Failures: 11, Errors: 0, Skipped: 0, Time elapsed: 0.207 s <<< FAILURE! -- in com.jiakao.ydt.agent.graph.FinalAuthorTrustedDataVerifierTest` |
| `evidence\task-10-green-focused.txt` | L1 | `[ERROR] Tests run: 7, Failures: 1, Errors: 0, Skipped: 0, Time elapsed: 0.300 s <<< FAILURE! -- in com.jiakao.ydt.agent.graph.NarrativeFormatterFieldVerificationTest` |
| `evidence\2026-09-16-agent-supervisor-graph-task14-m4-gate.txt` | L13 | `[ERROR] Tests run: 7, Failures: 4, Errors: 1, Skipped: 0 -- in PlaceholderGraphAcceptanceTest` |
| `evidence\task-10-fix1-red.txt` | L79 | `[INFO] BUILD FAILURE` |
| `evidence\task-10-fix2-red.txt` | L84 | `[INFO] BUILD FAILURE` |
| `evidence\task-10-red-a-compile.txt` | L1-3 | `[ERROR] COMPILATION ERROR :` … `找不到符号 / 符号: 类 AgentGraphResultAssembler` |

#### 全量数字时间线（供报告做"收敛过程"叙述）

| 日期/来源 | 后端 Tests run | Skipped | 结论 |
|---|---|---|---|
| 2026-09-16 baseline | 631 | 2 | BUILD SUCCESS |
| 2026-09-16 finaltest / fulltest-plain | 632 | 2 | BUILD SUCCESS |
| 2026-09-16 task4-tdd | 678 | 2 | BUILD SUCCESS |
| 2026-09-16 task8-full | 784 | 2 | BUILD SUCCESS |
| 2026-09-17 task-10 | 846 | 3 | BUILD SUCCESS |
| 2026-09-17 task-10 fix1 | 858 | 3 | BUILD SUCCESS |
| 2026-09-17 task-10 fix2 | 863 | 3 | BUILD SUCCESS |
| 2026-09-20 structural-mask（行内引用） | 1069 | 8 | BUILD SUCCESS |
| 2026-09-20 output-quality §8.2 | **1164** | 11 | BUILD SUCCESS |
| final-acceptance.md（行内引用，无原始日志） | 1098 | 9 | BUILD SUCCESS |

**该表说明**：不同任务是不同时间点、不同工作树/分支上的运行，`Tests run` 单调增长对应测试资产持续新增；`final-acceptance.md` 的 1098 与 1164 不是同一基线，报告中应标注各自出处，不可取其一作为"当前唯一数字"。

---

## 4. 构建 / 运行配置中与测试相关的内容

### 4.1 `springboot\pom.xml`（共 236 行）—— Surefire 配置

完整的 surefire 段（逐字，`springboot\pom.xml` 尾部）：

```xml
<plugin>
    <groupId>org.apache.maven.plugins</groupId>
    <artifactId>maven-surefire-plugin</artifactId>
    <configuration>
        <!-- 受限沙箱禁止命名管道，Mockito 内联 mock maker 无法通过外部进程 self-attach；
             允许同 JVM 自附加，使 forked 测试 JVM 正常工作 -->
        <argLine>-Djdk.attach.allowAttachSelf=true</argLine>
    </configuration>
</plugin>
```

**要点（写进报告时可强调的工程细节）：**

- **没有** `<includes>` / `<excludes>` / `<skipTests>` / `<systemPropertyVariables>` / `<profiles>` 形式的测试配置——只有一条 `argLine`。
- `-Djdk.attach.allowAttachSelf=true` 是**为了让 Mockito inline mock maker 在 forked 测试 JVM 中工作**：受限沙箱禁止命名管道，Mockito 无法通过外部进程 self-attach，因此允许同 JVM 自附加。这是一个可写进报告的环境适配点。
- 测试相关基础属性：`<java.version>17</java.version>`（L21）；项目坐标 `com.jiakao:jiakao-ydt-server`，版本 `1.0.0`，打包 `jar`（来自日志 L3-6）。
- 明确的测试范围控制是通过**环境变量 + JUnit 条件注解**实现的（见 §1.3），而**不是**通过 Maven profile 或 surefire exclude。
- `GraphDependencyContractTest` 还会断言 pom 依赖形状（使用 DashScope starter、禁用 MCP 制品），即 **pom 本身也在测试覆盖范围内**。

### 4.2 `vue\vite.config.js` —— `test` 块

完整 `test` 块（逐字）：

```js
test: {
  environment: 'jsdom',
  globals: true,
  clearMocks: true,
  exclude: ['e2e/**', '**/node_modules/**', '**/dist/**'],
  server: {
    deps: {
      inline: ['element-plus'],
    },
  },
},
```

**要点：**

- `environment: 'jsdom'` —— 组件测试在 DOM 环境运行。
- `globals: true` —— `describe/it/expect` 全局可用（这也是全仓统一写 `it(` 而非 `test(` 的原因之一）。
- `clearMocks: true` —— 每个用例前自动清 mock，避免跨用例污染。
- `exclude: ['e2e/**', ...]` —— **明确把 E2E 排除在 Vitest 之外**，E2E 由 Playwright 单独跑（`npm run test:e2e`）。这是单元与 E2E 分工的配置依据。
- `server.deps.inline: ['element-plus']` —— 强制内联 element-plus，避免其 ESM/CJS 双包导致组件测试解析失败。
- 同一文件还定义了 `resolve.alias['@'] -> ./src` 与全局 SCSS 注入（`@use "@/assets/css/index.scss" as *;`），测试与运行时共用该解析与样式上下文。

### 4.3 其它与测试相关的运行配置

- `vue\playwright.config.js`：见 §2.2（`testDir: './e2e'`、`webServer` 自动起 `npm run dev`、`reuseExistingServer: true`）。
- 不存在 `springboot\src\test\resources\application-test.yml` 之类的 profile 配置；测试资源只有 `agent-graphs-test.yml`（§1.3 f）。
- **不存在** `jest.config.*`、`vitest.config.*`（测试配置内联在 `vite.config.js`）、`.github\workflows\*`（**未检测到 CI 配置文件**——测试均为人工在本机执行，证据即落地日志文件）。

---

## 5. 明确不存在 / 未验证的项（避免报告虚构）

1. **`@Disabled` 注解：0 处。** 全量搜索测试目录未命中。
2. **`@Tag`、`@ActiveProfiles`、`@EnabledIfSystemProperty`、`@EnabledOnOs`、`@DisabledIf`：0 处。**
3. **`@RepeatedTest`：0 处。**
4. **真实 Redis 测试：不存在**（`RedisCacheBehaviorTest` 反而断言核心页面不需要 Redis）。
5. **真实 Milvus 测试：不存在**（Milvus 相关测试均为 SDK 契约/懒加载/失败降级断言，用 mock 抛异常模拟不可用）。
6. **真实 MySQL 测试：存在但默认跳过**，仅 `RoleAgentFactMapperMySqlIntegrationTest`（需 `ROLE_AGENT_IT_JDBC_URL` / `ROLE_AGENT_IT_USERNAME` / `ROLE_AGENT_IT_PASSWORD`）。
7. **真实 DashScope 测试：存在但默认跳过**，仅 `RealDashScopeGraphAcceptanceTest`（需 `RUN_REAL_DASHSCOPE_TESTS=true` 且 `DASHSCOPE_API_KEY` 非空）。
8. **CI 配置文件：未检测到**（未见 `.github\workflows\` 等）。
9. **前端 `test(` 写法：0 处**；全部为 `it(`。
10. **`vue\playwright.config.js` 中未配置 `projects`（多浏览器矩阵）**，只有单份 `use` 配置。
11. **`final-acceptance.md` 声称的 1098/676 在 evidence 目录内没有对应的原始日志文件**——只能作为"文档中的自述数字"引用，不能声称有原始日志支撑。
12. **`docs\superpowers\evidence\2026-09-16-agent-supervisor-graph-m1-api.txt` 与 `...task3-prompt-verbatim.txt` 不是测试日志**（前者是 API/jar 核验，后者是提示词逐字比对），引用时不要当作测试运行证据。
13. **`task-10-green-focused.txt` 是失败日志**（1 failure），不可作为"Task 10 全绿"的证据；全绿证据是 `task-10-fix2-full-suite.txt`（863 / 0 / 0 / 3）。

---

## 6. 建议在「系统实现与测试」章节中使用的核心数字（均已实测）

| 指标 | 数字 | 出处 |
|---|---|---|
| 后端测试源文件 | 128 | 本次静态清点 |
| 后端 `@Test` | 1139 | 本次静态清点 |
| 后端 `@ParameterizedTest` | 9（4 个类） | 本次静态清点 |
| 后端包分组 | 26 | 本次静态清点 |
| 后端最新全量执行结果 | **Tests run: 1164, Failures: 0, Errors: 0, Skipped: 11, BUILD SUCCESS** | `docs\superpowers\evidence\2026-09-20-role-agent-output-quality-acceptance.md:780` |
| 后端全量最早基线 | Tests run: 631, Failures: 0, Errors: 0, Skipped: 2, BUILD SUCCESS | `docs\superpowers\evidence\2026-09-16-agent-supervisor-graph-baseline.txt:627` |
| 后端测试增长 | 631 → 1164（+533） | 上两行相减 |
| 默认外依赖跳过 | Skipped: 11（9 基线 + 2 opt-in MySQL） | 同 1164 出处 L786 |
| 前端单元测试文件 | 54 | 本次静态清点 |
| 前端 `it(` | 638 | 本次静态清点 |
| 前端实际执行结果 | Test Files 54 passed (54) / Tests 688 passed (688) | `docs\superpowers\evidence\2026-09-20-role-agent-output-quality-acceptance.md:797-798` |
| 前端 E2E | 3 spec / 7 test() | 本次静态清点 |
| 测试证据文件 | evidence 28 + reports 5 | 本次静态清点 |
