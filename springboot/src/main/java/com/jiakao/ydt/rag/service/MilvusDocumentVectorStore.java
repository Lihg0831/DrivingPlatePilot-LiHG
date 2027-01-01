package com.jiakao.ydt.rag.service;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.MilvusProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.rag.model.DocumentVectorRecord;
import com.jiakao.ydt.rag.model.RagSearchHit;
import io.milvus.client.MilvusServiceClient;
import io.milvus.grpc.CheckHealthResponse;
import io.milvus.grpc.CollectionSchema;
import io.milvus.grpc.DataType;
import io.milvus.grpc.DescribeCollectionResponse;
import io.milvus.grpc.FieldSchema;
import io.milvus.grpc.MutationResult;
import io.milvus.grpc.SearchResults;
import io.milvus.param.ConnectParam;
import io.milvus.param.IndexType;
import io.milvus.param.MetricType;
import io.milvus.param.R;
import io.milvus.param.RpcStatus;
import io.milvus.param.collection.CollectionSchemaParam;
import io.milvus.param.collection.CreateCollectionParam;
import io.milvus.param.collection.DescribeCollectionParam;
import io.milvus.param.collection.FieldType;
import io.milvus.param.collection.HasCollectionParam;
import io.milvus.param.collection.LoadCollectionParam;
import io.milvus.param.dml.DeleteParam;
import io.milvus.param.dml.InsertParam;
import io.milvus.param.dml.SearchParam;
import io.milvus.param.dml.UpsertParam;
import io.milvus.param.index.CreateIndexParam;
import io.milvus.response.SearchResultsWrapper;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Milvus adapter for the dedicated {@code ydt_driving_documents} collection.
 * Completely isolated from the legacy {@code ydt_driving_knowledge} question collection.
 */
@Component
@ConditionalOnProperty(prefix = "rag.vector-store", name = "provider", havingValue = "milvus")
public class MilvusDocumentVectorStore implements DocumentVectorStore {

    private static final Logger log = LoggerFactory.getLogger(MilvusDocumentVectorStore.class);

    public static final Set<String> ALLOWED_CATEGORIES = Set.of(
            "TRAFFIC_LAW", "SUBJECT2", "SUBJECT3", "EXAM_GUIDE", "SCHOOL_POLICY", "GENERAL");

    private static final int ID_MAX_LENGTH = 128;
    private static final int CATEGORY_MAX_LENGTH = 64;
    private static final int TITLE_MAX_LENGTH = 256;
    private static final int HEADING_MAX_LENGTH = 256;
    private static final int DEFAULT_SHARDS = 2;

    private final AiRagProperties aiRagProperties;
    private final RagProperties ragProperties;
    private final MilvusProperties milvusProperties;
    private final Supplier<MilvusServiceClient> clientFactory;
    private final Gson gson = new Gson();
    private volatile MilvusServiceClient milvusClient;

    @Autowired
    public MilvusDocumentVectorStore(
            AiRagProperties aiRagProperties,
            RagProperties ragProperties,
            MilvusProperties milvusProperties) {
        this(aiRagProperties, ragProperties, milvusProperties, () -> connect(milvusProperties));
    }

    MilvusDocumentVectorStore(
            AiRagProperties aiRagProperties,
            RagProperties ragProperties,
            MilvusProperties milvusProperties,
            Supplier<MilvusServiceClient> clientFactory) {
        this.aiRagProperties = Objects.requireNonNull(aiRagProperties, "aiRagProperties");
        this.ragProperties = Objects.requireNonNull(ragProperties, "ragProperties");
        this.milvusProperties = Objects.requireNonNull(milvusProperties, "milvusProperties");
        this.clientFactory = Objects.requireNonNull(clientFactory, "clientFactory");
    }

    @Override
    public void ensureReady() {
        withReconnect(client -> {
            R<CheckHealthResponse> response = client.checkHealth();
            requireSuccess(response, "检查 Milvus 文档集合连接失败");
            return null;
        });
    }

