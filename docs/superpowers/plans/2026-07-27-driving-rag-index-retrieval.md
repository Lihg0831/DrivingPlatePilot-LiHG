# Driving RAG Index And Retrieval Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add an in-process, database-backed Milvus index and retrieval API for the existing driving-test question bank without changing the current AI chat path.

**Architecture:** Treat `biz_question` as the only runtime source of truth. A deterministic question document builder produces one atomic knowledge record per question; a lazy DashScope embedding client and a lazy Milvus vector store are hidden behind small interfaces so RAG-disabled startup has no external AI/vector dependency. Admins trigger indexing through `/api/ai/rag/index`, authenticated users retrieve evidence through `/api/ai/rag/search`, and phase three will later inject that evidence into `/api/ai/chat`.

**Tech Stack:** Java 17, Spring Boot 3.2.5, MyBatis-Plus, Spring Security/JWT, JUnit 5, AssertJ, DashScope Java SDK `text-embedding-v4`, Milvus Java SDK 2.6.10, existing Maven dependencies.

---

## File Map

**Create production files:**

- `springboot/src/main/java/com/jiakao/ydt/config/AiRagProperties.java` - feature switch, embedding dimension/batch/top-k limits.
- `springboot/src/main/java/com/jiakao/ydt/config/RagProperties.java` - collection, score, content and Milvus index settings.
- `springboot/src/main/java/com/jiakao/ydt/config/MilvusProperties.java` - Milvus host, port, credentials and timeout.
- `springboot/src/main/java/com/jiakao/ydt/rag/model/KnowledgeDocument.java` - immutable vector document written to Milvus.
- `springboot/src/main/java/com/jiakao/ydt/rag/model/VectorRecord.java` - document plus embedding row passed to the vector store.
- `springboot/src/main/java/com/jiakao/ydt/rag/model/RagSearchHit.java` - immutable search result returned by the vector store.
- `springboot/src/main/java/com/jiakao/ydt/rag/service/QuestionKnowledgeDocumentBuilder.java` - deterministic `BizQuestion` to text/metadata conversion.
- `springboot/src/main/java/com/jiakao/ydt/rag/service/QuestionKnowledgeSource.java` - question source boundary used by the index service.
- `springboot/src/main/java/com/jiakao/ydt/rag/service/MybatisQuestionKnowledgeSource.java` - database-backed source implementation.
- `springboot/src/main/java/com/jiakao/ydt/rag/service/EmbeddingClient.java` - batch/query embedding contract.
- `springboot/src/main/java/com/jiakao/ydt/rag/service/DashScopeEmbeddingClient.java` - lazy DashScope implementation with batch calls.
- `springboot/src/main/java/com/jiakao/ydt/rag/service/RagVectorStore.java` - vector storage contract.
- `springboot/src/main/java/com/jiakao/ydt/rag/service/MilvusRagVectorStore.java` - lazy collection/schema/index/CRUD/search implementation.
- `springboot/src/main/java/com/jiakao/ydt/rag/service/RagIndexService.java` - orchestration and index statistics.
- `springboot/src/main/java/com/jiakao/ydt/rag/service/RagSearchService.java` - request validation, embedding and score filtering.
- `springboot/src/main/java/com/jiakao/ydt/rag/dto/RagIndexRequest.java` - optional subject and rebuild request.
- `springboot/src/main/java/com/jiakao/ydt/rag/dto/RagIndexResponse.java` - index statistics response.
- `springboot/src/main/java/com/jiakao/ydt/rag/dto/RagSearchRequest.java` - query, subject and top-k request.
- `springboot/src/main/java/com/jiakao/ydt/rag/dto/RagSearchItem.java` - public evidence item.
- `springboot/src/main/java/com/jiakao/ydt/rag/dto/RagSearchResponse.java` - public search response.
- `springboot/src/main/java/com/jiakao/ydt/controller/RagController.java` - authenticated search and admin index endpoints.

