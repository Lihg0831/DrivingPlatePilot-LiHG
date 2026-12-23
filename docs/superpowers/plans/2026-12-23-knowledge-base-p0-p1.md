# AI 知识库 P0 + P1 完整版改造实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 将 AI 知识库升级为真增量异步可观测的题库向量引擎 + 支持 PDF/DOCX/MD/TXT 上传解析分块管理与统一检索的双集合文档知识库，并打通题库变更联动与 `RAG_EMBEDDING` 加密模型治理。

**Architecture:** 在保留 `ydt_driving_knowledge` Milvus 集合零破坏的前提下新增 `ydt_driving_documents` 集合与 3 张增量业务表（`biz_rag_question_index_map`、`biz_knowledge_document`、`biz_knowledge_chunk`），通过有界后台线程池驱动真增量题库同步与文档异步切片索引，复用 `sys_agent_model_config` 新增 `RAG_EMBEDDING` 作用域统一管理 Embedding 双协议与连通探测，并将管理台升级为三 Tab 工作台（题库索引 / 通用文档 / 在线召回测试）。

**Tech Stack:** Java 17, Spring Boot 3.5.16, MyBatis-Plus 3.5.6, Flyway 11.7.2 (MySQL 8), Milvus Java SDK 2.6.10, DashScope SDK 2.17.0, Apache POI 5.4.0, Apache PDFBox 3.0.3, Vue 3 + Vite 5 + Vitest + Tailwind/shadcn-vue。

**Spec:** `docs/superpowers/specs/2026-12-23-knowledge-base-p0-p1-design.md`

## Global Constraints

- 所有数据库迁移必须 additive-only，同步提供 `V20261223` 正向与 `R20261223` 回滚脚本，并在真实 MySQL 8 隔离库执行正反向演练与零漂移校验。
- 既有 Milvus 集合 `ydt_driving_knowledge` Schema 与全部既有构造器/DTO（`RagController`、`RagIndexService`、`RagSearchService`、`RagStatusResponse`、`RagSearchRequest`、`AiSource`、`AgentModelOverviewResponse`）保持 100% 向后兼容。
- 严禁泄露任何 API Key、Milvus 凭据、内网主机地址或完整 Prompt 到响应/日志/轨迹；`DashScopeEmbeddingClient` 严禁再写全局静态 `Constants.apiKey`。
- 后端仅新增 `org.apache.pdfbox:pdfbox:3.0.3`；前端 `vue/package.json` 零新增依赖；不修改冻结资产（`golden/v1`、`agent-graphs.yml`）。
- 本机 Maven 命令在 `springboot/` 下使用 `mvn -s ../.tools/maven-settings.xml`（不写入文档/脚本/CI）；前端测试在 `vue/` 下使用 `npm.cmd run test` 与 `npx.cmd vite build`。

## Review Focus

- **伪装扩展名或损坏/扫描 PDF / Zip Bomb 文件上传**：必须通过文件魔数校验、`ZipSecureFile` 膨胀率守卫、空文本扫描 PDF 拦截与 50 万字符/500 切片上限，防止 448MB 堆 OOM 或解析崩溃。
- **单题脏数据连坐整批 & 大题库删除表达式超限**：增量/重建中单题构造异常必须隔离为单题失败而非整批 10 题失败；过期向量清理必须按 `<= 200` ID 分批调用 `deleteByIds`。
- **Milvus 离线或 `AI_RAG_ENABLED=false` 时的管理台行为**：`GET /api/ai/rag/status` 绝不可抛 500，需返回 `milvusConnected=false` + 安全中文提示；文档上传仍允许完成解析切片落库（状态 `UPLOADED`/`FAILED`），避免阻断编辑预览。
- **`RAG_EMBEDDING` 继承 `GLOBAL` 时的模型名隔离**：若 `GLOBAL` 配的是聊天模型 `qwen-plus`，`RAG_EMBEDDING` 未显式覆盖模型名时绝不可错误继承 `qwen-plus`，必须回落到 `dashscope.embedding.model`（默认 `text-embedding-v4`）且连通测试必须校验返回维度等于 `ai.rag.vector-dimension`。
- **文档来源在旧前端/L2 Agent/历史 JSON 中的兼容性**：`AiSource` 新增 `sourceType`/`documentId`/`title` 字段在题库命中时保持与 5 参构造完全等价；`AiChatPanel.vue` 渲染文档来源时不得出现 `题目 null`。

