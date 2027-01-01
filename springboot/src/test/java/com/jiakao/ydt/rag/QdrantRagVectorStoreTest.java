package com.jiakao.ydt.rag;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.rag.config.QdrantProperties;
import com.jiakao.ydt.rag.dto.RagHealthInfo;
import com.jiakao.ydt.rag.model.KnowledgeDocument;
import com.jiakao.ydt.rag.model.RagSearchHit;
import com.jiakao.ydt.rag.model.VectorRecord;
import com.jiakao.ydt.rag.service.QdrantHttpSupport;
import com.jiakao.ydt.rag.service.QdrantRagVectorStore;
import com.jiakao.ydt.rag.service.QuestionKnowledgeDocumentBuilder;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class QdrantRagVectorStoreTest {

    private final Gson gson = new Gson();
    private HttpServer server;
    private QdrantProperties qdrantProperties;
    private AiRagProperties aiRagProperties;
    private RagProperties ragProperties;
    private List<RecordedRequest> requests;
    private AtomicBoolean collectionExists;

    @BeforeEach
    void setUp() throws IOException {
        requests = new CopyOnWriteArrayList<>();
        collectionExists = new AtomicBoolean(false);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handleRequest);
        server.start();

        qdrantProperties = new QdrantProperties();
        qdrantProperties.setHost("127.0.0.1");
        qdrantProperties.setPort(server.getAddress().getPort());
        qdrantProperties.setTimeoutMs(2000L);

        aiRagProperties = new AiRagProperties();
        aiRagProperties.setEnabled(true);
        aiRagProperties.setVectorDimension(3);

        ragProperties = new RagProperties();
        ragProperties.setCollection("ydt_driving_knowledge");
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void constructorPerformsZeroNetworkIoUntilFirstOperation() {
        QdrantRagVectorStore store = new QdrantRagVectorStore(aiRagProperties, ragProperties, qdrantProperties);

        assertThat(store.providerName()).isEqualTo("qdrant");
        assertThat(requests).isEmpty();
    }

    @Test
    void ensureReadyCreatesCosineCollectionAndAllPayloadIndexesWhenCollection404s() {
        QdrantRagVectorStore store = new QdrantRagVectorStore(aiRagProperties, ragProperties, qdrantProperties);

        store.ensureReady();

        assertThat(requests).anySatisfy(r -> {
            assertThat(r.method()).isEqualTo("GET");
            assertThat(r.path()).isEqualTo("/collections/ydt_driving_knowledge");
        });
        assertThat(requests).anySatisfy(r -> {
            assertThat(r.method()).isEqualTo("PUT");
            assertThat(r.path()).isEqualTo("/collections/ydt_driving_knowledge");
            JsonObject body = JsonParser.parseString(r.body()).getAsJsonObject();
            JsonObject vectors = body.getAsJsonObject("vectors");
            assertThat(vectors.get("size").getAsInt()).isEqualTo(3);
            assertThat(vectors.get("distance").getAsString()).isEqualTo("Cosine");
        });

        List<String> createdIndexFields = requests.stream()
                .filter(r -> "PUT".equals(r.method()) && r.path().equals("/collections/ydt_driving_knowledge/index"))
                .map(r -> JsonParser.parseString(r.body()).getAsJsonObject().get("field_name").getAsString())
                .toList();
        assertThat(createdIndexFields).containsExactlyInAnyOrder(
                "raw_id", "subject", "question_id", "doc_id", "category", "license_types", "region_code");
    }

    @Test
    void alignsQuestionMetadataAndSupportsUpsertFilteredSearchBatchAndDeletes() {
        collectionExists.set(true);
        QdrantRagVectorStore store = new QdrantRagVectorStore(aiRagProperties, ragProperties, qdrantProperties);
        QuestionKnowledgeDocumentBuilder builder = new QuestionKnowledgeDocumentBuilder();

        BizQuestion genericQ = question(101L, 1, "交通标志", "限速标志含义", null, null);
        BizQuestion regionalHeavyQ = question(102L, 1, "货运规定", "大货车限行", "A1, B2", "hb");

        KnowledgeDocument doc1 = builder.build(genericQ);
        KnowledgeDocument doc2 = builder.build(regionalHeavyQ);

        assertThat(doc1.content()).contains("科目：科目一", "题目：限速标志含义", "答案：A");
        assertThat(doc1.metadata()).containsEntry("licenseTypes", List.of("C1", "C2"))
                .containsEntry("regionCode", "ALL");
        assertThat(doc1.metadata().get("licenseTypes").toString()).doesNotContain("ALL");
        assertThat(doc2.metadata()).containsEntry("licenseTypes", List.of("A", "B"))
                .containsEntry("regionCode", "HB");

        store.upsert(List.of(
                new VectorRecord(doc1, List.of(0.1f, 0.2f, 0.3f)),
                new VectorRecord(doc2, List.of(0.4f, 0.5f, 0.6f))));

        RecordedRequest upsertReq = lastRequest("PUT", "/collections/ydt_driving_knowledge/points");
        assertThat(upsertReq.query()).isEqualTo("wait=true");
        JsonArray points = JsonParser.parseString(upsertReq.body()).getAsJsonObject().getAsJsonArray("points");
        assertThat(points).hasSize(2);
        JsonObject p1 = points.get(0).getAsJsonObject();
        assertThat(p1.get("id").getAsString()).isEqualTo(QdrantHttpSupport.toPointId("question:101"));
        assertThat(p1.getAsJsonObject("payload").get("raw_id").getAsString()).isEqualTo("question:101");
        assertThat(p1.getAsJsonObject("payload").getAsJsonArray("license_types").toString()).contains("C1", "C2");
        assertThat(p1.getAsJsonObject("payload").get("region_code").getAsString()).isEqualTo("ALL");

        // Search with licenseType & regionCode filter
        List<RagSearchHit> hits = store.search(List.of(0.1f, 0.2f, 0.3f), 1, "C1", "HB", 5);
        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).id()).isEqualTo("question:101");
        assertThat(hits.get(0).questionId()).isEqualTo(101L);
        assertThat(hits.get(0).score()).isEqualTo(0.92f);

        RecordedRequest searchReq = lastRequest("POST", "/collections/ydt_driving_knowledge/points/search");
        assertThat(searchReq.body()).contains("\"license_types\"", "\"C1\"", "\"ALL\"", "\"region_code\"", "\"HB\"");

        // Batch search
        List<List<RagSearchHit>> batchHits = store.searchBatch(
                List.of(List.of(0.1f, 0.2f, 0.3f), List.of(0.4f, 0.5f, 0.6f)),
                1, "A", null, 5);
        assertThat(batchHits).hasSize(2);
        assertThat(batchHits.get(0)).hasSize(1);
        assertThat(batchHits.get(1)).hasSize(1);
        RecordedRequest batchReq = lastRequest("POST", "/collections/ydt_driving_knowledge/points/search/batch");
        assertThat(JsonParser.parseString(batchReq.body()).getAsJsonObject().getAsJsonArray("searches")).hasSize(2);

        // Delete by IDs
        store.deleteByIds(List.of("question:101"));
        RecordedRequest delIdsReq = lastRequest("POST", "/collections/ydt_driving_knowledge/points/delete");
        assertThat(delIdsReq.body()).contains(QdrantHttpSupport.toPointId("question:101"));

        // Delete by metadata
        store.deleteByMetadata("chapter", "交通标志");
        RecordedRequest delMetaReq = lastRequest("POST", "/collections/ydt_driving_knowledge/points/delete");
        assertThat(delMetaReq.body()).contains("\"chapter\"").contains("\"交通标志\"");

        // Delete by subject except keepIds
        store.deleteBySubjectExcept(1, List.of("question:101"));
        RecordedRequest delExceptReq = lastRequest("POST", "/collections/ydt_driving_knowledge/points/delete");
        assertThat(delExceptReq.body()).contains("\"must_not\"").contains("\"has_id\"")
                .contains(QdrantHttpSupport.toPointId("question:101"));
    }

    @Test
    void checkHealthReturnsConnectedWhenReachableAndDegradesGracefullyWhenUnreachable() throws IOException {
        collectionExists.set(true);
        QdrantRagVectorStore reachableStore = new QdrantRagVectorStore(aiRagProperties, ragProperties, qdrantProperties);

        RagHealthInfo ok = reachableStore.checkHealth();
        assertThat(ok.connected()).isTrue();
        assertThat(ok.message()).contains("Qdrant");
        assertThat(ok.questionVectorCount()).isEqualTo(42L);

        // Point to closed port
        int closedPort;
        HttpServer temp = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            closedPort = temp.getAddress().getPort();
        } finally {
            temp.stop(0);
        }
        QdrantProperties offlineProps = new QdrantProperties();
        offlineProps.setHost("127.0.0.1");
        offlineProps.setPort(closedPort);
        offlineProps.setTimeoutMs(500L);

        QdrantRagVectorStore offlineStore = new QdrantRagVectorStore(aiRagProperties, ragProperties, offlineProps);
        RagHealthInfo offline = offlineStore.checkHealth();

        assertThat(offline.connected()).isFalse();
        assertThat(offline.message()).isEqualTo("Qdrant 暂不可达，请检查向量库服务是否已启动");
    }

    private void handleRequest(HttpExchange exchange) throws IOException {
        String method = exchange.getRequestMethod();
        String path = exchange.getRequestURI().getPath();
        String query = exchange.getRequestURI().getRawQuery();
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        requests.add(new RecordedRequest(method, path, query, body));

        if ("GET".equals(method) && "/collections".equals(path)) {
            writeJson(exchange, 200, Map.of("status", "ok", "result", Map.of("collections", List.of())));
            return;
        }
        if ("GET".equals(method) && "/collections/ydt_driving_knowledge".equals(path)) {
            if (!collectionExists.get()) {
                writeJson(exchange, 404, Map.of("status", Map.of("error", "Not found")));
            } else {
                writeJson(exchange, 200, Map.of(
                        "status", "ok",
                        "result", Map.of(
                                "points_count", 42,
                                "config", Map.of("params", Map.of("vectors", Map.of("size", 3, "distance", "Cosine"))))));
            }
            return;
        }
        if ("PUT".equals(method) && "/collections/ydt_driving_knowledge".equals(path)) {
            collectionExists.set(true);
            writeJson(exchange, 200, Map.of("status", "ok", "result", true));
            return;
        }
        if ("PUT".equals(method) && path.endsWith("/index")) {
            writeJson(exchange, 200, Map.of("status", "ok", "result", Map.of("status", "completed")));
            return;
        }
        if ("PUT".equals(method) && path.endsWith("/points")) {
            writeJson(exchange, 200, Map.of("status", "ok", "result", Map.of("status", "completed")));
            return;
        }
        if ("POST".equals(method) && path.endsWith("/points/delete")) {
            writeJson(exchange, 200, Map.of("status", "ok", "result", Map.of("status", "completed")));
            return;
        }
        if ("POST".equals(method) && path.endsWith("/points/search")) {
            writeJson(exchange, 200, Map.of("status", "ok", "result", List.of(sampleHit())));
            return;
        }
        if ("POST".equals(method) && path.endsWith("/points/search/batch")) {
            writeJson(exchange, 200, Map.of("status", "ok", "result", List.of(List.of(sampleHit()), List.of(sampleHit()))));
            return;
        }
        writeJson(exchange, 404, Map.of("status", "error"));
    }

    private Map<String, Object> sampleHit() {
        return Map.of(
                "id", QdrantHttpSupport.toPointId("question:101"),
                "score", 0.92,
                "payload", Map.of(
                        "raw_id", "question:101",
                        "question_id", 101,
                        "subject", 1,
                        "q_type", 1,
                        "chapter", "交通标志",
                        "content", "限速标志含义",
                        "metadata", Map.of("sourceType", "biz_question", "regionCode", "ALL")));
    }

    private void writeJson(HttpExchange exchange, int status, Object payload) throws IOException {
        byte[] bytes = gson.toJson(payload).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private RecordedRequest lastRequest(String method, String path) {
        for (int i = requests.size() - 1; i >= 0; i--) {
            RecordedRequest r = requests.get(i);
            if (method.equals(r.method()) && path.equals(r.path())) {
                return r;
            }
        }
        throw new AssertionError("No request found for " + method + " " + path);
    }

    private static BizQuestion question(
            Long id, int subject, String chapter, String title, String licenseTypes, String regionCode) {
        BizQuestion q = new BizQuestion();
        q.setId(id);
        q.setSubject(subject);
        q.setQType(1);
        q.setChapter(chapter);
        q.setTitle(title);
        q.setAnswer("A");
        q.setLicenseTypes(licenseTypes);
        q.setRegionCode(regionCode);
        return q;
    }

    private record RecordedRequest(String method, String path, String query, String body) {
    }
}
