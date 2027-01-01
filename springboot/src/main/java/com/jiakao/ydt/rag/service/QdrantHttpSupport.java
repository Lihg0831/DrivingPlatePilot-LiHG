package com.jiakao.ydt.rag.service;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.rag.config.QdrantProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.lang.reflect.Type;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Lightweight pure JDK 17 {@link HttpClient} REST client for Qdrant.
 * Performs zero network I/O during construction; connections are established lazily on demand.
 */
public class QdrantHttpSupport {

    private static final Logger log = LoggerFactory.getLogger(QdrantHttpSupport.class);
    private static final int DELETE_BATCH_SIZE = 200;
    private static final Type MAP_TYPE = new TypeToken<Map<String, Object>>() {}.getType();

    public record PayloadIndexSpec(String fieldName, String fieldSchema) {
    }

    public record ScoredPoint(String id, float score, Map<String, Object> payload) {
    }

    public static final List<PayloadIndexSpec> STANDARD_PAYLOAD_INDEXES = List.of(
            new PayloadIndexSpec("raw_id", "keyword"),
            new PayloadIndexSpec("subject", "integer"),
            new PayloadIndexSpec("question_id", "integer"),
            new PayloadIndexSpec("doc_id", "integer"),
            new PayloadIndexSpec("category", "keyword"),
            new PayloadIndexSpec("license_types", "keyword"),
            new PayloadIndexSpec("region_code", "keyword")
    );

    private final QdrantProperties properties;
    private final Gson gson;
    private volatile HttpClient httpClient;

    public QdrantHttpSupport(QdrantProperties properties) {
        this(properties, new Gson());
    }

    QdrantHttpSupport(QdrantProperties properties, Gson gson) {
        this.properties = Objects.requireNonNull(properties, "properties");
        this.gson = Objects.requireNonNull(gson, "gson");
    }

    public static String toPointId(String rawId) {
        Objects.requireNonNull(rawId, "rawId");
        return UUID.nameUUIDFromBytes(rawId.getBytes(StandardCharsets.UTF_8)).toString();
    }

    public void ensureCollection(
            String collectionName,
            int vectorDimension,
            List<PayloadIndexSpec> indexes) {
        String encoded = encodeSegment(collectionName);
        HttpResponse<String> getResp = send("GET", "/collections/" + encoded, null);
        if (getResp.statusCode() == 200) {
            validateExistingDimension(collectionName, getResp.body(), vectorDimension);
            return;
        }
        if (getResp.statusCode() != 404) {
            throw new BusinessException("检查 Qdrant 集合失败: HTTP " + getResp.statusCode());
        }

        Map<String, Object> vectors = new LinkedHashMap<>();
        vectors.put("size", vectorDimension);
        vectors.put("distance", "Cosine");
        Map<String, Object> createBody = new LinkedHashMap<>();
        createBody.put("vectors", vectors);

        HttpResponse<String> createResp = send("PUT", "/collections/" + encoded, createBody);
        if (createResp.statusCode() != 200 && createResp.statusCode() != 201 && createResp.statusCode() != 409) {
            throw new BusinessException("创建 Qdrant 集合失败: HTTP " + createResp.statusCode());
        }

        if (indexes != null) {
            for (PayloadIndexSpec spec : indexes) {
                Map<String, Object> indexBody = new LinkedHashMap<>();
                indexBody.put("field_name", spec.fieldName());
                indexBody.put("field_schema", spec.fieldSchema());
                HttpResponse<String> idxResp = send(
                        "PUT", "/collections/" + encoded + "/index?wait=true", indexBody);
                if (idxResp.statusCode() != 200 && idxResp.statusCode() != 201 && idxResp.statusCode() != 409) {
                    throw new BusinessException("创建 Qdrant payload 索引失败 ("
                            + spec.fieldName() + "): HTTP " + idxResp.statusCode());
                }
            }
        }
    }

    public boolean isServerReachable() {
        HttpResponse<String> resp = send("GET", "/collections", null);
        return resp.statusCode() >= 200 && resp.statusCode() < 300;
    }

