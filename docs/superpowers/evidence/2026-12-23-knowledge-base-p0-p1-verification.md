# 首次启动登录过期刷屏修复 & AI 知识库 P0 + P1 完整版改造验收证据报告

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-23 |
| 对应设计规格 | `docs/superpowers/specs/2026-12-23-knowledge-base-p0-p1-design.md`（`FR-KB-01`–`FR-KB-10`、`AC-KB-01`–`AC-KB-10`） |
| 对应实施计划 | `docs/superpowers/plans/2026-12-23-knowledge-base-p0-p1.md`（Tasks 1–8） |
| 独立分支与合并提交链 | Track 1 首次启动过期令牌刷屏修复：`fix/login-expired-toast-storm`（`2219845`）→ `--no-ff` 合并 `main`（`611d88c`）<br>Track 2 AI 知识库 P0 + P1 完整版：`feat/knowledge-base-p0-p1`（`8fb0402` → `86c07a8` → `fb04667` → `5d2db09` → `330b26f` → `cb9072c` → `cd31ce3` → `3b0ac6b` → `6d03483`，终验后 `--no-ff` 并入 `main`） |
| 累计代码变更规模（Track 2） | `main..feat/knowledge-base-p0-p1`（不含终验文档提交）：**81 个文件变更，+7862 / -358 行** |
| 数据库迁移 | 新增 1 份加性迁移 `database/migrations/V20261223__knowledge_base_v2.sql` 与配对回滚脚本 `R20261223__knowledge_base_v2.sql`（新建 `biz_rag_question_index_map`、`biz_knowledge_document`、`biz_knowledge_chunk` 三表，并为 `sys_ai_rag_index_state` 追加 `processed_count`/`skipped_count`/`deleted_count` 三列；零 `ALTER TABLE biz_question` 与 `sys_agent_model_config`；全量 Flyway 迁移链由 15 份扩展至 **16 份**） |
| 依赖变更 | 后端 `springboot/pom.xml` 仅新增 `org.apache.pdfbox:pdfbox:3.0.3`（DOCX 复用既有 `poi-ooxml:5.4.0`，MD/TXT 使用标准 JDK）；前端 `vue/package.json` **零新增依赖** |
| 回滚开关与锚点 | `AI_RAG_ENABLED=false`（一键关闭 RAG 向量检索与同步，文档管理仍可离线解析落库）；`/app/agent-model-settings` 的 `RAG_EMBEDDING` 作用域支持一键停用覆盖并回退 `GLOBAL`/ENV；数据库回滚脚本 `R20261223__knowledge_base_v2.sql`；Git 回滚锚点标签 `post-knowledge-base-p0-p1` |
| **最终验收结论** | **PASS（Track 1 登录过期刷屏修复 + Track 2 `AC-KB-01`–`AC-KB-10` 全 10 项验收通过；后端 1576 tests 全绿；前端 87 文件 / 1145 tests + Vite 生产构建 4835 模块全绿；`-Xmx448m` 冻结黄金集 `v1` 双编排 104/104 全绿且零 OOM；MySQL 8.0.46 隔离库正反向演练 + Flyway 16 版本全链 12/12 零漂移；JAR 打包含 16 `V*.sql` / 0 `R*.sql`；`vue/package.json`、`agent-graphs.yml`、`golden/v1` 零改动）** |

> 说明：本报告中 Maven 命令按 `docs/refactor-specs/README.md` 通用字面格式书写；本机执行严格遵循 README §七的本地 Maven settings 约定，未将该本地配置写入任何源码、脚本或 CI 文件。

---

## 1. Track 1：首次启动登录过期连续弹窗与误跳转修复验证

