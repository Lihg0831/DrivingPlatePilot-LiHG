# 驾考直通车 · AI 知识库 P0 + P1 完整版改造设计方案

> 日期：2026-12-23  
> 分支：`feat/knowledge-base-p0-p1`  
> 状态：已确认（Approved — 按 TDD 推进 P0 + P1 全量落地）

---

## 1. 背景、意图与核心目标

### 1.1 现状痛点（代码核实）
当前 AI 知识库（`/app/knowledge-base`）虽已打通 MySQL `biz_question` → DashScope Embedding → Milvus → `RagSearchService` / 首页问答 / 学员与教练 L2 Agent 的基础链路，但存在以下 P0/P1 级短板：

1. **「增量索引」实际是全量重算**：`RagIndexService.index()` 无论 `rebuild` 为 `true`/`false` 都全表 `findAll(subject)` 重新调用 Embedding 并全量 upsert，浪费耗时与费用；`QuestionKnowledgeDocumentBuilder` 虽计算了 `contentHash`（SHA-256），却从未持久化比对。
2. **同步阻塞 + 超时风险 + 无实时进度**：`POST /api/ai/rag/index` 同步阻塞 Servlet 线程（前端硬编码 120s 超时），循环中途不回写进度；前端虽实现了 5s 轮询 `RUNNING` 的逻辑，却无真正的异步执行器支撑。
3. **管理台状态失真与能力缺口**：
   - `KnowledgeBase.vue` 只能选 `科目一` 或 `科目四`，缺少「全部科目」选项；
   - `sys_ai_rag_index_state` 单行覆盖导致切科目后统计失真，且 `/status` 从不探测 Milvus 实时健康与真实向量数；
   - 后端已有 `POST /api/ai/rag/search`，但管理台缺少「在线召回测试」面板。
4. **单题异常连坐整批 & 重建表达式风险**：同批 10 题中只要 1 题校验失败，整批 10 题全部计失败且跳过重建清理；`deleteBySubjectExcept` 拼接超长 `id not in [...]` 存在大题库触发 Milvus 表达式上限的风险。
5. **无法导入通用文档**：目前唯一数据源是 `biz_question`（仅科一/科四客观题），无法上传与索引 PDF / Markdown / TXT / DOCX 文档（如科二/科三练车指南、最新交规条例、本地车管所报考攻略、驾校班型与退费制度）；`application.yml` 中 `rag.document.chunk.*` 是未绑定的死配置。
6. **题库变更与知识库割裂**：管理员在「题库管理」增删改/Excel 导入题目后，知识库无待同步提醒，删除题目后向量长期残留。
7. **Embedding 配置割裂与 SDK 隐患**：`DashScopeEmbeddingClient` 未传递 `.dimension(...)`（修改 `AI_RAG_VECTOR_DIMENSION` 必报维度不匹配），且直接修改全局静态 `Constants.apiKey`；同时与 `/app/agent-model-settings` 加密模型配置体系割裂。

### 1.2 目标（Goals）、非目标（Non-Goals）与反目标（Anti-Goals）

**Goals**
- **G1 真增量、异步可观测的题库索引**：基于 `content_hash` 实现真正增量同步（未变更题目 0 Embedding 调用），支持异步执行与实时进度回写、单题容错隔离、分批精准清理过期向量，并在管理台展示 Milvus 实时连通状态、分科目统计与「全部科目」操作。
- **G2 通用文档上传、分块管理与统一检索**：支持管理员上传 `.pdf` / `.md` / `.txt` / `.docx` 文档，自动安全解析并按配置滑窗分块入库，支持文档列表、分类/科目筛选、切片预览、启停切换、单文档重索引与删除同步清理向量，并与题库证据统一参与首页 AI 问答与 Agent 检索。
- **G3 题库联动与在线召回调试**：题库增删改/Excel 导入后自动更新待同步状态并在「题库管理」与「AI 知识库」给出提醒与一键同步入口；管理台内置「在线召回测试」面板验证命中条文与余弦相似度。
- **G4 Embedding 治理收口**：修复 `dimension` 传参与全局静态 `Constants.apiKey` 污染；将 `RAG_EMBEDDING` 纳入现有 `sys_agent_model_config` AES-256-GCM + Origin 绑定体系，同时支持 `DASHSCOPE_NATIVE` 与 `OPENAI_COMPATIBLE` `/embeddings` 及真实向量维度连通性测试。
- **G5 严格向后兼容与资源守卫**：不破坏现有 Milvus `ydt_driving_knowledge` Schema、不破坏 1548 后端 / 1135 前端既有测试、不修改冻结资产（`golden/v1`、`agent-graphs.yml`），所有任务线程与文档大小均受 `-Xmx448m` 内存预算有界约束。