    public Long getCollectionPointsCount(String collectionName) {
        try {
            HttpResponse<String> resp = send("GET", "/collections/" + encodeSegment(collectionName), null);
            if (resp.statusCode() != 200 || resp.body() == null || resp.body().isBlank()) {
                return null;
            }
            JsonObject root = JsonParser.parseString(resp.body()).getAsJsonObject();
            JsonObject result = asObject(root, "result");
            if (result != null && result.has("points_count") && !result.get("points_count").isJsonNull()) {
                return result.get("points_count").getAsLong();
            }
        } catch (RuntimeException ignored) {
            // Point count is best-effort for health reporting.
        }
        return null;
    }

    public void upsertPoints(String collectionName, List<Map<String, Object>> points) {
        if (points == null || points.isEmpty()) {
            return;
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("points", points);
        HttpResponse<String> resp = send(
                "PUT", "/collections/" + encodeSegment(collectionName) + "/points?wait=true", body);
        requireOk(resp, "写入 Qdrant 向量失败");
    }

    public void deleteByPointIds(String collectionName, List<String> pointIds) {
        if (pointIds == null || pointIds.isEmpty()) {
            return;
        }
        List<String> distinct = pointIds.stream().filter(Objects::nonNull).distinct().toList();
        for (int start = 0; start < distinct.size(); start += DELETE_BATCH_SIZE) {
            int end = Math.min(start + DELETE_BATCH_SIZE, distinct.size());
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("points", distinct.subList(start, end));
            HttpResponse<String> resp = send(
                    "POST", "/collections/" + encodeSegment(collectionName) + "/points/delete?wait=true", body);
            requireOk(resp, "按 ID 删除 Qdrant 向量失败");
        }
    }

    public void deleteByFilter(String collectionName, Map<String, Object> filter) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("filter", filter == null ? Map.of() : filter);
        HttpResponse<String> resp = send(
                "POST", "/collections/" + encodeSegment(collectionName) + "/points/delete?wait=true", body);
        requireOk(resp, "按条件删除 Qdrant 向量失败");
    }

    public List<ScoredPoint> search(
            String collectionName,
            List<Float> queryVector,
            Map<String, Object> filter,
            int limit) {
        Map<String, Object> body = buildSearchEntry(queryVector, filter, limit);
        HttpResponse<String> resp = send(
                "POST", "/collections/" + encodeSegment(collectionName) + "/points/search", body);
        requireOk(resp, "Qdrant 向量检索失败");
        if (resp.body() == null || resp.body().isBlank()) {
            return List.of();
        }
        JsonObject root = JsonParser.parseString(resp.body()).getAsJsonObject();
        JsonElement resultEl = root.get("result");
        if (resultEl == null || !resultEl.isJsonArray()) {
            return List.of();
        }
        return parseScoredPointArray(resultEl);
    }

    public List<List<ScoredPoint>> searchBatch(
            String collectionName,
            List<Map<String, Object>> searches) {
        if (searches == null || searches.isEmpty()) {
            return List.of();
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("searches", searches);
        HttpResponse<String> resp = send(
                "POST", "/collections/" + encodeSegment(collectionName) + "/points/search/batch", body);
        requireOk(resp, "Qdrant 批量向量检索失败");
        if (resp.body() == null || resp.body().isBlank()) {
            return List.of();
        }
        JsonObject root = JsonParser.parseString(resp.body()).getAsJsonObject();
        JsonElement resultEl = root.get("result");
        if (resultEl == null || !resultEl.isJsonArray()) {
            return List.of();
        }
        List<List<ScoredPoint>> batchOut = new ArrayList<>();
        for (JsonElement inner : resultEl.getAsJsonArray()) {
            if (inner != null && inner.isJsonArray()) {
                batchOut.add(parseScoredPointArray(inner));
            } else {
                batchOut.add(List.of());
            }
        }
        return batchOut;
    }

    public Map<String, Object> buildSearchEntry(
            List<Float> queryVector,
            Map<String, Object> filter,
            int limit) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("vector", queryVector);
        entry.put("limit", limit);
        entry.put("with_payload", true);
        entry.put("with_vector", false);
        if (filter != null && !filter.isEmpty()) {
            entry.put("filter", filter);
        }
        return entry;
    }

