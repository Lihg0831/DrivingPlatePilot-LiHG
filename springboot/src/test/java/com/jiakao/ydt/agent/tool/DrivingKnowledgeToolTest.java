package com.jiakao.ydt.agent.tool;

import com.jiakao.ydt.agent.model.DrivingAgentRequest;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.rag.dto.RagSearchItem;
import com.jiakao.ydt.rag.dto.RagSearchRequest;
import com.jiakao.ydt.rag.dto.RagSearchResponse;
import com.jiakao.ydt.rag.service.RagSearchService;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DrivingKnowledgeToolTest {

    @Test
    void returnsReadyStatusAndEvidenceWhenRagFindsHits() {
        RagSearchService searchService = mock(RagSearchService.class);
        RagSearchItem item = new RagSearchItem(
                "question:1", 1L, 1, 1, "交通标志", "题库证据", Map.of(), 0.92f);
        when(searchService.search(any(RagSearchRequest.class)))
                .thenReturn(new RagSearchResponse("交通标志", 1, 3, List.of(item)));
        DrivingKnowledgeTool tool = new DrivingKnowledgeTool(searchService);

        DrivingKnowledgeTool.Result result = (DrivingKnowledgeTool.Result) tool.execute(context());

        assertThat(result.available()).isTrue();
        assertThat(result.status()).isEqualTo("READY");
        assertThat(result.items()).containsExactly(item);
    }

    @Test
    void exposesDisabledStatusInsteadOfPretendingThereIsNoKnowledge() {
        RagSearchService searchService = mock(RagSearchService.class);
        when(searchService.search(any(RagSearchRequest.class)))
                .thenThrow(new BusinessException("RAG 功能未启用"));
        DrivingKnowledgeTool tool = new DrivingKnowledgeTool(searchService);

        DrivingKnowledgeTool.Result result = (DrivingKnowledgeTool.Result) tool.execute(context());

        assertThat(result.available()).isFalse();
        assertThat(result.status()).isEqualTo("RAG_DISABLED");
        assertThat(result.items()).isEmpty();
    }

    @Test
    void exposesUnavailableStatusWhenTheVectorServiceFails() {
        RagSearchService searchService = mock(RagSearchService.class);
        when(searchService.search(any(RagSearchRequest.class)))
                .thenThrow(new IllegalStateException("Milvus unavailable"));
        DrivingKnowledgeTool tool = new DrivingKnowledgeTool(searchService);

        DrivingKnowledgeTool.Result result = (DrivingKnowledgeTool.Result) tool.execute(context());

        assertThat(result.available()).isFalse();
        assertThat(result.status()).isEqualTo("RAG_UNAVAILABLE");
    }

    private DrivingAgentToolContext context() {
        return new DrivingAgentToolContext(
                new SecurityUser(501L, "student", "", "STUDENT", null, true),
                new DrivingAgentRequest(1, 30, "交通标志", 3), Map.of("query", "交通标志"));
    }
}