**Modify configuration:**

- `springboot/src/main/resources/application.yml` - add RAG dimension, batch, limit, content and Milvus index settings while preserving disabled defaults.
- `.env.example` - document only non-secret variables for the new runtime settings.

**Create tests:**

- `springboot/src/test/java/com/jiakao/ydt/rag/QuestionKnowledgeDocumentBuilderTest.java` - deterministic content, metadata and ID behavior.
- `springboot/src/test/java/com/jiakao/ydt/rag/RagRequestValidationTest.java` - input validation and top-k bounds.
- `springboot/src/test/java/com/jiakao/ydt/rag/RagIndexServiceTest.java` - batching, stable upsert and rebuild behavior with in-memory fakes.
- `springboot/src/test/java/com/jiakao/ydt/rag/RagSearchServiceTest.java` - query embedding, subject filter, score threshold and result mapping.
- `springboot/src/test/java/com/jiakao/ydt/rag/RagFeatureConfigurationTest.java` - disabled configuration does not create external SDK clients.

## Task 1: Add RAG configuration and domain contracts

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/config/AiRagProperties.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/config/RagProperties.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/config/MilvusProperties.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/model/KnowledgeDocument.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/model/VectorRecord.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/model/RagSearchHit.java`
- Modify: `springboot/src/main/resources/application.yml`
- Modify: `.env.example`

- [ ] **Step 1: Write the configuration/domain contract test**

Create `RagFeatureConfigurationTest` with the required defaults:

```java
@Test
void defaultsKeepRagDisabledAndBoundSearchCost() {
    AiRagProperties ai = new AiRagProperties();
    RagProperties rag = new RagProperties();

    assertThat(ai.isEnabled()).isFalse();
    assertThat(ai.getVectorDimension()).isEqualTo(1024);
    assertThat(ai.getEmbeddingBatchSize()).isEqualTo(10);
    assertThat(ai.getMaxTopK()).isEqualTo(20);
    assertThat(rag.getCollection()).isEqualTo("ydt_driving_knowledge");
    assertThat(rag.getTopK()).isEqualTo(5);
    assertThat(rag.getMinScore()).isEqualTo(0.0f);
}
```

- [ ] **Step 2: Run the focused test and verify RED**

Run from `springboot`:

```text
mvn -Dtest=RagFeatureConfigurationTest test
```

Expected: compilation/test failure because the RAG configuration classes do not exist.

- [ ] **Step 3: Implement the minimal configuration and records**

Use `@Configuration` plus `@ConfigurationProperties` so the existing application does not need a new scan configuration. `KnowledgeDocument` must expose `id`, `questionId`, `subject`, `qType`, `chapter`, `content`, and an immutable metadata map. `RagSearchHit` must expose the same source fields plus `score`.

- [ ] **Step 4: Add disabled-safe application configuration**

Add these keys while keeping existing defaults:

```yaml
ai:
  rag:
    enabled: ${AI_RAG_ENABLED:false}
    vector-dimension: ${AI_RAG_VECTOR_DIMENSION:1024}
    embedding-batch-size: ${AI_RAG_EMBEDDING_BATCH_SIZE:10}
    max-top-k: ${AI_RAG_MAX_TOP_K:20}

rag:
  collection: ${RAG_COLLECTION:ydt_driving_knowledge}
  top-k: ${RAG_TOP_K:5}
  min-score: ${RAG_MIN_SCORE:0.0}
  content-max-length: ${RAG_CONTENT_MAX_LENGTH:8192}
  index:
    nlist: ${RAG_INDEX_NLIST:128}