**Non-Goals**
- 本期不做 OCR（纯扫描图片型 PDF 给出明确中文提示，不引入本地 OCR 引擎）。
- 本期不做 P2 混合检索（BM25 / 稀疏向量 RRF 融合）与重排模型（Reranker），留作后续独立迭代。
- 不拆分独立 RAG 微服务、不引入 Dify / MCP、不在 `deploy/docker-compose.yml` 强制拉起 Milvus（保留 `AI_RAG_ENABLED` 一键开关与懒初始化）。

**Anti-Goals（出现即视为返工）**
- 改动或删除已有 `ydt_driving_knowledge` Milvus collection 字段导致旧向量不可读。
- 在任何响应、日志或异常信息中泄露 `DASHSCOPE_API_KEY`、Milvus 密码、内网主机地址或完整 Prompt。
- 允许未校验的文件路径/超大文档/Zip Bomb 耗尽 448MB JVM 堆内存。
- 破坏 `RagController`、`RagIndexService`、`RagSearchService`、`RagStatusResponse`、`AiSource` 的既有构造器或 JSON 兼容契约。

---

## 2. 备选方案对比与选定结论（Approaches）

### 2.1 Milvus 向量集合架构
| 方案 | 设计 | 优点 | 权衡 / 结论 |
|---|---|---|---|
| **方案 A（推荐）**：双 Collection（`ydt_driving_knowledge` 不变 + 新增 `ydt_driving_documents`） | 既有题库集合零改动；通用文档独占 `ydt_driving_documents`（含 `doc_id`、`chunk_index`、`category`、`subject`、`title`、`content`、`metadata`），`RagSearchService` 按 `sourceScope` 并行/顺序检索后按相似度归并 | 零旧集合迁移风险；题库全量重建绝不会误删上传文档；删除/停用单篇文档只需按 `doc_id == X` 精准清理；天然支持科二/科三/通用（`subject=0/1/2/3/4`） | 一次「全部来源」检索需发 2 次 Milvus search（均在 10–30ms 级，影响极小） |
| **方案 B（舍弃）**：单 Collection 内复用 `ydt_driving_knowledge` | 用 `question_id = 0`、`q_type = 0` 存放文档切片 | 仅 1 次 search | 破坏旧集合语义边界；`deleteBySubjectExcept` 极易误删文档；无法原生按 `doc_id` 索引过滤 |

### 2.2 上传文档内容持久化
| 方案 | 设计 | 优点 | 权衡 / 结论 |
|---|---|---|---|
| **方案 A（推荐）**：解析切块后将纯文本切片存入 MySQL `biz_knowledge_chunk`，不落盘原始二进制文件 | 上传时流式校验并解析为结构化切片落库，随后异步向量化写入 Milvus | 适配 Docker/无状态部署，容器重启不丢数据；管理台直接预览切片；停用→重新启用或切换 Embedding 模型时可直接从 MySQL 切片一键重建向量，无需重新上传 | 不提供「下载原 PDF」功能（当前知识库管理台无需原件下载） |
| **方案 B（舍弃）**：本地文件系统保存原文件 | 上传落盘至 `uploads/` | 可下载原件 | 容器/多实例易丢文件，且需额外清理孤儿文件与路径穿越防护 |

### 2.3 题库待同步变更追踪
| 方案 | 设计 | 优点 | 权衡 / 结论 |
|---|---|---|---|
| **方案 A（推荐）**：独立映射表 `biz_rag_question_index_map`（`question_id`、`subject`、`content_hash`、`vector_id`、`dirty`）+ `QuestionController` 写路径标记 `dirty=1` | 不修改 `biz_question` 表结构；状态接口通过 3 条走索引的轻量 SQL 汇总待新增/待更新/待删除数；实际增量索引仍逐题校验 SHA-256 兜底捕捉手工改库 | 零锁表、零 `ALTER biz_question`；状态查询毫秒级；同时防漏判 | 需在 `QuestionController` 注入轻量通知器（低耦合事件/组件） |
| **方案 B（舍弃）**：`ALTER TABLE biz_question ADD update_time` | 靠时间戳增量扫描 | 少一张映射表 | 无法识别物理删除的题目，仍需额外表记录已索引 ID |