    private List<ScoredPoint> parseScoredPointArray(JsonElement arrayEl) {
        List<ScoredPoint> list = new ArrayList<>();
        for (JsonElement el : arrayEl.getAsJsonArray()) {
            if (el == null || !el.isJsonObject()) {
                continue;
            }
            JsonObject obj = el.getAsJsonObject();
            String id = obj.has("id") && !obj.get("id").isJsonNull() ? obj.get("id").getAsString() : "";
            float score = obj.has("score") && !obj.get("score").isJsonNull() ? obj.get("score").getAsFloat() : 0f;
            Map<String, Object> payload = Map.of();
            if (obj.has("payload") && obj.get("payload").isJsonObject()) {
                Map<String, Object> parsed = gson.fromJson(obj.get("payload"), MAP_TYPE);
                if (parsed != null) {
                    payload = parsed;
                }
            }
            list.add(new ScoredPoint(id, score, payload));
        }
        return list;
    }

    private void validateExistingDimension(String collectionName, String body, int expectedDimension) {
        if (body == null || body.isBlank()) {
            return;
        }
        try {
            JsonObject root = JsonParser.parseString(body).getAsJsonObject();
            JsonObject result = asObject(root, "result");
            JsonObject config = asObject(result, "config");
            JsonObject params = asObject(config, "params");
            JsonObject vectors = asObject(params, "vectors");
            if (vectors != null && vectors.has("size") && !vectors.get("size").isJsonNull()) {
                int actual = vectors.get("size").getAsInt();
                if (actual != expectedDimension) {
                    throw new BusinessException("Qdrant collection " + collectionName
                            + " vector 维度不匹配: expected=" + expectedDimension + ", actual=" + actual);
                }
            }
        } catch (BusinessException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.debug("qdrant_dimension_inspect_skipped collection={} error={}",
                    collectionName, ex.getClass().getSimpleName());
        }
    }

    private HttpResponse<String> send(String method, String path, Object bodyObj) {
        long timeoutMs = Math.max(500L, properties.getTimeoutMs());
        URI uri = URI.create(properties.baseUrl() + path);
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofMillis(timeoutMs));
        String apiKey = properties.getApiKey();
        if (apiKey != null && !apiKey.isBlank()) {
            builder.header("api-key", apiKey.trim());
        }
        if (bodyObj == null) {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            String json = gson.toJson(bodyObj);
            builder.header("Content-Type", "application/json");
            builder.method(method, HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
        }

        try {
            return client(timeoutMs).send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BusinessException("Qdrant 请求被中断");
        } catch (IOException ex) {
            throw new BusinessException("Qdrant 服务请求失败: " + ex.getClass().getSimpleName());
        }
    }

    private HttpClient client(long timeoutMs) {
        HttpClient current = httpClient;
        if (current == null) {
            synchronized (this) {
                current = httpClient;
                if (current == null) {
                    current = HttpClient.newBuilder()
                            .connectTimeout(Duration.ofMillis(timeoutMs))
                            .build();
                    httpClient = current;
                }
            }
        }
        return current;
    }

    private void requireOk(HttpResponse<String> resp, String message) {
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new BusinessException(message + ": HTTP " + resp.statusCode());
        }
    }

    private static JsonObject asObject(JsonObject parent, String key) {
        if (parent == null || !parent.has(key) || !parent.get(key).isJsonObject()) {
            return null;
        }
        return parent.getAsJsonObject(key);
    }

    private static String encodeSegment(String raw) {
        return URLEncoder.encode(Objects.requireNonNull(raw, "collectionName"), StandardCharsets.UTF_8)
                .replace("+", "%20");
    }
}