```

- [ ] **Step 5: Run the focused test and then the existing test suite**

Run:

```text
mvn -Dtest=RagFeatureConfigurationTest test
mvn test
```

Expected: the focused test and all existing tests pass.

- [ ] **Step 6: Commit only the configuration/domain files**

```text
git add springboot/src/main/java/com/jiakao/ydt/config/AiRagProperties.java springboot/src/main/java/com/jiakao/ydt/config/RagProperties.java springboot/src/main/java/com/jiakao/ydt/rag/model springboot/src/main/resources/application.yml .env.example springboot/src/test/java/com/jiakao/ydt/rag/RagFeatureConfigurationTest.java
git commit -m "feat: add rag configuration and domain contracts"
```

## Task 2: Build deterministic question knowledge documents

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/service/QuestionKnowledgeDocumentBuilder.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/rag/QuestionKnowledgeDocumentBuilderTest.java`

- [ ] **Step 1: Write the failing document builder tests**

Cover a fully populated multiple-choice question and a question with missing optional fields:

```java
@Test
void buildsStableQuestionDocumentWithReadableDrivingLabels() {
    BizQuestion question = question(42L, 1, 3, "安全法", "下列说法正确的是？", "A", "B", "C", "D", "AC", "解析");

    KnowledgeDocument document = builder.build(question);

    assertThat(document.id()).isEqualTo("question:42");
    assertThat(document.content()).contains("科目：科目一", "题型：多选", "章节：安全法", "题目：下列说法正确的是？", "答案：AC", "解析：解析");
    assertThat(document.metadata()).containsEntry("sourceType", "biz_question").containsEntry("questionId", 42L);
}

@Test
void omitsBlankOptionalFieldsInsteadOfWritingNullText() {
    BizQuestion question = question(43L, 4, 2, "", "判断题", null, null, null, null, "B", null);

    KnowledgeDocument document = builder.build(question);

    assertThat(document.content()).contains("科目：科目四", "题型：判断", "题目：判断题", "答案：B");
    assertThat(document.content()).doesNotContain("章节：", "选项：", "解析：null");
}
```

- [ ] **Step 2: Run the focused test and verify RED**

Run:

```text
mvn -Dtest=QuestionKnowledgeDocumentBuilderTest test
```

Expected: compilation failure because the builder and document test fixture do not exist.

- [ ] **Step 3: Implement the minimal builder**

Map subject `1` to `科目一`, subject `4` to `科目四`, qType `1/2/3` to `单选/判断/多选`, append only nonblank fields in a fixed order, and create metadata with `sourceType`, `sourceTable`, `questionId`, `subject`, `qType`, `chapter`, and a SHA-256 `contentHash`. Reject null or ID-less questions with `IllegalArgumentException`.

- [ ] **Step 4: Run the focused test and verify GREEN**

Run:

```text
mvn -Dtest=QuestionKnowledgeDocumentBuilderTest test
```

Expected: both document builder tests pass.

- [ ] **Step 5: Commit the document builder**

```text
git add springboot/src/main/java/com/jiakao/ydt/rag/service/QuestionKnowledgeDocumentBuilder.java springboot/src/test/java/com/jiakao/ydt/rag/QuestionKnowledgeDocumentBuilderTest.java
git commit -m "feat: build deterministic driving knowledge documents"
```

## Task 3: Add source, embedding and vector-store boundaries

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/service/QuestionKnowledgeSource.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/service/MybatisQuestionKnowledgeSource.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/service/EmbeddingClient.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/service/DashScopeEmbeddingClient.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/service/RagVectorStore.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/service/MilvusRagVectorStore.java`
- Modify: `springboot/src/main/resources/application.yml`
- Test: `springboot/src/test/java/com/jiakao/ydt/rag/service/RagExternalClientLazyTest.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/rag/service/MybatisQuestionKnowledgeSourceTest.java`

- [ ] **Step 1: Write boundary tests before external-client code**

Add a lazy-construction test with injected counting factories. Constructing either adapter must not create a `MilvusServiceClient` or DashScope `TextEmbedding`; the real service fakes used by indexing and search are added in Tasks 4 and 5. The interfaces must use these signatures:

```java
interface EmbeddingClient {
    List<List<Float>> embed(List<String> texts);
    List<Float> embedQuery(String query);
}