---

## 3. 需求清单（FR）与验收标准（AC）

| FR ID | 需求摘要 | 对应 AC ID |
|---|---|---|
| `FR-KB-01` | **真增量题库索引与单题容错**：引入 `biz_rag_question_index_map`，`rebuild=false` 时跳过 SHA-256 未变更题目、仅向量化新增/修改题并分批（每批 <=200 ID）删除已删题目向量；`rebuild=true` 时单题构建/校验失败不连坐同批其它题目。 | `AC-KB-01` |
| `FR-KB-02` | **异步索引任务与实时进度**：新增有界后台执行器与 `POST /api/ai/rag/index/async`（返回 `RUNNING` 状态，防重入）；按批次持久化 `processed_count`/`indexed_count`/`skipped_count`/`deleted_count`/`failed_count`；保留 `POST /api/ai/rag/index` 同步接口兼容。 | `AC-KB-02` |
| `FR-KB-03` | **Milvus 实时健康检查与分科目/文档全貌统计**：`GET /api/ai/rag/status` 增量返回 `milvusConnected`/`milvusMessage`、科一/科四源题数与已索引数、`pendingSyncCount`、通用文档总数/启用数/切片数、当前生效 Embedding 来源与维度（Milvus 离线时不抛 500，安全返回降级状态）。 | `AC-KB-03` |
| `FR-KB-04` | **通用文档上传、安全校验与结构化解析**：新增 `POST /api/ai/rag/documents`，支持 `.pdf`（Apache PDFBox 3.0.3）、`.docx`（现有 POI `XWPFDocument`）、`.md`、`.txt`；强制校验扩展名 + 文件魔数 + 10MB 大小上限 + Zip Bomb 膨胀率限制 + 50 万字符/500 切片上限；纯图片扫描无文本 PDF 明确报错提示。 | `AC-KB-04` |
| `FR-KB-05` | **滑窗分块与文档生命周期管理**：正式绑定 `rag.document.chunk.max-size`（默认 800）与 `overlap`（默认 100），实现段落/标题/句界感知的 `DocumentTextChunker`；提供文档分页查询、切片预览、启停切换（停用删向量、启用重索引）、单文档重索引与删除（同步删 Milvus 向量与切片）。 | `AC-KB-05` |
| `FR-KB-06` | **双 Collection 统一检索与 `AiSource` 兼容演进**：新增 `ydt_driving_documents` 向量集合与 `DocumentVectorStore`；`RagSearchService` 支持 `sourceScope`（`ALL`/`QUESTION`/`DOCUMENT`）与 `category` 过滤并按余弦分合并截断；`AiSource` 增量兼容 `sourceType`/`documentId`/`title` 且保留 5 参旧构造与旧 JSON 完全一致；`RagContextAssembler`、`HomeChatReadRepository` 与 `AiChatPanel.vue` 正确渲染文档来源。 | `AC-KB-06` |
| `FR-KB-07` | **在线召回测试**：管理台调用现有增强版 `POST /api/ai/rag/search`，支持输入检索词、切换来源/科目/分类/TopK，展示命中内容摘要、来源类型、章节/文档标题与相似度分数。 | `AC-KB-07` |
| `FR-KB-08` | **题库写路径变更联动**：`QuestionController` 的新增/修改/删除/Excel 导入自动标记 `biz_rag_question_index_map` 脏状态；`QuestionList.vue` 与 `KnowledgeBase.vue` 展示待同步提示并提供一键增量同步入口。 | `AC-KB-08` |
| `FR-KB-09` | **Embedding SDK 修复与配置统一**：修复 `DashScopeEmbeddingClient` 显式传 `.dimension(...)` 并移除静态 `Constants.apiKey` 写入；在 `AgentModelScope` 增加 `RAG_EMBEDDING`（复用 `sys_agent_model_config`，零表变更），支持 `DASHSCOPE_NATIVE` 与 `OPENAI_COMPATIBLE` `/embeddings`；`AgentConnectionProbe` 支持对 `RAG_EMBEDDING` 执行真实 Embedding 维度连通探测；`AgentModelSettings.vue` 增加「RAG 向量模型」配置卡。 | `AC-KB-09` |
| `FR-KB-10` | **管理台多 Tab UI 升级与全量回归门禁**：`KnowledgeBase.vue` 升级为「题库向量索引 / 通用文档知识库 / 在线召回测试」三栏 Tab + 顶部健康/Embedding 状态条 + 「全部科目」选项，保留全部既有 `data-testid`、KeepAlive 与条件轮询；后端 + MySQL 8 Flyway 正反向演练 + `-Xmx448m` 黄金集 + 前端全量测试与构建全绿。 | `AC-KB-10` |