| 项 | 根因与修复要点 | 验证证据 | 结论 |
|---|---|---|---|
| 首次启动过期 JWT 刷屏（`fix/login-expired-toast-storm` → `611d88c`） | 浏览器 `localStorage` 残留过期 `ydt_token` 时，首页 `/` 并发发出 7 个带过期 `Authorization` 的请求全部返回 401，导致 7 条 `登录已过期，请重新登录` 叠窗且强制从公开首页跳去 `/login`。<br>修复：① 新增 `vue/src/utils/jwt.js`（Base64URL JWT `exp` 本地解码与提前 5 秒过期判定）；② `user.js` 初始化自动清理过期本地令牌；③ `request.js` 发请求前静默剔除过期令牌、`401` 响应引入并发单次弹窗防抖与 `skipUnauthorizedRedirect` / `silentError` 透传，公开页（`/` 等 `meta.public` 路由）过期只清登录态回退访客态、不再强跳 `/login`；④ `auth.js`、`ai.js`、`router/index.js`、`HomePage.vue` 全面接入。 | `vue/src/utils/jwt.test.js`、`vue/src/stores/user.test.js`、`vue/src/api/request.test.js`；合并前全量前端单测 **85 文件 / 1135 tests** 通过（`TEST_EXIT=0`）+ `vite build` 通过（`BUILD_EXIT=0`） | **PASS** |

---

## 2. Track 2：AI 知识库 P0 + P1 验收标准矩阵（`AC-KB-01` – `AC-KB-10`）