interface RagVectorStore {
    void ensureReady();
    void deleteAll(Integer subject);
    void deleteByIds(Collection<String> ids);
    void upsert(List<VectorRecord> records);
    List<RagSearchHit> search(List<Float> queryVector, Integer subject, int limit);
}
```

- [ ] **Step 2: Run the boundary tests and verify RED**

Run:

```text
mvn "-Dtest=RagExternalClientLazyTest,MybatisQuestionKnowledgeSourceTest" test
```

Expected: the tests fail to compile before the contracts and lazy implementations exist.

- [ ] **Step 3: Implement the MyBatis source boundary**

`MybatisQuestionKnowledgeSource.findAll(Integer subject)` must query `biz_question` ordered by ascending ID; a non-null subject uses an equality predicate and null loads both supported subjects. It must reject subjects other than `1` and `4` before querying.

- [ ] **Step 4: Implement lazy DashScope embedding**

Create the SDK `TextEmbedding` instance only inside the first `embed`/`embedQuery` call after validating `dashscope.api.key`. Set `com.alibaba.dashscope.utils.Constants.apiKey` at that point, call `TextEmbeddingParam.builder().model(model).texts(texts).build()`, convert `List<Double>` values to `List<Float>`, and validate that every returned vector has `ai.rag.vector-dimension` values. Empty text lists return an empty list; blank text values throw `BusinessException`.

- [ ] **Step 5: Implement lazy Milvus collection management**

`MilvusRagVectorStore` must create a `MilvusServiceClient` only after `ensureReady()` is called. Use `ConnectParam` with configured host, port, timeout and optional authorization. On first use:

1. Check `rag.collection`.
2. Create the schema fields from the design document if absent.
3. Create an `IVF_FLAT` vector index with `MetricType.COSINE` and `{"nlist":128}`.
4. Validate field names/types/dimension if the collection already exists.
5. Load the collection before delete/search.

Use deterministic IDs and the Milvus SDK delete/insert operations to implement `deleteAll`, `deleteByIds`, `upsert`, and `search`. `upsert` must delete the IDs in the batch before insert, so a repeated indexing run cannot duplicate a question. Never log API keys or full document contents.

- [ ] **Step 6: Run compile and boundary tests**

Run:

```text
mvn -Dtest=RagFeatureConfigurationTest test
mvn -DskipTests compile
```

Expected: tests pass and compile exits with code 0 without requiring Milvus or DashScope credentials.

- [ ] **Step 7: Commit the external boundaries**

```text
git add springboot/src/main/java/com/jiakao/ydt/rag/service springboot/src/test/java/com/jiakao/ydt/rag/service/RagExternalClientLazyTest.java springboot/src/test/java/com/jiakao/ydt/rag/service/MybatisQuestionKnowledgeSourceTest.java
git commit -m "feat: add lazy rag embedding and vector store boundaries"
```

## Task 4: Implement index orchestration and admin endpoint

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/service/RagIndexService.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/dto/RagIndexRequest.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/dto/RagIndexResponse.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/controller/RagController.java`
- Create: `springboot/src/test/java/com/jiakao/ydt/rag/RagIndexServiceTest.java`

- [ ] **Step 1: Write failing index orchestration tests**

Use an in-memory source with three questions, a recording embedding client, and an in-memory vector store. Verify both batch behavior and rebuild scope:

```java
@Test
void indexesQuestionsInEmbeddingBatchesAndUsesStableIds() {
    RagIndexResponse result = service.index(new RagIndexRequest(null, false));

    assertThat(result.sourceCount()).isEqualTo(3);
    assertThat(result.indexedCount()).isEqualTo(3);
    assertThat(embeddingClient.batches()).containsExactly(2, 1);
    assertThat(store.ids()).containsExactly("question:1", "question:2", "question:3");
}

@Test
void rebuildDeletesOnlyTheRequestedSubjectBeforeWritingIt() {
    service.index(new RagIndexRequest(4, true));

    assertThat(store.deletedSubjects()).containsExactly(4);
    assertThat(store.indexedSubjects()).containsOnly(4);
}
```