---

## 4. 数据库迁移设计（Additive-Only）

- 正向脚本：`database/migrations/V20261223__knowledge_base_v2.sql`
- 回滚脚本：`database/migrations/R20261223__knowledge_base_v2.sql`

### 4.1 新增表
1. **`biz_rag_question_index_map`**（题库向量映射与内容指纹）
   - `question_id BIGINT NOT NULL PRIMARY KEY`
   - `subject TINYINT NOT NULL`
   - `vector_id VARCHAR(128) NOT NULL`
   - `content_hash CHAR(64) NOT NULL`
   - `dirty TINYINT(1) NOT NULL DEFAULT 0`
   - `indexed_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)`
   - 索引：`KEY idx_rqim_subject (subject)`、`KEY idx_rqim_dirty (dirty)`
2. **`biz_knowledge_document`**（通用文档元数据）
   - `id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY`
   - `title VARCHAR(200) NOT NULL`
   - `file_name VARCHAR(255) NOT NULL`
   - `file_type VARCHAR(16) NOT NULL`（`PDF`/`MD`/`TXT`/`DOCX`）
   - `file_size BIGINT UNSIGNED NOT NULL`
   - `file_sha256 CHAR(64) NOT NULL`
   - `category VARCHAR(32) NOT NULL DEFAULT 'GENERAL'`
   - `subject TINYINT NOT NULL DEFAULT 0`（`0`=通用，`1`–`4`=科一至科四）
   - `chunk_size INT NOT NULL DEFAULT 800`
   - `chunk_overlap INT NOT NULL DEFAULT 100`
   - `chunk_count INT NOT NULL DEFAULT 0`
   - `indexed_chunk_count INT NOT NULL DEFAULT 0`
   - `status VARCHAR(24) NOT NULL DEFAULT 'UPLOADED'`（`UPLOADED`/`INDEXING`/`INDEXED`/`PARTIAL`/`FAILED`）
   - `enabled TINYINT(1) NOT NULL DEFAULT 1`
   - `last_error VARCHAR(512) NULL`
   - `uploaded_by BIGINT UNSIGNED NOT NULL`
   - `create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)`
   - `update_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3)`
   - 索引：`KEY idx_kb_doc_status_enabled (enabled, status)`、`KEY idx_kb_doc_cat_subj (category, subject)`、`KEY idx_kb_doc_sha256 (file_sha256)`
3. **`biz_knowledge_chunk`**（文档解析切片）
   - `id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY`
   - `doc_id BIGINT UNSIGNED NOT NULL`
   - `chunk_index INT NOT NULL`
   - `vector_id VARCHAR(128) NOT NULL`
   - `heading VARCHAR(255) NULL`
   - `content MEDIUMTEXT NOT NULL`
   - `char_count INT NOT NULL`
   - `content_hash CHAR(64) NOT NULL`
   - `indexed TINYINT(1) NOT NULL DEFAULT 0`
   - `create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)`
   - 索引：`UNIQUE KEY uk_kb_chunk_doc_idx (doc_id, chunk_index)`、`KEY idx_kb_chunk_doc (doc_id)`

### 4.2 存量表加性扩展
- **`sys_ai_rag_index_state`**：追加 4 个带默认值的非破坏性列：
  - `processed_count INT NOT NULL DEFAULT 0 AFTER source_count`
  - `skipped_count INT NOT NULL DEFAULT 0 AFTER indexed_count`
  - `deleted_count INT NOT NULL DEFAULT 0 AFTER skipped_count`
  - `pending_sync_count INT NOT NULL DEFAULT 0 AFTER deleted_count`
- **`sys_agent_model_config`**：零 DDL 变更（`scope_code VARCHAR(16)` 直接容纳 `'RAG_EMBEDDING'`，13 字符）。

---

## 5. 后端接口与模块设计