---

### Task 1: Flyway V20261223 迁移、实体/Mapper、配置绑定与 PDFBox 依赖

**Files:**
- Create: `database/migrations/V20261223__knowledge_base_v2.sql`
- Create: `database/migrations/R20261223__knowledge_base_v2.sql`
- Modify: `database/migrations/README.md`
- Modify: `springboot/pom.xml`
- Modify: `springboot/src/main/resources/application.yml`
- Modify: `springboot/src/main/java/com/jiakao/ydt/config/RagProperties.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/entity/SysAiRagIndexState.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/entity/BizRagQuestionIndexMap.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/entity/BizKnowledgeDocument.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/entity/BizKnowledgeChunk.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/mapper/BizRagQuestionIndexMapMapper.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/mapper/BizKnowledgeDocumentMapper.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/mapper/BizKnowledgeChunkMapper.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/database/FlywayMySqlIntegrationTest.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/rag/KnowledgeBaseMigrationContractTest.java`

**Interfaces:**
- Produces: `BizRagQuestionIndexMap`, `BizKnowledgeDocument`, `BizKnowledgeChunk`, 3 MyBatis-Plus mappers, `RagProperties.getDocCollection()` / `getDocument().getChunk().getMaxSize()` / `getOverlap()`.

- [ ] **Step 1: Write failing contract test `KnowledgeBaseMigrationContractTest`** asserting `V20261223`/`R20261223` tables/columns/rollback statements and `RagProperties` chunk & `docCollection` defaults.
- [ ] **Step 2: Run test to verify RED.**
- [ ] **Step 3: Add `pdfbox:3.0.3` to `pom.xml`, create Flyway SQL + rollback + README entry, entities, mappers, `RagProperties` bindings, and update `FlywayMySqlIntegrationTest` target version to `20261223`.**
- [ ] **Step 4: Run `KnowledgeBaseMigrationContractTest` & `FlywayBaselineSchemaContractTest` to verify GREEN.**
- [ ] **Step 5: Commit in Chinese.**

---

### Task 2: P0 真增量题库索引、单题容错、异步执行器与 Milvus 实时状态 (`FR-KB-01`, `FR-KB-02`, `FR-KB-03`)

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/service/QuestionIndexMapStore.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/service/MybatisQuestionIndexMapStore.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/dto/RagHealthInfo.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/dto/RagQuestionStats.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/dto/RagDocumentStats.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/dto/RagEmbeddingInfo.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/rag/service/RagVectorStore.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/rag/service/MilvusRagVectorStore.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/rag/service/RagIndexStateStore.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/rag/service/MybatisRagIndexStateStore.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/rag/dto/RagIndexResponse.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/rag/dto/RagStatusResponse.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/rag/service/RagIndexService.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/controller/RagController.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/rag/RagIndexServiceV2Test.java`

**Interfaces:**
- Produces: `QuestionIndexMapStore` (`findBySubject`, `upsertAll`, `deleteByQuestionIds`, `markDirty`, `summarize`), `RagIndexService.startAsyncIndex(RagIndexRequest)`, `RagVectorStore.checkHealth()`, `POST /api/ai/rag/index/async`.

- [ ] **Step 1: Write failing tests in `RagIndexServiceV2Test`** covering: true incremental skip of unchanged SHA-256 questions, re-embedding only changed questions, batched (`<=200`) deletion of removed question vectors, single bad question isolation within a batch, async execution updating live `processedCount`/`skippedCount`/`deletedCount`, and `status()` reporting Milvus offline gracefully without throwing.
- [ ] **Step 2: Run `RagIndexServiceV2Test` to verify RED.**
- [ ] **Step 3: Implement `QuestionIndexMapStore`, `MilvusRagVectorStore.checkHealth()` & batched delete, extended `RagStatusResponse`/`RagIndexResponse` (keeping legacy constructors), `RagIndexService` v2 + bounded async executor, and `RagController.indexAsync`.**
- [ ] **Step 4: Run `RagIndexServiceV2Test`, `RagIndexServiceTest`, `RagControllerTest`, `MilvusRagVectorStoreTest` to verify GREEN.**
- [ ] **Step 5: Commit in Chinese.**

---

### Task 3: P1-D Embedding SDK 修复与 `RAG_EMBEDDING` 加密模型治理 (`FR-KB-09`)

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/modelconfig/AgentModelScope.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/modelconfig/AgentModelConfigSource.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/modelconfig/dto/AgentModelOverviewResponse.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/modelconfig/AgentModelConfigService.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/modelconfig/AgentConnectionProbe.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/service/RagEmbeddingModelResolver.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/rag/service/DashScopeEmbeddingClient.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/rag/RagEmbeddingGovernanceTest.java`