- [ ] **Step 2: Run focused tests and verify RED**

Run:

```text
mvn -Dtest=RagIndexServiceTest test
```

Expected: compilation failure because the index service and DTOs do not exist.

- [ ] **Step 3: Implement index DTOs and service**

`RagIndexRequest` defaults `rebuild=false`; subject validation accepts only null, `1`, or `4`. `RagIndexService.index` must check the feature switch, load the scoped source, build documents, optionally clear the same scope, embed in configured batches, upsert each batch, and return source/indexed/failed counts plus collection, duration and the first failure message. A failed batch increments failed count, records the batch start ID, skips that batch, and continues with later batches; the response must never report failed rows as indexed.

- [ ] **Step 4: Add the admin endpoint**

`RagController` maps `POST /ai/rag/index`, uses `@PreAuthorize("hasRole('ADMIN')")`, accepts `RagIndexRequest`, and delegates to `RagIndexService`. The existing `/api` context path supplies the final URL. When RAG is disabled, the service returns `BusinessException("RAG 功能未启用")` without touching external clients.

- [ ] **Step 5: Run focused tests and verify GREEN**

Run:

```text
mvn -Dtest=RagIndexServiceTest test
```

Expected: all index orchestration tests pass.

- [ ] **Step 6: Commit indexing**

```text
git add springboot/src/main/java/com/jiakao/ydt/rag/service/RagIndexService.java springboot/src/main/java/com/jiakao/ydt/rag/dto/RagIndexRequest.java springboot/src/main/java/com/jiakao/ydt/rag/dto/RagIndexResponse.java springboot/src/main/java/com/jiakao/ydt/controller/RagController.java springboot/src/test/java/com/jiakao/ydt/rag/RagIndexServiceTest.java
git commit -m "feat: add driving question rag indexing"
```

## Task 5: Implement retrieval service and authenticated endpoint

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/service/RagSearchService.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/dto/RagSearchRequest.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/dto/RagSearchItem.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/dto/RagSearchResponse.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/controller/RagController.java`
- Create: `springboot/src/test/java/com/jiakao/ydt/rag/RagSearchServiceTest.java`
- Create: `springboot/src/test/java/com/jiakao/ydt/rag/RagRequestValidationTest.java`

- [ ] **Step 1: Write failing retrieval and validation tests**

Cover blank query rejection, top-k clamping, subject forwarding, minimum-score filtering and source mapping:

```java
@Test
void searchForwardsSubjectAndDropsHitsBelowMinimumScore() {
    RagSearchResponse response = service.search(new RagSearchRequest("酒驾", 1, 5));

    assertThat(store.lastSubject()).isEqualTo(1);
    assertThat(store.lastLimit()).isEqualTo(5);
    assertThat(response.items()).extracting(RagSearchItem::score).containsExactly(0.91f);
}