### 5.1 新增 / 增强 HTTP API（均位于 `/api/ai/rag` 或 `/api/admin/ai-agent-models`）

| 接口 | 权限 | 说明 |
|---|---|---|
| `GET /api/ai/rag/status` | `ADMIN` | 保留原有全部字段；加性返回 `milvusConnected`、`milvusMessage`、`processedCount`、`skippedCount`、`deletedCount`、`questionStats`、`documentStats`、`embeddingInfo`。 |
| `POST /api/ai/rag/index` | `ADMIN` | 保留既有同步语义（向后兼容旧测试/脚本），升级为真增量（`rebuild=false`）与单题容错全量重建（`rebuild=true`）。 |
| `POST /api/ai/rag/index/async` | `ADMIN` | 新增异步触发入口，立即返回当前 `RUNNING` 状态（若已有任务运行返回明确中文 400 提示）。 |
| `POST /api/ai/rag/search` | 已登录用户 | 请求加性扩展 `sourceScope`（`ALL`/`QUESTION`/`DOCUMENT`，默认 `ALL`）与 `category`（可选）；响应 `RagSearchItem` 加性扩展 `sourceType`、`documentId`、`title`、`category`、`chunkIndex`。 |
| `POST /api/ai/rag/documents` | `ADMIN` | `multipart/form-data` 上传文件（`file` + 可选 `title`/`category`/`subject`/`chunkSize`/`chunkOverlap`/`autoIndex`）；解析切块入库，默认异步向量化并立即返回文档视图。 |
| `GET /api/ai/rag/documents` | `ADMIN` | 分页查询文档列表（支持 `keyword`/`category`/`subject`/`status`/`enabled` 筛选）。 |
| `GET /api/ai/rag/documents/{id}/chunks` | `ADMIN` | 分页预览文档切片（含 `chunkIndex`、`heading`、`content`、`charCount`、`indexed`）。 |
| `PUT /api/ai/rag/documents/{id}/enabled` | `ADMIN` | 启用/停用文档；停用同步删除该文档 Milvus 向量，重新启用时异步重索引切片。 |
| `POST /api/ai/rag/documents/{id}/reindex` | `ADMIN` | 对单篇文档异步重新向量化并覆盖写入 Milvus。 |
| `DELETE /api/ai/rag/documents/{id}` | `ADMIN` | 删除文档元数据、切片，并同步按 `doc_id == {id}` 清理 Milvus 向量。 |
| `GET/PUT/POST /api/admin/ai-agent-models/...` | `ADMIN` | 新增 `RAG_EMBEDDING` 作用域（列表总览增加 `ragEmbedding` 与 `ragEmbeddingEnvFallback`，保存与连通性测试复用全套加密/Origin/SSRF/审计机制）。 |

### 5.2 Embedding 解析链与双协议支持
- 优先级：`RAG_EMBEDDING`（启用态 DB 修订） > `GLOBAL`（仅当 `RAG_EMBEDDING` 未覆盖某些字段时继承其 `baseUrl`/`apiKey`，**不继承 chat 模型名**，Embedding 模型名独立默认 `dashscope.embedding.model`） > ENV（`DASHSCOPE_API_KEY` + `dashscope.embedding.model`）。
- 协议支持：
  - `DASHSCOPE_NATIVE`：调用 DashScope `TextEmbedding`，通过 `TextEmbeddingParam.builder().apiKey(key).model(model).texts(batch).dimension(dim).build()`，**彻底消除静态 `Constants.apiKey` 竞态**；
  - `OPENAI_COMPATIBLE`：使用无重定向短超时受控客户端向 `{baseUrl}/embeddings` 发送标准 JSON（`{ model, input, dimensions }`），同样走 `AgentModelConfigValidator` 的 SSRF/白名单校验。