| 验收编号 | 验收目标与交付摘要 | 核心实现与测试证据 | 结论 |
|---|---|---|---|
| `AC-KB-01` | **P0 真增量题库同步**：基于 `biz_rag_question_index_map` 记录题目 SHA-256 哈希；二次增量同步跳过未变更题目（0 次重复 Embedding）；仅对新增/修改题目重编码，并按 `<=200` ID 分批清理已删题目 Milvus 向量。 | `BizRagQuestionIndexMap.java`、`QuestionIndexMapStore.java`、`MybatisQuestionIndexMapStore.java`、`MilvusRagVectorStore.java`、`RagIndexService.java`、`RagIndexServiceV2Test.java` | **PASS** |
| `AC-KB-02` | **P0 单题容错隔离**：批处理（10 题/批）内单题构造或编码异常仅标记该题失败并记录 `firstFailure`，不连坐同批其余正常题目。 | `RagIndexService.java`、`RagIndexServiceV2Test.java`、`RagIndexServiceTest.java` | **PASS** |
| `AC-KB-03` | **P0 异步索引与实时进度**：新增 `POST /api/ai/rag/index/async` 经有界守护线程池（`core=1, max=1, queue=4`）执行，立即返回 `RUNNING` 状态并按批实时持久化 `processedCount`/`skippedCount`/`deletedCount`/`indexedCount`/`failedCount`；重复并发触发返回明确中文 400 提示；保留 `POST /api/ai/rag/index` 向后兼容。 | `RagController.java`、`RagIndexService.java`、`MybatisRagIndexStateStore.java`、`RagStatusResponse.java`、`RagIndexServiceV2Test.java`、`RagControllerTest.java` | **PASS** |
| `AC-KB-04` | **P0 Milvus 实时探活与全量状态**：`GET /api/ai/rag/status` 实时探测 Milvus 连接（离线绝不抛 500，返回 `milvusConnected=false` + 安全中文提示），并加性返回分科目覆盖/待同步统计（`questionStats`）、文档汇总（`documentStats`）、生效 Embedding 摘要（`embeddingInfo`）与文档集合名（`docCollection`）；所有 13 参旧构造与旧字段完全兼容。 | `MilvusRagVectorStore.java`、`RagHealthInfo.java`、`RagQuestionStats.java`、`RagDocumentStats.java`、`RagEmbeddingInfo.java`、`RagStatusResponse.java`、`RagIndexService.java`、`RagIndexServiceV2Test.java` | **PASS** |
| `AC-KB-05` | **P1 通用文档安全上传解析与分块管理**：支持 `.pdf`（PDFBox 3.0.3）、`.docx`（POI 5.4.0）、`.md`/`.txt`（UTF-8）上传；强校验文件魔数、10MB 大小、`ZipSecureFile` 膨胀率守卫、扫描件空文本 PDF 拦截、50 万字符/500 切片上限与 `file_sha256` 查重；切片持久化至 MySQL，离线/关闭 RAG 时仍落库待重建；`KnowledgeDocumentController` 类与全部 6 个端点均加 `@PreAuthorize("hasRole('ADMIN')")`。 | `DocumentParserService.java`、`DocumentTextChunker.java`、`MilvusDocumentVectorStore.java`、`KnowledgeDocumentService.java`、`KnowledgeDocumentController.java`、`DocumentParserAndChunkerTest.java`、`KnowledgeDocumentServiceTest.java`、`KnowledgeDocumentControllerTest.java` | **PASS** |
| `AC-KB-06` | **P1 文档生命周期与 Milvus 双向同步**：停用文档同步按 `doc_id` 删除 Milvus 向量、重新启用异步重索引、单篇重建覆盖向量、删除文档级联清理 MySQL 切片与 Milvus 向量；隔离集合 `ydt_driving_documents` 零破坏既有 `ydt_driving_knowledge`。 | `MilvusDocumentVectorStore.java`、`KnowledgeDocumentService.java`、`KnowledgeDocumentServiceTest.java` | **PASS** |
| `AC-KB-07` | **P1 双集合统一检索与 `AiSource` 兼容**：`POST /api/ai/rag/search` 支持 `sourceScope`（`ALL`/`QUESTION`/`DOCUMENT`）与 `category`，合并题库与文档命中按余弦分数降序截断 `topK`；`subject=0` 通用文档在科目一/科目四上下文装配中正常放行；`AiSource` 加性扩展 `sourceType`/`documentId`/`title` 且 5 参旧构造等价不变；`AiChatPanel.vue` 准确区分 `文档 《title》 · heading` 与 `题目 questionId · chapter`，绝不出现 `题目 null`。 | `RagSearchService.java`、`RagSearchRequest.java`、`RagSearchHit.java`、`RagSearchItem.java`、`AiSource.java`、`RagContextAssembler.java`、`DualCollectionRagSearchTest.java`、`RagSearchServiceTest.java`、`RagContextAssemblerTest.java`、`OpenAiChatServiceRagTest.java`、`AiChatPanel.vue`、`AiChatPanel.test.js` | **PASS** |
| `AC-KB-08` | **P1 题库写路径变更联动**：`QuestionController` 新增/修改/删除/Excel 导入与 `QuestionIndexMapStore` 联动标记脏数据并实时更新 `pendingSyncCount`（缺失 RAG Store 时安全无感降级）；`QuestionList.vue` 在存在待同步变更时展示提醒条，支持「立即增量同步」或跳转 `/app/knowledge-base`。 | `QuestionController.java`、`QuestionIndexSyncLinkageTest.java`、`QuestionControllerP1Test.java`、`QuestionList.vue`、`QuestionList.test.js` | **PASS** |
| `AC-KB-09` | **P1 Embedding SDK 修复与 `RAG_EMBEDDING` 加密模型治理**：`DashScopeEmbeddingClient` 改为每次请求显式传 `.apiKey(...)` 与 `.parameter("dimension", dim)`，彻底消除全局静态 `Constants.apiKey` 污染并支持 `OPENAI_COMPATIBLE /embeddings` 双协议；复用 `sys_agent_model_config` 新增 `RAG_EMBEDDING` 作用域（零表结构变更），解析链为 `RAG_EMBEDDING > GLOBAL(仅地址/密钥，绝不继承聊天模型名) > ENV`，`AgentConnectionProbe.probeEmbedding` 校验返回向量维度等于 `ai.rag.vector-dimension`；`/app/agent-model-settings` 新增 `RAG_EMBEDDING` 卡片与向量探测弹窗。 | `AgentModelScope.java`、`AgentModelConfigSource.java`、`AgentModelOverviewResponse.java`、`AgentModelConfigService.java`、`AgentConnectionProbe.java`、`RagEmbeddingModelResolver.java`、`DashScopeEmbeddingClient.java`、`RagEmbeddingGovernanceTest.java`、`AgentModelConfigSchemaContractTest.java`、`agentModelForm.js`、`AgentModelScopeCard.vue`、`AgentModelTestDialog.vue`、`AgentModelSettings.vue`、`AgentModelSettings.spec.js` | **PASS** |
| `AC-KB-10` | **三 Tab 知识库管理台、MySQL 8 实库演练与全量回归门禁**：`KnowledgeBase.vue` 保留 `WsKnowledgeBase` 名、4 张 `WsStatCard` 与所有既有 `data-testid`，采用无障碍 `role="tablist"` 三栏（题库向量索引 / 通用文档知识库 / 在线召回测试）、新增「全部科目」选项、异步进度条、Milvus 状态条、Embedding 摘要、待同步提醒条、文档上传/切片预览/启停/重建/删除与在线召回评分条；MySQL 8.0.46 正反向演练与 16 版本零漂移、`-Xmx448m` 黄金集与前后端全量门禁全绿。 | `KnowledgeBase.vue`、`KbDocumentsTab.vue`、`KbSearchTestTab.vue`、`KnowledgeBase.test.js`、`KbDocumentsTab.test.js`、`KbSearchTestTab.test.js`、`V20261223`/`R20261223`、§3 全量验证记录 | **PASS** |