**Interfaces:**
- Produces: `AgentModelScope.RAG_EMBEDDING`, `RagEmbeddingModelResolver.resolve()` & `describeActive()`, `AgentConnectionProbe.probeEmbedding(provider, baseUrl, modelName, apiKey, expectedDimension)`, per-request DashScope `apiKey` + `dimension` + OpenAI-compatible `/embeddings` client.

- [ ] **Step 1: Write failing tests in `RagEmbeddingGovernanceTest`** verifying: `DashScopeEmbeddingClient` passes explicit `.apiKey()` & `.dimension()` without touching `Constants.apiKey`, OpenAI-compatible `/embeddings` round-trip & dimension check, `RagEmbeddingModelResolver` precedence (`RAG_EMBEDDING > GLOBAL(url/key only, never chat modelName) > ENV`), and `AgentModelConfigService` overview/save/probe for `RAG_EMBEDDING`.
- [ ] **Step 2: Run `RagEmbeddingGovernanceTest` to verify RED.**
- [ ] **Step 3: Implement `AgentModelScope.RAG_EMBEDDING`, `RagEmbeddingModelResolver`, `DashScopeEmbeddingClient` dual-protocol + SDK fix, `AgentConnectionProbe.probeEmbedding`, and `AgentModelConfigService` wiring.**
- [ ] **Step 4: Run `RagEmbeddingGovernanceTest` and all `agent/modelconfig/*Test` + `RagExternalClientLazyInitTest` to verify GREEN.**
- [ ] **Step 5: Commit in Chinese.**

---

### Task 4: P1-A 通用文档安全解析器与结构化滑窗分块器 (`FR-KB-04`, `FR-KB-05`)

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/doc/ParsedDocument.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/doc/DocumentChunkDraft.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/doc/DocumentParserService.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/doc/DocumentTextChunker.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/rag/doc/DocumentParserAndChunkerTest.java`

**Interfaces:**
- Produces: `DocumentParserService.parse(MultipartFile file)` -> `ParsedDocument(fileType, sha256, sections)`, `DocumentTextChunker.chunk(ParsedDocument, int maxSize, int overlap)` -> `List<DocumentChunkDraft>`.

- [ ] **Step 1: Write failing tests in `DocumentParserAndChunkerTest`** covering real in-memory PDF (PDFBox), real in-memory DOCX (POI with paragraph + table), Markdown with `# / ##` headings, UTF-8 TXT with BOM, fake `.pdf` with wrong magic bytes rejected, empty/scanned PDF rejected with Chinese guidance, oversize file/text/chunk caps enforced, and overlap + sentence-boundary preservation.
- [ ] **Step 2: Run `DocumentParserAndChunkerTest` to verify RED.**
- [ ] **Step 3: Implement `DocumentParserService` (magic bytes, `ZipSecureFile`, PDFBox 3.0.3, POI `XWPFDocument`, UTF-8 MD/TXT) and `DocumentTextChunker` (heading-aware, paragraph/sentence split, sliding overlap, SHA-256).**
- [ ] **Step 4: Run `DocumentParserAndChunkerTest` to verify GREEN.**
- [ ] **Step 5: Commit in Chinese.**

