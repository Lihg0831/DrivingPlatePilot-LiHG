package com.jiakao.ydt.rag;

import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.dto.AiSource;
import com.jiakao.ydt.rag.dto.RagSearchItem;
import com.jiakao.ydt.rag.dto.RagSearchRequest;
import com.jiakao.ydt.rag.dto.RagSearchResponse;
import com.jiakao.ydt.rag.service.RagContextAssembler;
import com.jiakao.ydt.rag.service.RagSearchService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RagContextAssemblerTest {

    private AiRagProperties aiRagProperties;
    private RagProperties ragProperties;
    private RagSearchService ragSearchService;
    private RagContextAssembler assembler;

    @BeforeEach
    void setUp() {
        aiRagProperties = new AiRagProperties();
        aiRagProperties.setEnabled(true);
        ragProperties = new RagProperties();
        ragProperties.setTopK(3);
        ragProperties.setContentMaxLength(80);
        ragSearchService = mock(RagSearchService.class);
        assembler = new RagContextAssembler(aiRagProperties, ragProperties, ragSearchService);
    }

    @Test
    void assemblesEvidenceAndInfersSubjectFromQuestion() {
        RagSearchItem item = item("question:42", 42L, 4, "安全驾驶", "题目：夜间行车应如何使用灯光？\n答案：A\n解析：应按规定使用灯光。", 0.91f);
        when(ragSearchService.search(new RagSearchRequest("科目四夜间行车", 4, 3)))
                .thenReturn(new RagSearchResponse("科目四夜间行车", 4, 3, List.of(item)));

        RagContextAssembler.RagContext context = assembler.assemble("科目四夜间行车", null);

        assertThat(context.subject()).isEqualTo(4);
        assertThat(context.promptText()).contains("question:42", "安全驾驶", "答案：A");
        assertThat(context.sources()).containsExactly(new AiSource("question:42", 42L, 4, "安全驾驶", 0.91f));
        verify(ragSearchService).search(new RagSearchRequest("科目四夜间行车", 4, 3));
    }

    @Test
    void usesExplicitSubjectAndTruncatesLongEvidence() {
        RagSearchItem item = item("question:7", 7L, 1, "交通信号", "0123456789ABCDEFGHIJ", 0.88f);
        when(ragSearchService.search(new RagSearchRequest("信号灯", 1, 3)))
                .thenReturn(new RagSearchResponse("信号灯", 1, 3, List.of(item)));
        ragProperties.setContentMaxLength(10);

        RagContextAssembler.RagContext context = assembler.assemble("信号灯", 1);

        assertThat(context.subject()).isEqualTo(1);
        assertThat(context.promptText()).contains("0123456789").doesNotContain("ABCDEFGHIJ");
        assertThat(context.sources()).hasSize(1);
    }

    @Test
    void keepsTheWholeRetrievedPromptWithinTheConfiguredContextBudget() {
        aiRagProperties.setMaxContextChars(220);
        RagSearchItem first = item("question:1", 1L, 1, "交通信号", "第一条证据".repeat(80), 0.95f);
        RagSearchItem second = item("question:2", 2L, 1, "安全驾驶", "第二条证据".repeat(80), 0.90f);
        when(ragSearchService.search(new RagSearchRequest("科目一重点", 1, 3)))
                .thenReturn(new RagSearchResponse("科目一重点", 1, 3, List.of(first, second)));

        RagContextAssembler.RagContext context = assembler.assemble("科目一重点", 1);

        assertThat(context.promptText().length()).isLessThanOrEqualTo(220);
        assertThat(context.sources()).isNotEmpty();
    }

    @Test
    void returnsEmptyContextWhenRagIsDisabled() {
        aiRagProperties.setEnabled(false);

        RagContextAssembler.RagContext context = assembler.assemble("科目一交通信号", 1);

        assertThat(context.promptText()).isBlank();
        assertThat(context.sources()).isEmpty();
        verify(ragSearchService, never()).search(any());
    }

    @Test
    void returnsEmptyContextWhenSearchHasNoHitsOrFails() {
        when(ragSearchService.search(new RagSearchRequest("报名材料", null, 3)))
                .thenReturn(new RagSearchResponse("报名材料", null, 3, List.of()));

        RagContextAssembler.RagContext empty = assembler.assemble("报名材料", null);

        assertThat(empty.promptText()).isBlank();
        assertThat(empty.sources()).isEmpty();

        when(ragSearchService.search(new RagSearchRequest("网络异常", null, 3)))
                .thenThrow(new IllegalStateException("Milvus unavailable"));

        RagContextAssembler.RagContext failed = assembler.assemble("网络异常", null);

        assertThat(failed.promptText()).isBlank();
        assertThat(failed.sources()).isEmpty();
    }

    @Test
    void doesNotExposeEvidenceFromAnotherSubjectWhenTheRetrieverReturnsIt() {
        RagSearchItem item = item("question:4", 4L, 4, "安全驾驶", "科目四证据", 0.95f);
        when(ragSearchService.search(new RagSearchRequest("交通标志", 1, 3)))
                .thenReturn(new RagSearchResponse("交通标志", 1, 3, List.of(item)));

        RagContextAssembler.RagContext context = assembler.assemble("交通标志", 1);

        assertThat(context.promptText()).isBlank();
        assertThat(context.sources()).isEmpty();
    }

    @Test
    void skipsRetrievalForNonKnowledgeBusinessQuestion() {
        RagContextAssembler.RagContext context = assembler.assemble("报名需要什么材料？", null);

        assertThat(context.promptText()).isBlank();
        assertThat(context.sources()).isEmpty();
        verify(ragSearchService, never()).search(any());
    }

    @Test
    void assemblesTheExactAgentHitsWithoutPerformingASecondVectorSearch() {
        RagSearchItem item = item("question:99", 99L, 1, "安全法", "题目：真实 Agent 证据\n答案：A", 0.31f);

        RagContextAssembler.RagContext context = assembler.assembleFromItems(1, List.of(item));

        assertThat(context.promptText()).contains("question:99", "真实 Agent 证据", "答案：A");
        assertThat(context.sources()).containsExactly(new AiSource("question:99", 99L, 1, "安全法", 0.31f));
        verify(ragSearchService, never()).search(any());
    }

    private RagSearchItem item(String id, Long questionId, Integer subject, String chapter, String content, float score) {
        return new RagSearchItem(id, questionId, subject, 1, chapter, content, Map.of(), score);
    }
}