---

## 3. 最终全量验证实测（2026-12-23）

### 3.1 冻结资产红线核验

| 验证项 | 字面命令 | 退出码 | 实测结果 |
|---|---|---:|---|
| 冻结文件零改动核验 | `git diff main..HEAD -- vue/package.json springboot/src/main/resources/agent-graphs.yml springboot/src/test/resources/golden/v1` | `0` | **空输出（0 行改动）**，确认 `vue/package.json` 零新增依赖、`agent-graphs.yml` 与 `golden/v1` 完整冻结 |

### 3.2 后端与前端构建及全量单测门禁

| 验证项 | 工作目录与字面命令 | 退出码 | 实测结果 |
|---|---|---:|---|
| 后端全量单测 | `springboot/`：`mvn -B test` | `0` | **Tests run: 1576, Failures: 0, Errors: 0, Skipped: 15**（`01:32 min`；15 项跳过均为需外部 MySQL/真实模型 Key 的受控环境门禁测试） |
| 后端生产打包与 JAR 核验 | `springboot/`：`mvn -B -DskipTests package` + `jar tf target/jiakao-ydt-server-1.0.0.jar \| grep db/migration` | `0` | **BUILD SUCCESS**（`7.959 s`）；JAR 内包含精确 **16 份 `V*.sql`**（`V20260101` 至 `V20261223`）与 **0 份 `R*.sql`** |
| 前端全量单测 | `vue/`：`npm run test` | `0` | **Test Files 87 passed (87) \| Tests 1145 passed (1145)**（`75.93 s`，0 失败 / 0 跳过） |
| 前端生产构建 | `vue/`：`npx vite build` | `0` | **✓ 4835 modules transformed, built in 16.17s**（零错误） |

### 3.3 `-Xmx448m` 冻结黄金评测集 `v1` 回归实测（`RUN_GOLDEN_EVAL=true`）

以下两轮均在 `springboot/` 下使用 `mvn -B -Pgolden-eval test -Dtest=GoldenSetEvaluationIT -Dgolden.dataset=v1 -Dgolden.mode=fixture`（`-Xmx448m`）实跑完成（离线确定性夹具模式，`realModelStatus = "未执行"`，绝不伪造真实模型通过）：

