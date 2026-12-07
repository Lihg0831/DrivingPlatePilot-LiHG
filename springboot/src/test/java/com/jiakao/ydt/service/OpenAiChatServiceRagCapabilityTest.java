package com.jiakao.ydt.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.OpenAiProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.dto.AiChatRequest;
import com.jiakao.ydt.dto.AiChatResponse;
import com.jiakao.ydt.dto.AiChatStreamResult;
import com.jiakao.ydt.rag.dto.RagSearchItem;
import com.jiakao.ydt.rag.dto.RagSearchResponse;
import com.jiakao.ydt.rag.service.RagContextAssembler;
import com.jiakao.ydt.rag.service.RagSearchService;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * SPEC-02B FR-2B-06 / AC-2B-06:
 * Verifies RAG_UNAVAILABLE capability on both sync chat and SSE streaming responses.
 */
class OpenAiChatServiceRagCapabilityTest {

    private static final String SYNC_OK_JSON = "{\"choices\":[{\"message\":{\"content\":\"这是安全驾驶回答。\"}}]}";
    private static final String STREAM_OK_SSE =
            "data: {\"choices\":[{\"delta\":{\"content\":\"流式回答\"}}]}\n\n"
                    + "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n"
                    + "data: [DONE]\n\n";

    @Test
    void addsRagUnavailableCapabilityWhenRagIsDisabledForSyncAndStream() throws Exception {
        AiRagProperties aiRagProps = new AiRagProperties();
        aiRagProps.setEnabled(false);
        RagSearchService searchService = mock(RagSearchService.class);
        RagContextAssembler assembler = new RagContextAssembler(aiRagProps, new RagProperties(), searchService);

        OpenAiChatService syncService = new OpenAiChatService(testProps(), new ObjectMapper(), assembler, mockSyncClient());
        AiChatResponse syncResp = syncService.chat(null, request("科目一超速扣几分？", 1));
        assertThat(syncResp.getSources()).isEmpty();
        assertThat(syncResp.getCapabilities()).contains("RAG_UNAVAILABLE");

        OpenAiChatService streamService = new OpenAiChatService(testProps(), new ObjectMapper(), assembler, mockStreamClient());
        AiChatStreamResult streamResp = streamService.streamResult(null, request("科目一超速扣几分？", 1), d -> {});
        assertThat(streamResp.complete()).isTrue();
        assertThat(streamResp.response().getSources()).isEmpty();
        assertThat(streamResp.response().getCapabilities()).contains("RAG_UNAVAILABLE");
    }

    @Test
    void addsRagUnavailableCapabilityWhenVectorSearchThrows() throws Exception {
        AiRagProperties aiRagProps = new AiRagProperties();
        aiRagProps.setEnabled(true);
        RagSearchService searchService = mock(RagSearchService.class);
        when(searchService.search(any())).thenThrow(new RuntimeException("Milvus offline"));
        RagContextAssembler assembler = new RagContextAssembler(aiRagProps, new RagProperties(), searchService);

        OpenAiChatService syncService = new OpenAiChatService(testProps(), new ObjectMapper(), assembler, mockSyncClient());
        AiChatResponse syncResp = syncService.chat(null, request("科目一超速扣几分？", 1));
        assertThat(syncResp.getSources()).isEmpty();
        assertThat(syncResp.getCapabilities()).contains("RAG_UNAVAILABLE");
    }

    @Test
    void omitsRagUnavailableWhenRagIsEnabledAndReturnsSources() throws Exception {
        AiRagProperties aiRagProps = new AiRagProperties();
        aiRagProps.setEnabled(true);
        RagSearchService searchService = mock(RagSearchService.class);
        RagSearchItem hit = new RagSearchItem("q-1", 101L, 1, 1, "道路交通安全法", "超速扣分题干", java.util.Map.of(), 0.92f);
        when(searchService.search(any())).thenReturn(new RagSearchResponse("超速", 1, 5, List.of(hit)));
        RagContextAssembler assembler = new RagContextAssembler(aiRagProps, new RagProperties(), searchService);

        OpenAiChatService syncService = new OpenAiChatService(testProps(), new ObjectMapper(), assembler, mockSyncClient());
        AiChatResponse syncResp = syncService.chat(null, request("科目一超速扣几分？", 1));
        assertThat(syncResp.getSources()).hasSize(1);
        assertThat(syncResp.getCapabilities()).doesNotContain("RAG_UNAVAILABLE");

        OpenAiChatService streamService = new OpenAiChatService(testProps(), new ObjectMapper(), assembler, mockStreamClient());
        AiChatStreamResult streamResp = streamService.streamResult(null, request("科目一超速扣几分？", 1), d -> {});
        assertThat(streamResp.response().getSources()).hasSize(1);
        assertThat(streamResp.response().getCapabilities()).doesNotContain("RAG_UNAVAILABLE");
    }

    private OpenAiProperties testProps() {
        OpenAiProperties props = new OpenAiProperties();
        props.setApiKey("test-key");
        props.setBaseUrl("https://example.test/v1");
        props.setChatModel("qwen-plus");
        props.setMaxRetries(0);
        return props;
    }

    private AiChatRequest request(String msg, Integer subject) {
        AiChatRequest req = new AiChatRequest();
        req.setMessage(msg);
        req.setSubject(subject);
        return req;
    }

    @SuppressWarnings("unchecked")
    private HttpClient mockSyncClient() throws Exception {
        HttpClient client = mock(HttpClient.class);
        HttpResponse<String> resp = mock(HttpResponse.class);
        when(resp.statusCode()).thenReturn(200);
        when(resp.body()).thenReturn(SYNC_OK_JSON);
        when(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(resp);
        return client;
    }

    @SuppressWarnings("unchecked")
    private HttpClient mockStreamClient() throws Exception {
        HttpClient client = mock(HttpClient.class);
        HttpResponse<InputStream> resp = mock(HttpResponse.class);
        when(resp.statusCode()).thenReturn(200);
        when(resp.body()).thenAnswer(inv -> new ByteArrayInputStream(STREAM_OK_SSE.getBytes(StandardCharsets.UTF_8)));
        when(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(resp);
        return client;
    }
}