### 5.3 安全、幂等与 448MB 内存护栏
- 依赖新增：仅在 `springboot/pom.xml` 新增 `org.apache.pdfbox:pdfbox:3.0.3`（DOCX 复用已有 `poi-ooxml:5.4.0`，MD/TXT 使用标准 JDK）；前端 `vue/package.json` **零新增依赖**。
- 文档上传限制：单文件 `<= 10MB`、`ZipSecureFile` 限制解压膨胀率、单文档提取文本上限 `500,000` 字符、单文档切片上限 `500` 片、解析流用完即关不留大字节数组常驻堆。
- 重复文档与离线容错：按 `file_sha256` 检测完全相同文件重复上传并拦截提示（避免重复切片污染召回）；当 `AI_RAG_ENABLED=false` 或 Milvus 暂不可达时，文档解析与切片仍可落库 MySQL（状态标记 `UPLOADED` 或 `FAILED` 并记录安全错误原因），待环境就绪后点击「重建索引」即可写入 Milvus，无需重传文件。
- 向量维度一致性：`RAG_EMBEDDING` 连通性测试及索引写入均严格校验返回维度与 `ai.rag.vector-dimension`（默认 1024）一致，不匹配时直接给出清晰中文提示（如「当前向量库要求 1024 维，实际返回 1536 维」）。
- 后台索引线程池：`core=1, max=2, queue=8`，使用命名守护线程，避免并发大批量 Embedding 冲破 `-Xmx448m`。

---

## 6. 前端改造规划

1. **`vue/src/views/admin/KnowledgeBase.vue`（及拆分轻量子组件）**：
   - 保留 `WsKnowledgeBase` 组件名、4 张 `WsStatCard`、`WsPageHeader`、条件轮询、`KeepAlive` 生命周期及所有既有 `data-testid`；
   - 顶部增加：Milvus 实时状态条 + 当前生效 Embedding 模型/维度摘要（可直达 `/app/agent-model-settings`）+ 待同步题库提醒条；
   - 三栏 Tab：
     - **题库向量索引**：在「科目一 / 科目四」旁新增「全部科目」选项；改走异步触发 + 实时进度条（已处理/新增/跳过/删除/失败）+ 分科目覆盖对比表；
     - **通用文档知识库**：支持拖拽/选择 `.pdf/.md/.txt/.docx` 上传弹窗（填写标题、分类、适用科目、分块参数），文档管理表格（状态、切片覆盖、启停开关、切片预览抽屉、重建索引、删除确认）；
     - **在线召回测试**：查询表单（查询词、来源范围、科目、分类、TopK）+ 命中卡片列表（来源徽章、标题/题号、余弦相似度条、正文片段）。
2. **`vue/src/views/admin/QuestionList.vue`**：新增/编辑/删除/Excel 导入成功后刷新轻量待同步提示条，支持一键触发增量同步或跳转「AI 知识库」。
3. **`vue/src/views/admin/AgentModelSettings.vue`**：在页面中增加 `RAG 向量模型（RAG_EMBEDDING）` 配置卡（支持协议选择、自定义网关、模型名、加密 API Key、维度提示与一键 Embedding 连通性测试），并更新页面顶部说明文案。
4. **`vue/src/components/ai/AiChatPanel.vue`**：更新来源引用渲染，区分 `题目 {questionId} · {chapter}` 与 `文档 《{title}》 · {chapter || '知识片段'}`。

---

## 7. 待您确认的关键设计取舍（30 秒速览）

以上方案中，以下 **4 项关键架构决策** 已按推荐值写入规格，请您确认是否按此推进（或指出需调整处）：

1. **Milvus 双 Collection 隔离**：题库继续用 `ydt_driving_knowledge`（零迁移风险），上传文档单独存 `ydt_driving_documents`，检索时自动合并排序。
2. **文档切片存 MySQL，不落盘原二进制文件**：支持随时在线预览切片、停用恢复、换 Embedding 模型后免重传重建，适配容器无状态部署（不支持下载原始上传文件）。
3. **PDF 解析引入 `org.apache.pdfbox:pdfbox:3.0.3`**：支持标准文本型 PDF（DOCX 复用现有 POI、MD/TXT 纯 JDK，前端零新增依赖）；纯图片扫描件 PDF 暂不做本地 OCR，上传时直接给出友好中文提示。
4. **Embedding 模型纳入 `/app/agent-model-settings` 的 `RAG_EMBEDDING` 作用域**：复用现有加密表与 SSRF 校验，支持 `DASHSCOPE_NATIVE` 与 `OPENAI_COMPATIBLE` `/embeddings`；`GLOBAL` 未被 `RAG_EMBEDDING` 覆盖时仅继承地址与密钥，模型名仍默认 `text-embedding-v4`。

> 确认本设计方案后，我将立即编写分步实施计划（`docs/superpowers/plans/2026-12-23-knowledge-base-p0-p1.md`）并按 TDD 分阶段落地、执行 MySQL 8 Flyway 实库正反向演练与全量前后端回归验收。