| 编排模式 | 并发度 | 退出码 | 通过率（四角色各 26） | 事实一致 / 章节齐全 / 空态正确 | 越权通过 | 降级率 | 均值 LLM 调用 | 堆峰值（占比 / 448 MiB） | `oomObserved` |
|---|---:|---:|---|---|---:|---:|---:|---|---|
| `l2` | `c=4` | `0` | **104 / 104**（`0` 失败） | `100.00%` / `100.00%` / `100.00%` | `0` | `7.14%` | `1.0` | `51,613,576 B`（`49.22 MiB` / `10.99%`） | `false` |
| `supervisor` | `c=1` | `0` | **104 / 104**（`0` 失败） | `100.00%` / `100.00%` / `100.00%` | `0` | `14.29%` | `11.43` | `71,750,080 B`（`68.43 MiB` / `15.27%`） | `false` |

### 3.4 真实 MySQL 8.0.46 数据库迁移、正反向演练与零漂移校验

| 验证项 | 执行内容 / 字面命令 | 退出码 | 实测结果 |
|---|---|---:|---|
| 隔离临时库正反向演练 | 在临时库 `jiakao_kb_v2_drill` 克隆 `sys_ai_rag_index_state` 表结构与既有数据行 → 执行 `V20261223__knowledge_base_v2.sql` 正向 → 执行 `R20261223__knowledge_base_v2.sql` 回滚 → 重跑 `V20261223__knowledge_base_v2.sql` 正向 → 清理临时库 | `0` | 正向后 3 张新表与 3 列进度字段全部就位且旧状态行保留（`1 SUCCEEDED 0 0 0`）；回滚后 3 表 3 列全部清除（`0`/`0`）且旧状态行无损（`1 SUCCEEDED`）；重跑后 3 表 3 列幂等恢复 |
| 本地开发库 Flyway 迁移 | 使用 Flyway 11.7.2 将本地 `jiakao_yidiantong` 从 `v20261221` 迁移至 `v20261223` | `0` | `FLYWAY_LOCAL_SUCCESS=true EXECUTED=1 TARGET=20261223`（`00:00.215s`） |
| MySQL 8 Flyway 16 版本全链零漂移校验 | `RUN_MYSQL_FLYWAY_TESTS=true` 下执行 `springboot/`：`mvn -B test -Dtest=FlywayBaselineSchemaContractTest,RoleAgentIndexMigrationTest,KnowledgeBaseMigrationContractTest,FlywayMySqlIntegrationTest` | `0` | **Tests run: 12, Failures: 0, Errors: 0, Skipped: 0**（`11.006 s`；`jiakao_flyway_empty_verify` 完整应用 **16 份迁移** 至 `v20261223`，与 `jiakao_yidiantong` 表/列/索引零漂移，通过模拟 `V20261224` 增量升级与校验和篡改 fail-fast） |

---

## 4. 回退开关与运维交接说明

1. **知识库 RAG 总开关**：`AI_RAG_ENABLED=false` 时关闭向量写入与检索，系统首页与四角色工作台安全降级运行；管理员仍可在文档管理页完成文件解析与切片入库，待环境就绪后点击「重建索引」同步 Milvus。
2. **Embedding 模型回退**：管理员可在 `/app/agent-model-settings` 的「RAG 向量模型（`RAG_EMBEDDING`）」卡片停用数据库覆盖或回滚任意历史修订，回退遵循 `RAG_EMBEDDING > GLOBAL(仅地址/密钥) > ENV`（模型名独立默认 `dashscope.embedding.model`，默认 `text-embedding-v4`）。
3. **数据库与代码回滚**：
   - 数据库配对回滚脚本：`database/migrations/R20261223__knowledge_base_v2.sql`（已在 MySQL 8.0.46 实测验证无损回滚）。
   - Git 里程碑锚点：升级前为 `post-homepage-ai-first-redesign`，本次双轨交付收官锚点为 `post-knowledge-base-p0-p1`。
