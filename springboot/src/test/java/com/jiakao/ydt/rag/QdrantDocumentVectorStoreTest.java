package com.jiakao.ydt.rag;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.rag.config.QdrantProperties;
import com.jiakao.ydt.rag.model.DocumentVectorRecord;
import com.jiakao.ydt.rag.model.RagSearchHit;
import com.jiakao.ydt.rag.service.QdrantDocumentVectorStore;
import com.jiakao.ydt.rag.service.QdrantHttpSupport;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class QdrantDocumentVectorStoreTest {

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
        ragProperties.setDocCollection("ydt_driving_documents");
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void createsDualDocCollectionAndTagsGeneralDocsWithAllLicenseAndRegion() {
        QdrantDocumentVectorStore store = new QdrantDocumentVectorStore(aiRagProperties, ragProperties, qdrantProperties);

        DocumentVectorRecord generalDoc = new DocumentVectorRecord(
                "doc:5:chunk:0",
                5L,
                0,
                "TRAFFIC_LAW",
                0,
                "新交规扣分手册",
                "第1章 扣分标准",
                "酒驾一次记12分。",
                Map.of("sourceType", "document", "docId", 5L),
                List.of(0.1f, 0.2f, 0.3f));

        DocumentVectorRecord scopedDoc = new DocumentVectorRecord(
                "doc:6:chunk:0",
                6L,
                0,
                "SCHOOL_POLICY",
                1,
                "北京大车增驾政策",
                "增驾条件",
                "北京A1/A2增驾要求。",
                Map.of("sourceType", "document", "docId", 6L, "licenseTypes", List.of("A"), "regionCode", "bj"),
                List.of(0.4f, 0.5f, 0.6f));

        store.upsert(List.of(generalDoc, scopedDoc));

        assertThat(store.providerName()).isEqualTo("qdrant");
        assertThat(requests).anySatisfy(r -> {
            assertThat(r.method()).isEqualTo("PUT");
            assertThat(r.path()).isEqualTo("/collections/ydt_driving_documents");
        });

        RecordedRequest upsertReq = lastRequest("PUT", "/collections/ydt_driving_documents/points");
        JsonArray points = JsonParser.parseString(upsertReq.body()).getAsJsonObject().getAsJsonArray("points");
        assertThat(points).hasSize(2);

        JsonObject p0 = points.get(0).getAsJsonObject();
        assertThat(p0.get("id").getAsString()).isEqualTo(QdrantHttpSupport.toPointId("doc:5:chunk:0"));
        JsonObject payload0 = p0.getAsJsonObject("payload");
        assertThat(payload0.get("raw_id").getAsString()).isEqualTo("doc:5:chunk:0");
        assertThat(payload0.getAsJsonArray("license_types").toString()).contains("ALL");
        assertThat(payload0.get("region_code").getAsString()).isEqualTo("ALL");

        JsonObject payload1 = points.get(1).getAsJsonObject().getAsJsonObject("payload");
        assertThat(payload1.getAsJsonArray("license_types").toString()).contains("A");
        assertThat(payload1.get("region_code").getAsString()).isEqualTo("BJ");
    }

    @Test
    void supportsFilteredSearchSearchBatchDeleteByDocIdAndDeleteByMetadata() {
        collectionExists.set(true);
        QdrantDocumentVectorStore store = new QdrantDocumentVectorStore(aiRagProperties, ragProperties, qdrantProperties);

        List<RagSearchHit> hits = store.search(
                List.of(0.1f, 0.2f, 0.3f), 1, "TRAFFIC_LAW", "A", "BJ", 5);
        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).id()).isEqualTo("doc:5:chunk:0");
        assertThat(hits.get(0).sourceType()).isEqualTo("DOCUMENT");
        assertThat(hits.get(0).documentId()).isEqualTo(5L);
        assertThat(hits.get(0).title()).isEqualTo("新交规扣分手册");

        RecordedRequest searchReq = lastRequest("POST", "/collections/ydt_driving_documents/points/search");
        assertThat(searchReq.body())
                .contains("\"subject\"")
                .contains("\"TRAFFIC_LAW\"")
                .contains("\"license_types\"")
                .contains("\"A\"")
                .contains("\"ALL\"")
                .contains("\"region_code\"")
                .contains("\"BJ\"");

        List<List<RagSearchHit>> batchHits = store.searchBatch(
                List.of(List.of(0.1f, 0.2f, 0.3f)), 1, "TRAFFIC_LAW", "C1", null, 3);
        assertThat(batchHits).hasSize(1);
        assertThat(batchHits.get(0)).hasSize(1);

        store.deleteByDocId(5L);
        RecordedRequest delDocReq = lastRequest("POST", "/collections/ydt_driving_documents/points/delete");
        assertThat(delDocReq.body()).contains("\"doc_id\"").contains("5");

        store.deleteByMetadata("category", "TRAFFIC_LAW");
        RecordedRequest delMetaReq = lastRequest("POST", "/collections/ydt_driving_documents/points/delete");
        assertThat(delMetaReq.body()).contains("\"category\"").contains("\"TRAFFIC_LAW\"");
    }

    private void handleRequest(HttpExchange exchange) throws IOException {
        String method = exchange.getRequestMethod();
        String path = exchange.getRequestURI().getPath();
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        requests.add(new RecordedRequest(method, path, body));

        if ("GET".equals(method) && "/collections/ydt_driving_documents".equals(path)) {
            if (!collectionExists.get()) {
                writeJson(exchange, 404, Map.of("status", Map.of("error", "Not found")));
            } else {
                writeJson(exchange, 200, Map.of(
                        "status", "ok",
                        "result", Map.of("config", Map.of("params", Map.of("vectors", Map.of("size", 3))))));
            }
            return;
        }
        if ("PUT".equals(method) && "/collections/ydt_driving_documents".equals(path)) {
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
            writeJson(exchange, 200, Map.of("status", "ok", "result", List.of(sampleDocHit())));
            return;
        }
        if ("POST".equals(method) && path.endsWith("/points/search/batch")) {
            writeJson(exchange, 200, Map.of("status", "ok", "result", List.of(List.of(sampleDocHit()))));
            return;
        }
        writeJson(exchange, 404, Map.of("status", "error"));
    }

    private Map<String, Object> sampleDocHit() {
        return Map.of(
                "id", QdrantHttpSupport.toPointId("doc:5:chunk:0"),
                "score", 0.89,
                "payload", Map.of(
                        "raw_id", "doc:5:chunk:0",
                        "doc_id", 5,
                        "chunk_index", 0,
                        "category", "TRAFFIC_LAW",
                        "subject", 0,
                        "title", "新交规扣分手册",
                        "heading", "第1章 扣分标准",
                        "content", "酒驾一次记12分。",
                        "metadata", Map.of("sourceType", "document", "regionCode", "ALL")));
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

    private record RecordedRequest(String method, String path, String body) {
    }
}