    @Override
    public void upsert(List<DocumentVectorRecord> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        withReconnect(client -> {
            upsertRecords(client, records);
            return null;
        });
    }

    @Override
    public void deleteByDocId(Long docId) {
        if (docId == null) {
            return;
        }
        withReconnect(client -> {
            R<MutationResult> resp = client.delete(DeleteParam.newBuilder()
                    .withDatabaseName(milvusProperties.getDatabase())
                    .withCollectionName(ragProperties.getDocCollection())
                    .withExpr("doc_id == " + docId)
                    .build());
            requireSuccess(resp, "删除 Milvus 文档向量失败");
            return null;
        });
    }

    @Override
    public List<RagSearchHit> search(List<Float> queryVector, Integer subject, String category, int limit) {
        if (queryVector == null || queryVector.size() != aiRagProperties.getVectorDimension()) {
            throw new BusinessException("查询向量维度不匹配");
        }
        return withReconnect(client -> searchOnce(client, queryVector, subject, category, limit));
    }

    private void upsertRecords(MilvusServiceClient client, List<DocumentVectorRecord> records) {
        List<String> ids = new ArrayList<>(records.size());
        List<List<Float>> vectors = new ArrayList<>(records.size());
        List<Long> docIds = new ArrayList<>(records.size());
        List<Integer> chunkIndexes = new ArrayList<>(records.size());
        List<String> categories = new ArrayList<>(records.size());
        List<Integer> subjects = new ArrayList<>(records.size());
        List<String> titles = new ArrayList<>(records.size());
        List<String> headings = new ArrayList<>(records.size());
        List<String> contents = new ArrayList<>(records.size());
        List<JsonObject> metadata = new ArrayList<>(records.size());

        for (DocumentVectorRecord r : records) {
            if (r.vector().size() != aiRagProperties.getVectorDimension()) {
                throw new BusinessException("Embedding 向量维度不匹配");
            }
            if (r.content().length() > ragProperties.getContentMaxLength()) {
                throw new BusinessException("文档切片超过 Milvus content 长度限制");
            }
            ids.add(r.vectorId());
            vectors.add(r.vector());
            docIds.add(r.docId());
            chunkIndexes.add(r.chunkIndex());
            categories.add(clamp(r.category(), CATEGORY_MAX_LENGTH));
            subjects.add(r.subject());
            titles.add(clamp(r.title(), TITLE_MAX_LENGTH));
            headings.add(clamp(r.heading(), HEADING_MAX_LENGTH));
            contents.add(r.content());
            metadata.add(gson.toJsonTree(r.metadata()).getAsJsonObject());
        }

        List<InsertParam.Field> fields = List.of(
                new InsertParam.Field("id", ids),
                new InsertParam.Field("vector", vectors),
                new InsertParam.Field("doc_id", docIds),
                new InsertParam.Field("chunk_index", chunkIndexes),
                new InsertParam.Field("category", categories),
                new InsertParam.Field("subject", subjects),
                new InsertParam.Field("title", titles),
                new InsertParam.Field("heading", headings),
                new InsertParam.Field("content", contents),
                new InsertParam.Field("metadata", metadata)
        );
        R<MutationResult> response = client.upsert(UpsertParam.newBuilder()
                .withDatabaseName(milvusProperties.getDatabase())
                .withCollectionName(ragProperties.getDocCollection())
                .withFields(fields)
                .build());
        requireSuccess(response, "Upsert Milvus 文档向量失败");
    }