@Test
void blankQueryIsRejectedBeforeEmbedding() {
    assertThatThrownBy(() -> service.search(new RagSearchRequest("  ", null, 5)))
            .isInstanceOf(BusinessException.class)
            .hasMessage("检索内容不能为空");
    assertThat(embeddingClient.queryCalls()).isZero();
}
```

- [ ] **Step 2: Run focused tests and verify RED**

Run:

```text
mvn -Dtest=RagSearchServiceTest,RagRequestValidationTest test
```

Expected: compilation failure because retrieval DTOs and service methods do not exist.

- [ ] **Step 3: Implement validation and retrieval**

`RagSearchRequest` uses `@NotBlank` for query and nullable subject. `RagSearchService.search` validates subject, chooses request top-k or `rag.top-k`, rejects values below 1, caps values at `ai.rag.max-top-k`, calls `embedQuery`, calls the vector store with the validated subject and limit, drops hits with `score < rag.min-score`, and maps the remaining hits to `RagSearchItem` without changing their order.

- [ ] **Step 4: Complete the authenticated endpoint**

Add `POST /ai/rag/search` to `RagController`. It requires authentication through the existing security chain, accepts `RagSearchRequest`, and returns `R.ok(ragSearchService.search(req))`. Do not accept a `userId` field and do not pass user identity into the vector search.

- [ ] **Step 5: Run focused tests and verify GREEN**

Run:

```text
mvn -Dtest=RagSearchServiceTest,RagRequestValidationTest test
```

Expected: all retrieval and validation tests pass.

- [ ] **Step 6: Commit retrieval**

```text
git add springboot/src/main/java/com/jiakao/ydt/rag/service/RagSearchService.java springboot/src/main/java/com/jiakao/ydt/rag/dto/RagSearchRequest.java springboot/src/main/java/com/jiakao/ydt/rag/dto/RagSearchItem.java springboot/src/main/java/com/jiakao/ydt/rag/dto/RagSearchResponse.java springboot/src/main/java/com/jiakao/ydt/controller/RagController.java springboot/src/test/java/com/jiakao/ydt/rag/RagSearchServiceTest.java springboot/src/test/java/com/jiakao/ydt/rag/RagRequestValidationTest.java
git commit -m "feat: add driving rag search endpoint"
```

## Task 6: Verify configuration safety, full build and runtime contract

**Files:**
- Modify: `.env.example` if any newly introduced setting is missing
- Reference: `docs/superpowers/specs/2026-07-27-driving-rag-design.md`

- [ ] **Step 1: Run the complete automated test suite**

Run from `springboot`:

```text
mvn test
```

Expected: exit code 0 and all tests pass, including the existing tests and all new `com.jiakao.ydt.rag` tests.

- [ ] **Step 2: Verify the production package without external services**

Run:

```text
mvn -DskipTests package
```

Expected: exit code 0. Starting with default `AI_RAG_ENABLED=false` must not attempt a connection to `localhost:19530` or call DashScope.

- [ ] **Step 3: Check source and configuration safety**

Run:

```text
git diff --check
Select-String -Path .env.example,springboot/src/main/resources/application.yml -Pattern 'sk-[A-Za-z0-9]|sk-ws-' -CaseSensitive:$false
```

Expected: diff check has no output; the secret scan has no real API key matches.

- [ ] **Step 4: Run a real Milvus/DashScope smoke test when credentials are available**

Set `AI_RAG_ENABLED=true`, `DASHSCOPE_API_KEY`, and the Milvus connection variables before starting Spring Boot. Then call the endpoints with an authenticated admin/user token:

```text
POST http://127.0.0.1:8080/api/ai/rag/index
{"subject":1,"rebuild":false}

POST http://127.0.0.1:8080/api/ai/rag/search
{"query":"驾驶证实习期多长时间","subject":1,"topK":3}
```

Expected: the index response reports indexed rows, the search response contains subject-1 evidence, and a subject-4 request does not return subject-1 rows. Do not claim the online smoke test passed without reading the actual responses.

- [ ] **Step 5: Review final status without staging unrelated work**

Run:

```text
git status --short
git diff --stat
```

Expected: only the RAG implementation files and the already tracked phase documents are part of this task; existing user modifications remain untouched and unstaged unless explicitly added by the user.

## Coverage Checklist

- `biz_question` is the only index source: Tasks 2-4.
- Stable question IDs and repeated indexing: Tasks 2 and 4.
- Milvus schema, cosine search, subject filter: Task 3 and Task 5.
- Lazy clients and RAG-disabled startup: Tasks 1, 3 and 6.
- Admin indexing and authenticated search: Tasks 4 and 5.
- No MCP and no AI chat behavior change: Tasks 1, 4, 5 and 6.
- Unit tests before production code and fresh RED/GREEN evidence: every implementation task.
- Full build and optional real-service validation: Task 6.
