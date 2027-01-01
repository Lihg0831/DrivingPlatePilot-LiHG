package com.jiakao.ydt.rag.service;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.MilvusProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.rag.dto.RagHealthInfo;
import com.jiakao.ydt.rag.model.KnowledgeDocument;
import com.jiakao.ydt.rag.model.RagSearchHit;
import com.jiakao.ydt.rag.model.VectorRecord;
import io.milvus.client.MilvusServiceClient;
import io.milvus.grpc.CollectionSchema;
import io.milvus.grpc.DataType;
import io.milvus.grpc.DescribeCollectionResponse;
import io.milvus.grpc.FieldSchema;
import io.milvus.grpc.MutationResult;
import io.milvus.grpc.SearchResults;
import io.milvus.grpc.CheckHealthResponse;
import io.milvus.param.ConnectParam;
import io.milvus.param.IndexType;
import io.milvus.param.MetricType;
import io.milvus.param.R;
import io.milvus.param.RpcStatus;
import io.milvus.param.collection.CollectionSchemaParam;
import io.milvus.param.collection.CreateCollectionParam;
import io.milvus.param.collection.DescribeCollectionParam;
import io.milvus.param.collection.GetCollectionStatisticsParam;
import io.milvus.param.collection.HasCollectionParam;
import io.milvus.param.collection.LoadCollectionParam;
import io.milvus.grpc.GetCollectionStatisticsResponse;
import io.milvus.response.GetCollStatResponseWrapper;
import io.milvus.param.dml.DeleteParam;
import io.milvus.param.dml.InsertParam;
import io.milvus.param.dml.SearchParam;
import io.milvus.param.dml.UpsertParam;
import io.milvus.param.index.CreateIndexParam;
import io.milvus.response.SearchResultsWrapper;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Milvus adapter with lazy connection and collection initialization.
 */
@Component
@ConditionalOnProperty(prefix = "rag.vector-store", name = "provider", havingValue = "milvus")
public class MilvusRagVectorStore implements RagVectorStore {

    private static final Logger log = LoggerFactory.getLogger(MilvusRagVectorStore.class);

    private static final int ID_MAX_LENGTH = 128;
    private static final int CHAPTER_MAX_LENGTH = 512;
    private static final int DEFAULT_SHARDS = 2;
    private static final int DELETE_ID_BATCH_SIZE = 200;

    private final AiRagProperties aiRagProperties;
    private final RagProperties ragProperties;
    private final MilvusProperties milvusProperties;
    private final Supplier<MilvusServiceClient> clientFactory;
    private final Gson gson = new Gson();

    private volatile MilvusServiceClient milvusClient;

    @Autowired
    public MilvusRagVectorStore(
            AiRagProperties aiRagProperties,
            RagProperties ragProperties,
            MilvusProperties milvusProperties) {
        this(aiRagProperties, ragProperties, milvusProperties,
                () -> connect(milvusProperties));
    }