    private List<RagSearchHit> searchOnce(
            MilvusServiceClient client,
            List<Float> queryVector,
            Integer subject,
            String category,
            int limit) {
        SearchParam.Builder builder = SearchParam.newBuilder()
                .withDatabaseName(milvusProperties.getDatabase())
                .withCollectionName(ragProperties.getDocCollection())
                .withVectorFieldName("vector")
                .withFloatVectors(List.of(queryVector))
                .withTopK(limit)
                .withMetricType(MetricType.COSINE)
                .withOutFields(List.of("doc_id", "chunk_index", "category", "subject", "title", "heading", "content", "metadata"))
                .withParams("{\"nprobe\":10}");

        String expr = buildSearchExpr(subject, category);
        if (!expr.isEmpty()) {
            builder.withExpr(expr);
        }

        R<SearchResults> response = client.search(builder.build());
        requireSuccess(response, "Milvus 文档向量检索失败");
        if (response.getData() == null || !response.getData().hasResults()) {
            return List.of();
        }
        SearchResultsWrapper wrapper = new SearchResultsWrapper(response.getData().getResults());
        List<SearchResultsWrapper.IDScore> scores = wrapper.getIDScore(0);
        if (scores == null || scores.isEmpty()) {
            return List.of();
        }
        List<?> docIds = wrapper.getFieldData("doc_id", 0);
        List<?> chunkIndexes = wrapper.getFieldData("chunk_index", 0);
        List<?> categories = wrapper.getFieldData("category", 0);
        List<?> subjects = wrapper.getFieldData("subject", 0);
        List<?> titles = wrapper.getFieldData("title", 0);
        List<?> headings = wrapper.getFieldData("heading", 0);
        List<?> contents = wrapper.getFieldData("content", 0);
        List<?> metadata = wrapper.getFieldData("metadata", 0);

        List<RagSearchHit> hits = new ArrayList<>(scores.size());
        for (int i = 0; i < scores.size(); i++) {
            SearchResultsWrapper.IDScore score = scores.get(i);
            hits.add(RagSearchHit.documentHit(
                    score.getStrID(),
                    asLong(valueAt(docIds, i)),
                    asInteger(valueAt(subjects, i)),
                    asString(valueAt(titles, i)),
                    asString(valueAt(categories, i)),
                    asInteger(valueAt(chunkIndexes, i)),
                    asString(valueAt(headings, i)),
                    asString(valueAt(contents, i)),
                    asMetadata(valueAt(metadata, i)),
                    score.getScore()));
        }
        return hits;
    }

    static String buildSearchExpr(Integer subject, String category) {
        List<String> clauses = new ArrayList<>();
        if (subject != null) {
            if (subject < 0 || subject > 4) {
                throw new BusinessException("subject 取值不合法");
            }
            if (subject == 0) {
                clauses.add("subject == 0");
            } else {
                clauses.add("(subject == 0 || subject == " + subject + ")");
            }
        }
        if (category != null && !category.isBlank()) {
            String upper = category.trim().toUpperCase();
            if (!ALLOWED_CATEGORIES.contains(upper)) {
                throw new BusinessException("不支持的文档分类: " + category);
            }
            clauses.add("category == \"" + upper + "\"");
        }
        return String.join(" && ", clauses);
    }