---

### Task 5: P1-A/B 双 Collection 向量库、文档管理 API、统一检索与 `AiSource` 兼容 (`FR-KB-05`, `FR-KB-06`, `FR-KB-07`)

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/model/DocumentVectorRecord.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/service/DocumentVectorStore.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/service/MilvusDocumentVectorStore.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/dto/KnowledgeDocumentVO.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/dto/KnowledgeChunkVO.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/service/KnowledgeDocumentService.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/controller/KnowledgeDocumentController.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/rag/dto/RagSearchRequest.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/rag/model/RagSearchHit.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/rag/dto/RagSearchItem.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/rag/service/RagSearchService.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/dto/AiSource.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/rag/service/RagContextAssembler.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/rag/service/RagIndexService.java` (wire live `documentStats` + `embeddingInfo` into `status()`)
- Test: `springboot/src/test/java/com/jiakao/ydt/rag/KnowledgeDocumentServiceTest.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/rag/DualCollectionRagSearchTest.java`

**Interfaces:**
- Produces: `KnowledgeDocumentController` (`/api/ai/rag/documents/**`, ADMIN only), `DocumentVectorStore` (`ydt_driving_documents`), unified `RagSearchService` (`ALL`/`QUESTION`/`DOCUMENT` + `category`), `AiSource` additive `sourceType`/`documentId`/`title`.

- [ ] **Step 1: Write failing tests in `KnowledgeDocumentServiceTest` & `DualCollectionRagSearchTest`** verifying: upload+parse+chunk+async index, duplicate SHA-256 rejection, offline/disabled RAG fallback persistence (`UPLOADED`/`FAILED`), toggle enabled deletes/re-indexes vectors, delete removes vectors+chunks+doc, dual-collection search merges & sorts by score, `sourceScope` & `category` filtering, `subject=0` doc allowed in subject-1/4 context assembly, and legacy 5-arg `AiSource` equality unchanged.
- [ ] **Step 2: Run tests to verify RED.**
- [ ] **Step 3: Implement `MilvusDocumentVectorStore`, `KnowledgeDocumentService`, `KnowledgeDocumentController`, `RagSearchService` merge, `AiSource` & `RagContextAssembler` additive support.**
- [ ] **Step 4: Run all `rag/*Test` and `OpenAiChatServiceRag*Test` + `HomeChatReadRepositoryTest` to verify GREEN.**
- [ ] **Step 5: Commit in Chinese.**

---

### Task 6: P1-C 题库写路径变更联动 (`FR-KB-08`)

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/controller/QuestionController.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/rag/QuestionIndexSyncLinkageTest.java`

**Interfaces:**
- Consumes: `QuestionIndexMapStore` (optional `@Autowired` with backward-compatible 2-arg constructor for unit tests).

- [ ] **Step 1: Write failing tests in `QuestionIndexSyncLinkageTest`** verifying `update` marks question dirty, `delete` keeps orphan/dirty count accurate, and `create`/`importExcel` increments pending sync count without failing when RAG store is absent.
- [ ] **Step 2: Run test to verify RED.**
- [ ] **Step 3: Inject optional `QuestionIndexMapStore` into `QuestionController` and mark dirty on update (and invalidate any cached summary if needed).**
- [ ] **Step 4: Run `QuestionIndexSyncLinkageTest` and all `QuestionController*Test` to verify GREEN.**
- [ ] **Step 5: Commit in Chinese.**

---

### Task 7: 前端全面升级（`KnowledgeBase.vue`、`QuestionList.vue`、`AgentModelSettings.vue`、`AiChatPanel.vue`）(`FR-KB-07`~`FR-KB-10`)

**Files:**
- Modify: `vue/src/api/ai.js`
- Create: `vue/src/components/admin/KbDocumentsTab.vue`
- Create: `vue/src/components/admin/KbSearchTestTab.vue`
- Modify: `vue/src/views/admin/KnowledgeBase.vue`
- Modify: `vue/src/views/admin/QuestionList.vue`
- Modify: `vue/src/views/admin/AgentModelSettings.vue`
- Modify: `vue/src/components/ai/AiChatPanel.vue`
- Test: `vue/src/views/admin/KnowledgeBase.test.js`
- Test: `vue/src/components/admin/KbDocumentsTab.test.js`
- Test: `vue/src/components/admin/KbSearchTestTab.test.js`
- Test: `vue/src/views/admin/QuestionList.test.js`
- Test: `vue/src/views/admin/AgentModelSettings.test.js`
- Test: `vue/src/components/ai/AiChatPanel.test.js`

**Interfaces:**
- Consumes: `/api/ai/rag/status`, `/api/ai/rag/index/async`, `/api/ai/rag/search`, `/api/ai/rag/documents/**`, `/api/admin/ai-agent-models/RAG_EMBEDDING/**`.

- [ ] **Step 1: Write failing frontend tests** covering: KnowledgeBase 3-tab switch + "全部科目" + Milvus health banner + pending-sync banner + async progress bar; KbDocumentsTab upload/list/toggle/chunks drawer/reindex/delete; KbSearchTestTab recall search + score bars; QuestionList pending-sync banner after mutation; AgentModelSettings `RAG_EMBEDDING` card save & test; AiChatPanel rendering `DOCUMENT` sources without `题目 null`.
- [ ] **Step 2: Run targeted Vitest files to verify RED.**
- [ ] **Step 3: Implement `api/ai.js`, `KbDocumentsTab.vue`, `KbSearchTestTab.vue`, and updates to `KnowledgeBase.vue`, `QuestionList.vue`, `AgentModelSettings.vue`, `AiChatPanel.vue`.**
- [ ] **Step 4: Run full `npm.cmd run test` and `npx.cmd vite build` to verify GREEN.**
- [ ] **Step 5: Commit in Chinese.**

---

### Task 8: 全量回归门禁、MySQL 8 Flyway 正反向演练、`-Xmx448m` 黄金集与交接落盘 (`AC-KB-01`~`AC-KB-10`)

**Files:**
- Create: `docs/superpowers/evidence/2026-12-23-knowledge-base-p0-p1-verification.md`
- Modify: `AGENTS.md`
- Modify: `CODEBUDDY.md`

- [ ] **Step 1: Run full backend unit tests (`mvn -s ../.tools/maven-settings.xml -B test`) & package (`mvn -s ../.tools/maven-settings.xml -B -DskipTests package`, verify JAR includes 16 `V*.sql` and 0 `R*.sql`).**
- [ ] **Step 2: Run real MySQL 8 Flyway drill (isolated temp DB `V20261223` forward + `R20261223` rollback + re-forward, apply to local `jiakao_yidiantong`, run `FlywayMySqlIntegrationTest` zero-drift check).**
- [ ] **Step 3: Run `-Xmx448m` frozen golden set v1 (`l2` c=4 & `supervisor` c=1) to verify zero regression & zero OOM.**
- [ ] **Step 4: Run full frontend tests (`npm.cmd run test`) & production build (`npx.cmd vite build`).**
- [ ] **Step 5: Write verification evidence doc, update `AGENTS.md` & `CODEBUDDY.md`, commit, `--no-ff` merge to `main`, tag `post-knowledge-base-p0-p1`, and push `origin`.**