    MilvusRagVectorStore(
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
            requireSuccess(response, "检查 Milvus 连接失败");
            return null;
        });
    }

    @Override
    public RagHealthInfo checkHealth() {
        if (!aiRagProperties.isEnabled()) {
            return new RagHealthInfo(false, "RAG 未启用", null, null);
        }
        try {
            return withReconnect(client -> {
                R<CheckHealthResponse> health = client.checkHealth();
                if (health == null || health.getStatus() != 0
                        || (health.getData() != null && !health.getData().getIsHealthy())) {
                    return new RagHealthInfo(false, "Milvus 健康检查未通过", null, null);
                }
                Long rowCount = queryCollectionRowCount(client, ragProperties.getCollection());
                return new RagHealthInfo(true, "Milvus 连接正常", rowCount, null);
            });
        } catch (RuntimeException ex) {
            log.warn("milvus_health_check_failed errorType={}", ex.getClass().getSimpleName());
            return new RagHealthInfo(false, "Milvus 暂不可达，请检查向量库服务是否已启动", null, null);
        }
    }

    private Long queryCollectionRowCount(MilvusServiceClient client, String collectionName) {
        try {
            R<GetCollectionStatisticsResponse> stats = client.getCollectionStatistics(
                    GetCollectionStatisticsParam.newBuilder()
                            .withDatabaseName(milvusProperties.getDatabase())
                            .withCollectionName(collectionName)
                            .build());
            if (stats != null && stats.getStatus() == 0 && stats.getData() != null) {
                return new GetCollStatResponseWrapper(stats.getData()).getRowCount();
            }
        } catch (RuntimeException ignored) {
            // Statistics are best-effort; connectivity is already verified.
        }
        return null;
    }

    @Override
    public void deleteAll(Integer subject) {
        withReconnect(client -> {
            String expression = subject == null ? "question_id >= 0" : subjectExpression(subject);
            deleteByExpression(client, expression);
            return null;
        });
    }

    @Override
    public void deleteByIds(Collection<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        withReconnect(client -> {
            deleteByIds(client, ids);
            return null;
        });
    }

    @Override
    public void deleteBySubjectExcept(Integer subject, Collection<String> keepIds) {
        withReconnect(client -> {
            List<String> safeIds = keepIds == null ? List.of() : keepIds.stream()
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList();
            String scope = subject == null ? "question_id >= 0" : subjectExpression(subject);
            if (safeIds.isEmpty()) {
                deleteByExpression(client, scope);
                return null;
            }
            String values = safeIds.stream().map(this::quote).collect(Collectors.joining(","));
            deleteByExpression(client, scope + " && id not in [" + values + "]");
            return null;
        });
    }

    private void deleteByIds(MilvusServiceClient client, Collection<String> ids) {
        List<String> safeIds = ids.stream()
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        for (int start = 0; start < safeIds.size(); start += DELETE_ID_BATCH_SIZE) {
            int end = Math.min(start + DELETE_ID_BATCH_SIZE, safeIds.size());
            String values = safeIds.subList(start, end).stream()
                    .map(this::quote)
                    .collect(Collectors.joining(","));
            if (!values.isBlank()) {
                deleteByExpression(client, "id in [" + values + "]");
            }
        }
    }

    @Override
    public void upsert(List<VectorRecord> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        withReconnect(client -> {
            upsertRecords(client, records);
            return null;
        });
    }

    private void upsertRecords(MilvusServiceClient client, List<VectorRecord> records) {
        List<String> idValues = new ArrayList<>(records.size());
        List<List<Float>> vectors = new ArrayList<>(records.size());
        List<Long> questionIds = new ArrayList<>(records.size());
        List<Integer> subjects = new ArrayList<>(records.size());
        List<Integer> qTypes = new ArrayList<>(records.size());
        List<String> chapters = new ArrayList<>(records.size());
        List<String> contents = new ArrayList<>(records.size());
        List<JsonObject> metadata = new ArrayList<>(records.size());

        for (VectorRecord record : records) {
            KnowledgeDocument document = record.document();
            if (record.vector().size() != aiRagProperties.getVectorDimension()) {
                throw new BusinessException("Embedding 向量维度不匹配");
            }
            if (document.content().length() > ragProperties.getContentMaxLength()) {
                throw new BusinessException("知识片段超过 Milvus content 长度限制");
            }
            idValues.add(document.id());
            vectors.add(record.vector());
            questionIds.add(document.questionId());
            subjects.add(toMilvusInt8Value(document.subject()));
            qTypes.add(toMilvusInt8Value(document.qType()));
            chapters.add(document.chapter() == null ? "" : document.chapter());
            contents.add(document.content());
            metadata.add(gson.toJsonTree(document.metadata()).getAsJsonObject());
        }

        List<InsertParam.Field> fields = List.of(
                new InsertParam.Field("id", idValues),
                new InsertParam.Field("vector", vectors),
                new InsertParam.Field("question_id", questionIds),
                new InsertParam.Field("subject", subjects),
                new InsertParam.Field("q_type", qTypes),
                new InsertParam.Field("chapter", chapters),
                new InsertParam.Field("content", contents),
                new InsertParam.Field("metadata", metadata)
        );
        // Milvus native upsert replaces an existing primary key atomically;
        // deleting first would lose the old evidence if the replacement write failed.
        R<MutationResult> response = client.upsert(UpsertParam.newBuilder()
                .withDatabaseName(milvusProperties.getDatabase())
                .withCollectionName(ragProperties.getCollection())
                .withFields(fields)
                .build());
        requireSuccess(response, "Upsert Milvus 向量失败");
    }

    @Override
    public List<RagSearchHit> search(List<Float> queryVector, Integer subject, int limit) {
        if (queryVector == null || queryVector.size() != aiRagProperties.getVectorDimension()) {
            throw new BusinessException("查询向量维度不匹配");
        }
        return withReconnect(client -> searchOnce(client, queryVector, subject, limit));
    }

    private List<RagSearchHit> searchOnce(
            MilvusServiceClient client, List<Float> queryVector, Integer subject, int limit) {
        SearchParam.Builder builder = SearchParam.newBuilder()
                .withDatabaseName(milvusProperties.getDatabase())
                .withCollectionName(ragProperties.getCollection())
                .withVectorFieldName("vector")
                .withFloatVectors(List.of(queryVector))
                .withTopK(limit)
                .withMetricType(MetricType.COSINE)
                .withOutFields(List.of("question_id", "subject", "q_type", "chapter", "content", "metadata"))
                .withParams("{\"nprobe\":10}");
        if (subject != null) {
            builder.withExpr(subjectExpression(subject));
        }

        R<SearchResults> response = client.search(builder.build());
        requireSuccess(response, "Milvus 向量搜索失败");
        if (response.getData() == null || !response.getData().hasResults()) {
            return List.of();
        }
        SearchResultsWrapper wrapper = new SearchResultsWrapper(response.getData().getResults());
        List<SearchResultsWrapper.IDScore> scores = wrapper.getIDScore(0);
        if (scores == null || scores.isEmpty()) {
            return List.of();
        }
        List<?> questionIds = wrapper.getFieldData("question_id", 0);
        List<?> subjects = wrapper.getFieldData("subject", 0);
        List<?> qTypes = wrapper.getFieldData("q_type", 0);
        List<?> chapters = wrapper.getFieldData("chapter", 0);
        List<?> contents = wrapper.getFieldData("content", 0);
        List<?> metadata = wrapper.getFieldData("metadata", 0);

        List<RagSearchHit> hits = new ArrayList<>(scores.size());
        for (int i = 0; i < scores.size(); i++) {
            SearchResultsWrapper.IDScore score = scores.get(i);
            hits.add(new RagSearchHit(
                    score.getStrID(),
                    numberAsLong(valueAt(questionIds, i)),
                    numberAsInteger(valueAt(subjects, i)),
                    numberAsInteger(valueAt(qTypes, i)),
                    stringValue(valueAt(chapters, i)),
                    stringValue(valueAt(contents, i)),
                    metadataValue(valueAt(metadata, i)),
                    score.getScore()
            ));
        }
        return hits;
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

    /**
     * Recreates the lazy client once after a transport failure. The second
     * exception is returned with the first one suppressed so the original
     * cause remains diagnosable without exposing request data.
     */
    private <T> T withReconnect(Function<MilvusServiceClient, T> operation) {
        try {
            return operation.apply(client());
        } catch (RuntimeException first) {
            MilvusServiceClient failed = milvusClient;
            resetClient(failed);
            log.warn("Milvus 操作失败，正在重建客户端 errorType={}", first.getClass().getSimpleName());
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
                .withCollectionName(ragProperties.getCollection())
                .build());
        requireSuccess(hasResponse, "检查 Milvus collection 失败");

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
                .addFieldType(field("question_id", DataType.Int64).build())
                .addFieldType(field("subject", DataType.Int8).build())
                .addFieldType(field("q_type", DataType.Int8).build())
                .addFieldType(field("chapter", DataType.VarChar).withMaxLength(CHAPTER_MAX_LENGTH).build())
                .addFieldType(field("content", DataType.VarChar).withMaxLength(ragProperties.getContentMaxLength()).build())
                .addFieldType(field("metadata", DataType.JSON).build())
                .build();
        R<RpcStatus> response = client.createCollection(CreateCollectionParam.newBuilder()
                .withDatabaseName(milvusProperties.getDatabase())
                .withCollectionName(ragProperties.getCollection())
                .withDescription("Driving test question knowledge base")
                .withShardsNum(DEFAULT_SHARDS)
                .withSchema(schema)
                .build());
        requireSuccess(response, "创建 Milvus collection 失败");
    }

    private void validateExistingSchema(MilvusServiceClient client) {
        R<DescribeCollectionResponse> response = client.describeCollection(DescribeCollectionParam.newBuilder()
                .withDatabaseName(milvusProperties.getDatabase())
                .withCollectionName(ragProperties.getCollection())
                .build());
        requireSuccess(response, "读取 Milvus collection schema 失败");
        CollectionSchema schema = response.getData().getSchema();
        Map<String, FieldSchema> fields = schema.getFieldsList().stream()
                .collect(Collectors.toMap(FieldSchema::getName, field -> field));

        requireField(fields, "id", DataType.VarChar);
        requireField(fields, "vector", DataType.FloatVector);
        requireField(fields, "question_id", DataType.Int64);
        requireField(fields, "subject", DataType.Int8);
        requireField(fields, "q_type", DataType.Int8);
        requireField(fields, "chapter", DataType.VarChar);
        requireField(fields, "content", DataType.VarChar);
        requireField(fields, "metadata", DataType.JSON);
        String dimension = typeParam(fields.get("vector"), "dim");
        if (!String.valueOf(aiRagProperties.getVectorDimension()).equals(dimension)) {
            throw new BusinessException("Milvus collection vector 维度不匹配");
        }
    }

    private void createVectorIndex(MilvusServiceClient client) {
        int nlist = ragProperties.getIndex() == null ? 128 : ragProperties.getIndex().getNlist();
        R<RpcStatus> response = client.createIndex(CreateIndexParam.newBuilder()
                .withDatabaseName(milvusProperties.getDatabase())
                .withCollectionName(ragProperties.getCollection())
                .withFieldName("vector")
                .withIndexType(IndexType.IVF_FLAT)
                .withMetricType(MetricType.COSINE)
                .withExtraParam("{\"nlist\":" + nlist + "}")
                .withSyncMode(false)
                .build());
        requireSuccess(response, "创建 Milvus 向量索引失败");
    }

    private void createVectorIndexIfMissing(MilvusServiceClient client) {
        try {
            createVectorIndex(client);
        } catch (BusinessException e) {
            String message = e.getMessage() == null ? "" : e.getMessage().toLowerCase();
            if (!message.contains("already") && !message.contains("exist") && !message.contains("已存在")) {
                throw e;
            }
        }
    }

    private void loadCollection(MilvusServiceClient client) {
        R<RpcStatus> response = client.loadCollection(LoadCollectionParam.newBuilder()
                .withDatabaseName(milvusProperties.getDatabase())
                .withCollectionName(ragProperties.getCollection())
                .build());
        if (response.getStatus() != 0 && response.getStatus() != 65535) {
            throw new BusinessException("加载 Milvus collection 失败: " + response.getMessage());
        }
    }

    private void deleteByExpression(MilvusServiceClient client, String expression) {
        R<MutationResult> response = client.delete(DeleteParam.newBuilder()
                .withDatabaseName(milvusProperties.getDatabase())
                .withCollectionName(ragProperties.getCollection())
                .withExpr(expression)
                .build());
        requireSuccess(response, "删除 Milvus 向量失败");
    }

    private String subjectExpression(Integer subject) {
        if (!Integer.valueOf(1).equals(subject) && !Integer.valueOf(4).equals(subject)) {
            throw new BusinessException("subject 只能是 1 或 4");
        }
        return "subject == " + subject;
    }

    private String quote(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private io.milvus.param.collection.FieldType.Builder field(String name, DataType type) {
        return io.milvus.param.collection.FieldType.newBuilder()
                .withName(name)
                .withDataType(type);
    }

    private void requireField(Map<String, FieldSchema> fields, String name, DataType type) {
        FieldSchema field = fields.get(name);
        if (field == null || field.getDataType() != type) {
            throw new BusinessException("Milvus collection schema 不匹配: " + name);
        }
    }

    private String typeParam(FieldSchema field, String key) {
        if (field == null) {
            return "";
        }
        return field.getTypeParamsList().stream()
                .filter(pair -> key.equals(pair.getKey()))
                .map(pair -> pair.getValue())
                .findFirst()
                .orElse("");
    }

    static Integer toMilvusInt8Value(Integer value) {
        if (value == null) {
            throw new BusinessException("知识片段缺少数值字段");
        }
        if (value < Byte.MIN_VALUE || value > Byte.MAX_VALUE) {
            throw new BusinessException("知识片段数值字段超出 Milvus Int8 范围");
        }
        return value;
    }

    private Object valueAt(List<?> values, int index) {
        return values != null && index < values.size() ? values.get(index) : null;
    }

    private Long numberAsLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        return value == null ? null : Long.valueOf(value.toString());
    }

    private Integer numberAsInteger(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        return value == null ? null : Integer.valueOf(value.toString());
    }

    private String stringValue(Object value) {
        return value == null ? null : value.toString();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> metadataValue(Object value) {
        if (value == null) {
            return Map.of();
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> result = new HashMap<>();
            map.forEach((key, item) -> result.put(String.valueOf(key), item));
            return result;
        }
        if (value instanceof JsonObject jsonObject) {
            return gson.fromJson(jsonObject, Map.class);
        }
        return gson.fromJson(value.toString(), Map.class);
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
