package com.jiakao.ydt.rag.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.entity.BizKnowledgeChunk;
import com.jiakao.ydt.entity.BizKnowledgeDocument;
import com.jiakao.ydt.mapper.BizKnowledgeChunkMapper;
import com.jiakao.ydt.mapper.BizKnowledgeDocumentMapper;
import com.jiakao.ydt.rag.doc.DocumentChunkDraft;
import com.jiakao.ydt.rag.doc.DocumentParserService;
import com.jiakao.ydt.rag.doc.DocumentTextChunker;
import com.jiakao.ydt.rag.doc.ParsedDocument;
import com.jiakao.ydt.rag.dto.KnowledgeChunkVO;
import com.jiakao.ydt.rag.dto.KnowledgeDocumentVO;
import com.jiakao.ydt.rag.dto.RagDocumentStats;
import com.jiakao.ydt.rag.model.DocumentVectorRecord;
import com.jiakao.ydt.security.SecurityUser;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Manages uploaded general knowledge documents (PDF/DOCX/MD/TXT), persisted chunks,
 * enable/disable vector lifecycle, and bounded async Milvus indexing.
 */
@Service
public class KnowledgeDocumentService implements RagIndexService.RagDocumentStatsProvider {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeDocumentService.class);
    private static final int MAX_TITLE_LENGTH = 200;
    private static final int MAX_ERROR_LENGTH = 500;

    private final AiRagProperties aiRagProperties;
    private final RagProperties ragProperties;
    private final BizKnowledgeDocumentMapper documentMapper;
    private final BizKnowledgeChunkMapper chunkMapper;
    private final DocumentParserService parserService;
    private final DocumentTextChunker chunker;
    private final EmbeddingClient embeddingClient;
    private final DocumentVectorStore documentVectorStore;
    private final ExecutorService docIndexExecutor;
    private final Set<Long> indexingDocIds = ConcurrentHashMap.newKeySet();

    @Autowired
    public KnowledgeDocumentService(
            AiRagProperties aiRagProperties,
            RagProperties ragProperties,
            BizKnowledgeDocumentMapper documentMapper,
            BizKnowledgeChunkMapper chunkMapper,
            DocumentParserService parserService,
            DocumentTextChunker chunker,
            EmbeddingClient embeddingClient,
            DocumentVectorStore documentVectorStore) {
        this.aiRagProperties = Objects.requireNonNull(aiRagProperties, "aiRagProperties");
        this.ragProperties = Objects.requireNonNull(ragProperties, "ragProperties");
        this.documentMapper = Objects.requireNonNull(documentMapper, "documentMapper");
        this.chunkMapper = Objects.requireNonNull(chunkMapper, "chunkMapper");
        this.parserService = Objects.requireNonNull(parserService, "parserService");
        this.chunker = Objects.requireNonNull(chunker, "chunker");
        this.embeddingClient = Objects.requireNonNull(embeddingClient, "embeddingClient");
        this.documentVectorStore = Objects.requireNonNull(documentVectorStore, "documentVectorStore");
        AtomicInteger seq = new AtomicInteger(1);
        this.docIndexExecutor = new ThreadPoolExecutor(
                1,
                2,
                60L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(8),
                r -> {
                    Thread t = new Thread(r, "rag-doc-index-" + seq.getAndIncrement());
                    t.setDaemon(true);
                    return t;
                });
    }

    @PreDestroy
    public void shutdown() {
        docIndexExecutor.shutdownNow();
    }

    public KnowledgeDocumentVO upload(
            MultipartFile file,
            String rawTitle,
            String rawCategory,
            Integer rawSubject,
            Integer chunkSize,
            Integer chunkOverlap,
            boolean autoIndex,
            SecurityUser user) {
        if (user == null || user.getId() == null) {
            throw new BusinessException(401, "未登录");
        }
        String category = normalizeCategory(rawCategory);
        int subject = normalizeSubject(rawSubject);

        ParsedDocument parsed = parserService.parse(file);
        checkDuplicateSha256(parsed.fileSha256());

        int effectiveChunkSize = chunkSize == null ? ragProperties.getDocument().getChunk().getMaxSize() : chunkSize;
        int effectiveChunkOverlap = chunkOverlap == null ? ragProperties.getDocument().getChunk().getOverlap() : chunkOverlap;
        List<DocumentChunkDraft> drafts = chunker.chunk(parsed, effectiveChunkSize, effectiveChunkOverlap);

        String originalName = safeFileName(file.getOriginalFilename());
        String title = resolveTitle(rawTitle, originalName);

        BizKnowledgeDocument doc = saveDocumentAndChunks(
                title, originalName, parsed, file.getSize(), category, subject,
                effectiveChunkSize, effectiveChunkOverlap, drafts, user.getId());

        if (autoIndex && aiRagProperties.isEnabled()) {
            triggerAsyncIndex(doc.getId());
            BizKnowledgeDocument refreshed = documentMapper.selectById(doc.getId());
            return KnowledgeDocumentVO.from(refreshed != null ? refreshed : doc);
        }
        return KnowledgeDocumentVO.from(doc);
    }

    @Transactional(rollbackFor = Exception.class)
    protected BizKnowledgeDocument saveDocumentAndChunks(
            String title,
            String fileName,
            ParsedDocument parsed,
            long fileSize,
            String category,
            int subject,
            int chunkSize,
            int chunkOverlap,
            List<DocumentChunkDraft> drafts,
            Long uploadedBy) {
        LocalDateTime now = LocalDateTime.now();
        BizKnowledgeDocument doc = new BizKnowledgeDocument();
        doc.setTitle(title);
        doc.setFileName(fileName);
        doc.setFileType(parsed.fileType());
        doc.setFileSize(Math.max(0L, fileSize));
        doc.setFileSha256(parsed.fileSha256());
        doc.setCategory(category);
        doc.setSubject(subject);
        doc.setChunkSize(chunkSize);
        doc.setChunkOverlap(chunkOverlap);
        doc.setChunkCount(drafts.size());
        doc.setIndexedChunkCount(0);
        doc.setStatus("UPLOADED");
        doc.setEnabled(true);
        doc.setLastError(null);
        doc.setUploadedBy(uploadedBy);
        doc.setCreateTime(now);
        doc.setUpdateTime(now);
        documentMapper.insert(doc);

        for (DocumentChunkDraft draft : drafts) {
            BizKnowledgeChunk chunk = new BizKnowledgeChunk();
            chunk.setDocId(doc.getId());
            chunk.setChunkIndex(draft.chunkIndex());
            chunk.setVectorId("doc:" + doc.getId() + ":chunk:" + draft.chunkIndex());
            chunk.setHeading(draft.heading());
            chunk.setContent(draft.content());
            chunk.setCharCount(draft.charCount());
            chunk.setContentHash(draft.contentHash());
            chunk.setIndexed(false);
            chunk.setCreateTime(now);
            chunkMapper.insert(chunk);
        }
        return doc;
    }

    public Page<KnowledgeDocumentVO> page(
            long current,
            long size,
            String keyword,
            String category,
            Integer subject,
            String status,
            Boolean enabled) {
        long safeCurrent = Math.max(1L, current);
        long safeSize = Math.max(1L, Math.min(100L, size));
        LambdaQueryWrapper<BizKnowledgeDocument> q = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim();
            q.and(w -> w.like(BizKnowledgeDocument::getTitle, kw).or().like(BizKnowledgeDocument::getFileName, kw));
        }
        if (category != null && !category.isBlank()) {
            q.eq(BizKnowledgeDocument::getCategory, normalizeCategory(category));
        }
        if (subject != null) {
            q.eq(BizKnowledgeDocument::getSubject, normalizeSubject(subject));
        }
        if (status != null && !status.isBlank()) {
            q.eq(BizKnowledgeDocument::getStatus, status.trim().toUpperCase());
        }
        if (enabled != null) {
            q.eq(BizKnowledgeDocument::getEnabled, enabled);
        }
        q.orderByDesc(BizKnowledgeDocument::getId);
        Page<BizKnowledgeDocument> raw = documentMapper.selectPage(new Page<>(safeCurrent, safeSize), q);
        Page<KnowledgeDocumentVO> out = new Page<>(raw.getCurrent(), raw.getSize(), raw.getTotal());
        out.setRecords(raw.getRecords() == null ? List.of() : raw.getRecords().stream().map(KnowledgeDocumentVO::from).toList());
        return out;
    }

    public Page<KnowledgeChunkVO> chunks(Long docId, long current, long size) {
        requireDoc(docId);
        long safeCurrent = Math.max(1L, current);
        long safeSize = Math.max(1L, Math.min(100L, size));
        Page<BizKnowledgeChunk> raw = chunkMapper.selectPage(
                new Page<>(safeCurrent, safeSize),
                new LambdaQueryWrapper<BizKnowledgeChunk>()
                        .eq(BizKnowledgeChunk::getDocId, docId)
                        .orderByAsc(BizKnowledgeChunk::getChunkIndex));
        Page<KnowledgeChunkVO> out = new Page<>(raw.getCurrent(), raw.getSize(), raw.getTotal());
        out.setRecords(raw.getRecords() == null ? List.of() : raw.getRecords().stream().map(KnowledgeChunkVO::from).toList());
        return out;
    }

    public KnowledgeDocumentVO setEnabled(Long docId, boolean enabled) {
        BizKnowledgeDocument doc = requireDoc(docId);
        doc.setEnabled(enabled);
        doc.setUpdateTime(LocalDateTime.now());
        if (!enabled) {
            if (aiRagProperties.isEnabled()) {
                try {
                    documentVectorStore.deleteByDocId(docId);
                } catch (RuntimeException ex) {
                    log.warn("doc_disable_milvus_delete_failed docId={} errorType={}", docId, ex.getClass().getSimpleName());
                }
            }
            doc.setIndexedChunkCount(0);
            if ("INDEXED".equals(doc.getStatus()) || "PARTIAL".equals(doc.getStatus())) {
                doc.setStatus("UPLOADED");
            }
            documentMapper.updateById(doc);
            chunkMapper.update(null, new UpdateWrapper<BizKnowledgeChunk>()
                    .eq("doc_id", docId)
                    .set("indexed", false));
            return KnowledgeDocumentVO.from(doc);
        }

        documentMapper.updateById(doc);
        if (aiRagProperties.isEnabled()) {
            triggerAsyncIndex(docId);
        }
        BizKnowledgeDocument refreshed = documentMapper.selectById(docId);
        return KnowledgeDocumentVO.from(refreshed != null ? refreshed : doc);
    }

    public KnowledgeDocumentVO reindex(Long docId) {
        BizKnowledgeDocument doc = requireDoc(docId);
        if (!aiRagProperties.isEnabled()) {
            throw new BusinessException("RAG 功能未启用，暂无法建立向量索引");
        }
        if (!Boolean.TRUE.equals(doc.getEnabled())) {
            throw new BusinessException("该文档已停用，请先启用后再重建索引");
        }
        triggerAsyncIndex(docId);
        BizKnowledgeDocument refreshed = documentMapper.selectById(docId);
        return KnowledgeDocumentVO.from(refreshed != null ? refreshed : doc);
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(Long docId) {
        requireDoc(docId);
        if (aiRagProperties.isEnabled()) {
            try {
                documentVectorStore.deleteByDocId(docId);
            } catch (RuntimeException ex) {
                log.warn("doc_delete_milvus_failed docId={} errorType={}", docId, ex.getClass().getSimpleName());
            }
        }
        chunkMapper.delete(new QueryWrapper<BizKnowledgeChunk>().eq("doc_id", docId));
        documentMapper.deleteById(docId);
    }

    public void triggerAsyncIndex(Long docId) {
        if (!indexingDocIds.add(docId)) {
            throw new BusinessException("该文档正在建立索引，请稍后再试");
        }
        BizKnowledgeDocument doc = requireDoc(docId);
        doc.setStatus("INDEXING");
        doc.setLastError(null);
        doc.setUpdateTime(LocalDateTime.now());
        documentMapper.updateById(doc);

        try {
            docIndexExecutor.submit(() -> {
                try {
                    indexDocumentInternal(docId);
                } finally {
                    indexingDocIds.remove(docId);
                }
            });
        } catch (RejectedExecutionException ex) {
            indexingDocIds.remove(docId);
            doc.setStatus("FAILED");
            doc.setLastError("文档索引队列已满，请稍后重试");
            documentMapper.updateById(doc);
            throw new BusinessException("文档索引队列已满，请稍后重试");
        }
    }

    /** Synchronous helper exposed for deterministic unit tests. */
    public void indexDocumentSync(Long docId) {
        indexDocumentInternal(docId);
    }

    private void indexDocumentInternal(Long docId) {
        BizKnowledgeDocument doc = documentMapper.selectById(docId);
        if (doc == null || !Boolean.TRUE.equals(doc.getEnabled())) {
            return;
        }
        try {
            documentVectorStore.ensureReady();
            List<BizKnowledgeChunk> chunks = chunkMapper.selectList(
                    new LambdaQueryWrapper<BizKnowledgeChunk>()
                            .eq(BizKnowledgeChunk::getDocId, docId)
                            .orderByAsc(BizKnowledgeChunk::getChunkIndex));
            if (chunks == null || chunks.isEmpty()) {
                doc.setStatus("FAILED");
                doc.setLastError("文档无可用切片");
                doc.setUpdateTime(LocalDateTime.now());
                documentMapper.updateById(doc);
                return;
            }

            // Clear stale vectors for this doc before writing updated chunks
            documentVectorStore.deleteByDocId(docId);

            int batchSize = Math.max(1, aiRagProperties.getEmbeddingBatchSize());
            int indexed = 0;
            int failed = 0;
            String firstFailure = null;

            for (int start = 0; start < chunks.size(); start += batchSize) {
                int end = Math.min(start + batchSize, chunks.size());
                List<BizKnowledgeChunk> batch = chunks.subList(start, end);
                try {
                    List<String> texts = batch.stream().map(c -> formatChunkForEmbedding(doc, c)).toList();
                    List<List<Float>> vectors = embeddingClient.embed(texts);
                    if (vectors == null || vectors.size() != batch.size()) {
                        throw new BusinessException("Embedding 返回数量与切片数不一致");
                    }
                    List<DocumentVectorRecord> records = new ArrayList<>(batch.size());
                    for (int i = 0; i < batch.size(); i++) {
                        BizKnowledgeChunk chunk = batch.get(i);
                        Map<String, Object> meta = new LinkedHashMap<>();
                        meta.put("sourceType", "document");
                        meta.put("docId", doc.getId());
                        meta.put("fileName", doc.getFileName());
                        meta.put("fileType", doc.getFileType());
                        meta.put("category", doc.getCategory());
                        meta.put("chunkIndex", chunk.getChunkIndex());
                        meta.put("contentHash", chunk.getContentHash());
                        records.add(new DocumentVectorRecord(
                                chunk.getVectorId(),
                                doc.getId(),
                                chunk.getChunkIndex(),
                                doc.getCategory(),
                                doc.getSubject() == null ? 0 : doc.getSubject(),
                                doc.getTitle(),
                                chunk.getHeading(),
                                chunk.getContent(),
                                meta,
                                vectors.get(i)));
                    }
                    documentVectorStore.upsert(records);
                    for (BizKnowledgeChunk chunk : batch) {
                        chunk.setIndexed(true);
                        chunkMapper.updateById(chunk);
                    }
                    indexed += batch.size();
                } catch (Exception ex) {
                    failed += batch.size();
                    if (firstFailure == null) {
                        firstFailure = safeError(ex);
                    }
                }
            }

            doc.setIndexedChunkCount(indexed);
            if (failed == 0) {
                doc.setStatus("INDEXED");
                doc.setLastError(null);
            } else if (indexed > 0) {
                doc.setStatus("PARTIAL");
                doc.setLastError(firstFailure);
            } else {
                doc.setStatus("FAILED");
                doc.setLastError(firstFailure);
            }
            doc.setUpdateTime(LocalDateTime.now());
            documentMapper.updateById(doc);
        } catch (RuntimeException ex) {
            log.warn("doc_index_failed docId={} errorType={}", docId, ex.getClass().getSimpleName());
            doc.setStatus("FAILED");
            doc.setLastError(safeError(ex));
            doc.setUpdateTime(LocalDateTime.now());
            documentMapper.updateById(doc);
        }
    }

    @Override
    public RagDocumentStats summarize() {
        List<BizKnowledgeDocument> docs = documentMapper.selectList(
                new LambdaQueryWrapper<BizKnowledgeDocument>()
                        .select(BizKnowledgeDocument::getEnabled,
                                BizKnowledgeDocument::getStatus,
                                BizKnowledgeDocument::getChunkCount,
                                BizKnowledgeDocument::getIndexedChunkCount));
        if (docs == null || docs.isEmpty()) {
            return RagDocumentStats.empty();
        }
        int totalDocs = docs.size();
        int enabledDocs = 0;
        int indexedDocs = 0;
        int totalChunks = 0;
        int indexedChunks = 0;
        for (BizKnowledgeDocument d : docs) {
            if (Boolean.TRUE.equals(d.getEnabled())) {
                enabledDocs++;
            }
            if ("INDEXED".equals(d.getStatus()) || "PARTIAL".equals(d.getStatus())) {
                indexedDocs++;
            }
            totalChunks += d.getChunkCount() == null ? 0 : d.getChunkCount();
            indexedChunks += d.getIndexedChunkCount() == null ? 0 : d.getIndexedChunkCount();
        }
        return new RagDocumentStats(totalDocs, enabledDocs, indexedDocs, totalChunks, indexedChunks);
    }

    private void checkDuplicateSha256(String sha256) {
        List<BizKnowledgeDocument> existing = documentMapper.selectList(
                new LambdaQueryWrapper<BizKnowledgeDocument>()
                        .eq(BizKnowledgeDocument::getFileSha256, sha256)
                        .last("LIMIT 1"));
        if (existing != null && !existing.isEmpty()) {
            for (BizKnowledgeDocument item : existing) {
                if (Objects.equals(sha256, item.getFileSha256())) {
                    throw new BusinessException("相同内容的文档已存在（《" + item.getTitle() + "》），请勿重复上传");
                }
            }
        }
    }

    private BizKnowledgeDocument requireDoc(Long docId) {
        if (docId == null) {
            throw new BusinessException("文档 ID 不能为空");
        }
        BizKnowledgeDocument doc = documentMapper.selectById(docId);
        if (doc == null) {
            throw new BusinessException("文档不存在");
        }
        return doc;
    }

    private static String formatChunkForEmbedding(BizKnowledgeDocument doc, BizKnowledgeChunk chunk) {
        StringBuilder sb = new StringBuilder();
        sb.append("[驾考知识文档]\n");
        sb.append("标题：").append(doc.getTitle()).append('\n');
        if (chunk.getHeading() != null && !chunk.getHeading().isBlank()) {
            sb.append("小节：").append(chunk.getHeading()).append('\n');
        }
        sb.append(chunk.getContent());
        return sb.toString();
    }

    private static String normalizeCategory(String raw) {
        if (raw == null || raw.isBlank()) {
            return "GENERAL";
        }
        String upper = raw.trim().toUpperCase();
        if (!MilvusDocumentVectorStore.ALLOWED_CATEGORIES.contains(upper)) {
            throw new BusinessException("不支持的文档分类：" + raw);
        }
        return upper;
    }

    private static int normalizeSubject(Integer raw) {
        if (raw == null) {
            return 0;
        }
        if (raw < 0 || raw > 4) {
            throw new BusinessException("适用科目必须为 0（通用）或 1-4");
        }
        return raw;
    }

    private static String safeFileName(String original) {
        if (original == null || original.isBlank()) {
            return "document.txt";
        }
        String cleaned = original.replace('\\', '/');
        int slash = cleaned.lastIndexOf('/');
        String base = slash >= 0 ? cleaned.substring(slash + 1) : cleaned;
        return base.length() <= 255 ? base : base.substring(0, 255);
    }

    private static String resolveTitle(String rawTitle, String fileName) {
        String candidate = (rawTitle != null && !rawTitle.isBlank()) ? rawTitle.trim() : stripExtension(fileName);
        if (candidate.isBlank()) {
            candidate = "未命名知识文档";
        }
        return candidate.length() <= MAX_TITLE_LENGTH ? candidate : candidate.substring(0, MAX_TITLE_LENGTH);
    }

    private static String stripExtension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : fileName;
    }

    private static String safeError(Exception ex) {
        String msg = ex.getMessage();
        if (msg == null || msg.isBlank()) {
            msg = ex.getClass().getSimpleName();
        }
        String norm = msg.replaceAll("[\\r\\n\\t]+", " ").trim();
        return norm.length() <= MAX_ERROR_LENGTH ? norm : norm.substring(0, MAX_ERROR_LENGTH);
    }
}