    @PreDestroy
    public void close() {
        MilvusServiceClient client = milvusClient;
        milvusClient = null;
        if (client != null) {
            try {
                client.close(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private <T> T withReconnect(Function<MilvusServiceClient, T> operation) {
        try {
            return operation.apply(client());
        } catch (RuntimeException first) {
            MilvusServiceClient failed = milvusClient;
            resetClient(failed);
            log.warn("Milvus 文档集合操作失败，正在重建客户端 errorType={}", first.getClass().getSimpleName());
            try {
                return operation.apply(client());
            } catch (RuntimeException second) {
                second.addSuppressed(first);
                throw second;
            }
        }
    }

    private synchronized void resetClient(MilvusServiceClient failed) {
        if (failed == null || milvusClient != failed) {
            return;
        }
        milvusClient = null;
        try {
            failed.close(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private MilvusServiceClient client() {
        if (!aiRagProperties.isEnabled()) {
            throw new BusinessException("RAG 功能未启用");
        }
        MilvusServiceClient current = milvusClient;
        if (current == null) {
            synchronized (this) {
                current = milvusClient;
                if (current == null) {
                    current = clientFactory.get();
                    if (current == null) {
                        throw new BusinessException("Milvus 客户端创建失败");
                    }
                    try {
                        initializeCollection(current);
                    } catch (RuntimeException e) {
                        try {
                            current.close(1000);
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                        }
                        throw e;
                    }
                    milvusClient = current;
                }
            }
        }
        return current;
    }

    private void initializeCollection(MilvusServiceClient client) {
        R<Boolean> hasResponse = client.hasCollection(HasCollectionParam.newBuilder()
                .withDatabaseName(milvusProperties.getDatabase())
                .withCollectionName(ragProperties.getDocCollection())
                .build());
        requireSuccess(hasResponse, "检查 Milvus 文档 collection 失败");

        if (!Boolean.TRUE.equals(hasResponse.getData())) {
            createCollection(client);
            createVectorIndex(client);
        } else {
            validateExistingSchema(client);
            createVectorIndexIfMissing(client);
        }
        loadCollection(client);
    }

    private void createCollection(MilvusServiceClient client) {
        CollectionSchemaParam schema = CollectionSchemaParam.newBuilder()
                .withEnableDynamicField(false)
                .addFieldType(field("id", DataType.VarChar).withPrimaryKey(true).withMaxLength(ID_MAX_LENGTH).build())
                .addFieldType(field("vector", DataType.FloatVector).withDimension(aiRagProperties.getVectorDimension()).build())
                .addFieldType(field("doc_id", DataType.Int64).build())
                .addFieldType(field("chunk_index", DataType.Int32).build())
                .addFieldType(field("category", DataType.VarChar).withMaxLength(CATEGORY_MAX_LENGTH).build())
                .addFieldType(field("subject", DataType.Int8).build())
                .addFieldType(field("title", DataType.VarChar).withMaxLength(TITLE_MAX_LENGTH).build())
                .addFieldType(field("heading", DataType.VarChar).withMaxLength(HEADING_MAX_LENGTH).build())
                .addFieldType(field("content", DataType.VarChar).withMaxLength(ragProperties.getContentMaxLength()).build())
                .addFieldType(field("metadata", DataType.JSON).build())
                .build();
        R<RpcStatus> response = client.createCollection(CreateCollectionParam.newBuilder()
                .withDatabaseName(milvusProperties.getDatabase())
                .withCollectionName(ragProperties.getDocCollection())
                .withDescription("Driving test uploaded document chunks knowledge base")
                .withShardsNum(DEFAULT_SHARDS)
                .withSchema(schema)
                .build());
        requireSuccess(response, "创建 Milvus 文档 collection 失败");
    }

    private void validateExistingSchema(MilvusServiceClient client) {
        R<DescribeCollectionResponse> response = client.describeCollection(DescribeCollectionParam.newBuilder()
                .withDatabaseName(milvusProperties.getDatabase())
                .withCollectionName(ragProperties.getDocCollection())
                .build());
        requireSuccess(response, "读取 Milvus 文档 collection schema 失败");
        CollectionSchema schema = response.getData().getSchema();
        Map<String, FieldSchema> fields = schema.getFieldsList().stream()
                .collect(Collectors.toMap(FieldSchema::getName, f -> f));
        requireField(fields, "id", DataType.VarChar);
        requireField(fields, "vector", DataType.FloatVector);
        requireField(fields, "doc_id", DataType.Int64);
        requireField(fields, "chunk_index", DataType.Int32);
        requireField(fields, "category", DataType.VarChar);
        requireField(fields, "subject", DataType.Int8);
        requireField(fields, "title", DataType.VarChar);
        requireField(fields, "heading", DataType.VarChar);
        requireField(fields, "content", DataType.VarChar);
        requireField(fields, "metadata", DataType.JSON);
        String dim = fields.get("vector").getTypeParamsList().stream()
                .filter(p -> "dim".equals(p.getKey()))
                .map(p -> p.getValue())
                .findFirst()
                .orElse("");
        if (!String.valueOf(aiRagProperties.getVectorDimension()).equals(dim)) {
            throw new BusinessException("Milvus 文档 collection vector 维度不匹配");
        }
    }

    private void createVectorIndex(MilvusServiceClient client) {
        int nlist = ragProperties.getIndex() == null ? 128 : ragProperties.getIndex().getNlist();
        R<RpcStatus> response = client.createIndex(CreateIndexParam.newBuilder()
                .withDatabaseName(milvusProperties.getDatabase())
                .withCollectionName(ragProperties.getDocCollection())
                .withFieldName("vector")
                .withIndexType(IndexType.IVF_FLAT)
                .withMetricType(MetricType.COSINE)
                .withExtraParam("{\"nlist\":" + nlist + "}")
                .withSyncMode(false)
                .build());
        requireSuccess(response, "创建 Milvus 文档向量索引失败");
    }

    private void createVectorIndexIfMissing(MilvusServiceClient client) {
        try {
            createVectorIndex(client);
        } catch (BusinessException e) {
            String msg = e.getMessage() == null ? "" : e.getMessage().toLowerCase();
            if (!msg.contains("already") && !msg.contains("exist") && !msg.contains("已存在")) {
                throw e;
            }
        }
    }

    private void loadCollection(MilvusServiceClient client) {
        R<RpcStatus> response = client.loadCollection(LoadCollectionParam.newBuilder()
                .withDatabaseName(milvusProperties.getDatabase())
                .withCollectionName(ragProperties.getDocCollection())
                .build());
        if (response.getStatus() != 0 && response.getStatus() != 65535) {
            throw new BusinessException("加载 Milvus 文档 collection 失败: " + response.getMessage());
        }
    }

    private static FieldType.Builder field(String name, DataType type) {
        return FieldType.newBuilder().withName(name).withDataType(type);
    }

    private static void requireField(Map<String, FieldSchema> fields, String name, DataType type) {
        FieldSchema f = fields.get(name);
        if (f == null || f.getDataType() != type) {
            throw new BusinessException("Milvus 文档 collection schema 不匹配: " + name);
        }
    }

    private static String clamp(String value, int maxLen) {
        if (value == null) return "";
        return value.length() <= maxLen ? value : value.substring(0, maxLen);
    }

    private static Object valueAt(List<?> values, int idx) {
        return values != null && idx < values.size() ? values.get(idx) : null;
    }

    private static Long asLong(Object val) {
        if (val instanceof Number n) return n.longValue();
        return val == null ? null : Long.valueOf(val.toString());
    }

    private static Integer asInteger(Object val) {
        if (val instanceof Number n) return n.intValue();
        return val == null ? null : Integer.valueOf(val.toString());
    }

    private static String asString(Object val) {
        return val == null ? "" : val.toString();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> asMetadata(Object val) {
        if (val == null) return Map.of();
        if (val instanceof Map<?, ?> map) {
            Map<String, Object> out = new HashMap<>();
            map.forEach((k, v) -> out.put(String.valueOf(k), v));
            return out;
        }
        if (val instanceof JsonObject jo) {
            return gson.fromJson(jo, Map.class);
        }
        return gson.fromJson(val.toString(), Map.class);
    }

    private <T> void requireSuccess(R<T> response, String message) {
        if (response == null || response.getStatus() != 0) {
            String detail = response == null ? "empty response" : response.getMessage();
            throw new BusinessException(message + ": " + detail);
        }
    }

    private static MilvusServiceClient connect(MilvusProperties properties) {
        ConnectParam.Builder builder = ConnectParam.newBuilder()
                .withHost(properties.getHost())
                .withPort(properties.getPort())
                .withDatabaseName(properties.getDatabase())
                .withConnectTimeout(properties.getTimeout(), TimeUnit.MILLISECONDS);
        if (properties.getUsername() != null && !properties.getUsername().isBlank()) {
            builder.withAuthorization(properties.getUsername(), properties.getPassword());
        }
        return new MilvusServiceClient(builder.build());
    }
}
