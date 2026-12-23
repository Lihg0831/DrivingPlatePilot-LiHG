package com.jiakao.ydt.rag;

import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.entity.BizKnowledgeChunk;
import com.jiakao.ydt.entity.BizKnowledgeDocument;
import com.jiakao.ydt.mapper.BizKnowledgeChunkMapper;
import com.jiakao.ydt.mapper.BizKnowledgeDocumentMapper;
import com.jiakao.ydt.rag.doc.DocumentParserService;
import com.jiakao.ydt.rag.doc.DocumentTextChunker;
import com.jiakao.ydt.rag.dto.KnowledgeDocumentVO;
import com.jiakao.ydt.rag.model.DocumentVectorRecord;
import com.jiakao.ydt.rag.model.RagSearchHit;
import com.jiakao.ydt.rag.service.DocumentVectorStore;
import com.jiakao.ydt.rag.service.EmbeddingClient;
import com.jiakao.ydt.rag.service.KnowledgeDocumentService;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class KnowledgeDocumentServiceTest {

    private AiRagProperties aiRag;
    private RagProperties rag;
    private BizKnowledgeDocumentMapper docMapper;
    private BizKnowledgeChunkMapper chunkMapper;
    private RecordingDocVectorStore vectorStore;
    private RecordingEmbedding embedding;
    private KnowledgeDocumentService service;
    private SecurityUser admin;

    private final List<BizKnowledgeDocument> storedDocs = new ArrayList<>();
    private final List<BizKnowledgeChunk> storedChunks = new ArrayList<>();
    private final AtomicLong docIdSeq = new AtomicLong(1);
    private final AtomicLong chunkIdSeq = new AtomicLong(1);

    @BeforeEach
    void setUp() {
        aiRag = new AiRagProperties();
        aiRag.setEnabled(true);
        aiRag.setVectorDimension(3);
        aiRag.setEmbeddingBatchSize(10);

        rag = new RagProperties();
        docMapper = mock(BizKnowledgeDocumentMapper.class);
        chunkMapper = mock(BizKnowledgeChunkMapper.class);
        vectorStore = new RecordingDocVectorStore();
        embedding = new RecordingEmbedding();
        admin = new SecurityUser(1L, "admin", "", "ADMIN", null, true);

        doAnswer(inv -> {
            BizKnowledgeDocument d = inv.getArgument(0);
            d.setId(docIdSeq.getAndIncrement());
            storedDocs.add(d);
            return 1;
        }).when(docMapper).insert(any(BizKnowledgeDocument.class));

        doAnswer(inv -> {
            BizKnowledgeDocument d = inv.getArgument(0);
            for (int i = 0; i < storedDocs.size(); i++) {
                if (storedDocs.get(i).getId().equals(d.getId())) {
                    storedDocs.set(i, d);
                    return 1;
                }
            }
            return 0;
        }).when(docMapper).updateById(any(BizKnowledgeDocument.class));

        when(docMapper.selectById(any(Long.class))).thenAnswer(inv -> {
            Long id = inv.getArgument(0);
            return storedDocs.stream().filter(d -> d.getId().equals(id)).findFirst().orElse(null);
        });

        when(docMapper.selectList(any())).thenAnswer(inv -> new ArrayList<>(storedDocs));

        doAnswer(inv -> {
            BizKnowledgeChunk c = inv.getArgument(0);
            c.setId(chunkIdSeq.getAndIncrement());
            storedChunks.add(c);
            return 1;
        }).when(chunkMapper).insert(any(BizKnowledgeChunk.class));

        when(chunkMapper.selectList(any())).thenAnswer(inv -> new ArrayList<>(storedChunks));

        service = new KnowledgeDocumentService(
                aiRag,
                rag,
                docMapper,
                chunkMapper,
                new DocumentParserService(rag),
                new DocumentTextChunker(rag),
                embedding,
                vectorStore);
    }

    @Test
    void uploadsParsesChunksPersistsAndIndexesDocumentSynchronouslyInTestMode() {
        String md = "# 驾校退费指南\n报名后未参加科目一培训的学员可以申请全额退费。";
        MockMultipartFile file = new MockMultipartFile(
                "file", "refund.md", "text/markdown", md.getBytes(StandardCharsets.UTF_8));

        KnowledgeDocumentVO vo = service.upload(file, "驾校退费指南", "SCHOOL_POLICY", 0, 500, 50, false, admin);
        service.indexDocumentSync(vo.id());

        BizKnowledgeDocument saved = storedDocs.get(0);
        assertThat(saved.getStatus()).isEqualTo("INDEXED");
        assertThat(saved.getChunkCount()).isEqualTo(1);
        assertThat(saved.getIndexedChunkCount()).isEqualTo(1);
        assertThat(vectorStore.upserted).hasSize(1);
        assertThat(vectorStore.upserted.get(0).category()).isEqualTo("SCHOOL_POLICY");
        assertThat(vectorStore.upserted.get(0).title()).isEqualTo("驾校退费指南");
    }

    @Test
    void rejectsDuplicateDocumentBySha256() {
        String text = "科目二坡道定点停车与起步技巧要点说明。";
        MockMultipartFile first = new MockMultipartFile("file", "hill.txt", "text/plain", text.getBytes(StandardCharsets.UTF_8));
        service.upload(first, "坡道起步", "SUBJECT2", 2, 500, 50, false, admin);

        MockMultipartFile dup = new MockMultipartFile("file", "hill-copy.txt", "text/plain", text.getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> service.upload(dup, "坡道起步2", "SUBJECT2", 2, 500, 50, false, admin))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("已存在");
    }

    @Test
    void disablingDocumentRemovesMilvusVectorsAndDeletingCleansMetadataAndVectors() {
        MockMultipartFile file = new MockMultipartFile(
                "file", "guide.txt", "text/plain", "夜间通过无信号灯路口交替使用远近光灯。".getBytes(StandardCharsets.UTF_8));
        KnowledgeDocumentVO vo = service.upload(file, "灯光指南", "SUBJECT3", 3, 500, 50, false, admin);
        service.indexDocumentSync(vo.id());

        service.setEnabled(vo.id(), false);
        assertThat(vectorStore.deletedDocIds).contains(vo.id());
        assertThat(storedDocs.get(0).getEnabled()).isFalse();
        assertThat(storedDocs.get(0).getIndexedChunkCount()).isZero();

        service.delete(vo.id());
        assertThat(vectorStore.deletedDocIds).filteredOn(id -> id.equals(vo.id())).hasSizeGreaterThanOrEqualTo(2);
    }

    @Test
    void preservesUploadedChunksWhenRagIsDisabled() {
        aiRag.setEnabled(false);
        MockMultipartFile file = new MockMultipartFile(
                "file", "offline.txt", "text/plain", "科三直线行驶目视远方微调方向盘。".getBytes(StandardCharsets.UTF_8));

        KnowledgeDocumentVO vo = service.upload(file, "直线行驶", "SUBJECT3", 3, 500, 50, true, admin);

        assertThat(vo.status()).isEqualTo("UPLOADED");
        assertThat(storedChunks).hasSize(1);
        assertThat(vectorStore.upserted).isEmpty();
    }

    private static final class RecordingEmbedding implements EmbeddingClient {
        @Override
        public List<List<Float>> embed(List<String> texts) {
            return texts.stream().map(t -> List.of(0.2f, 0.3f, 0.4f)).toList();
        }

        @Override
        public List<Float> embedQuery(String query) {
            return List.of(0.2f, 0.3f, 0.4f);
        }
    }

    private static final class RecordingDocVectorStore implements DocumentVectorStore {
        final List<DocumentVectorRecord> upserted = new ArrayList<>();
        final List<Long> deletedDocIds = new ArrayList<>();

        @Override
        public void ensureReady() {
        }

        @Override
        public void upsert(List<DocumentVectorRecord> records) {
            upserted.addAll(records);
        }

        @Override
        public void deleteByDocId(Long docId) {
            deletedDocIds.add(docId);
        }

        @Override
        public List<RagSearchHit> search(List<Float> queryVector, Integer subject, String category, int limit) {
            return List.of();
        }
    }
}
