package com.jiakao.ydt.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.config.OpenAiProperties;
import com.jiakao.ydt.dto.AiChatRequest;
import com.jiakao.ydt.dto.AiChatResponse;
import com.jiakao.ydt.dto.AiChatStreamResult;
import com.jiakao.ydt.rag.service.RagContextAssembler;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OpenAiChatServiceStreamingTest {

    @Test
    void streamResultRejectsNullResponse() {
        assertThatThrownBy(() -> new AiChatStreamResult(null, true))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void streamsDeltaContentAndReturnsTheCompleteReply() throws Exception {
        HttpClient client = mock(HttpClient.class);
        HttpResponse<InputStream> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(new ByteArrayInputStream((
                "data: {\"choices\":[{\"delta\":{\"content\":\"第一段\"}}]}\n\n"
                        + "data: {\"choices\":[{\"delta\":{\"content\":\"第二段\"}}]}\n\n"
                        + "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n"
                        + "data: [DONE]\n\n").getBytes(StandardCharsets.UTF_8)));
        doReturn(response).when(client).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));

        OpenAiProperties properties = new OpenAiProperties();
        properties.setApiKey("test-key");
        properties.setRetryBackoffMillis(0);
        ObjectMapper objectMapper = new ObjectMapper();
        OpenAiChatService service = new OpenAiChatService(
                properties, objectMapper, mock(RagContextAssembler.class), client);
        AiChatRequest request = new AiChatRequest();
        request.setMessage("科目一怎么复习？");
        request.setTurnId("turn-complete");
        List<String> chunks = new ArrayList<>();

        AiChatResponse result = service.stream(null, request, chunks::add);

        assertThat(chunks).containsExactly("第一段", "第二段");
        assertThat(result.getReply()).isEqualTo("第一段第二段");
        assertThat(result.getTurnId()).isEqualTo("turn-complete");
        assertThat(result.isRetryable()).isFalse();
        var requestCaptor = org.mockito.ArgumentCaptor.forClass(HttpRequest.class);
        verify(client).send(requestCaptor.capture(), any(HttpResponse.BodyHandler.class));
        JsonNode body = objectMapper.readTree(readBody(requestCaptor.getValue()));
        assertThat(body.path("stream").asBoolean()).isTrue();
        assertThat(requestCaptor.getValue().headers().firstValue("Accept"))
                .contains("text/event-stream");
    }

    @Test
    void finishReasonCompletesTheReplyEvenWhenDoneFrameIsMissing() throws Exception {
        HttpClient client = mock(HttpClient.class);
        HttpResponse<InputStream> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(new ByteArrayInputStream((
                "data: {\"choices\":[{\"delta\":{\"content\":\"已完成\"}}]}\n\n"
                        + "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n")
                .getBytes(StandardCharsets.UTF_8)));
        doReturn(response).when(client).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));

        OpenAiProperties properties = new OpenAiProperties();
        properties.setApiKey("test-key");
        properties.setRetryBackoffMillis(0);
        OpenAiChatService service = new OpenAiChatService(
                properties, new ObjectMapper(), mock(RagContextAssembler.class), client);
        AiChatRequest request = request("turn-finish");
        List<String> chunks = new ArrayList<>();

        AiChatStreamResult result = service.streamResult(null, request, chunks::add);

        assertThat(result.complete()).isTrue();
        assertThat(result.response().getReply()).isEqualTo("已完成");
        assertThat(result.response().getTurnId()).isEqualTo("turn-finish");
        assertThat(result.response().isRetryable()).isFalse();
        assertThat(chunks).containsExactly("已完成");
    }

    @Test
    void doneFrameCompletesTheReplyWithoutAJsonEnvelopeOrFinishReason() throws Exception {
        HttpClient client = mock(HttpClient.class);
        HttpResponse<InputStream> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(new ByteArrayInputStream((
                "data: {\"choices\":[{\"delta\":{\"content\":\"DONE 前文本\"}}]}\n\n"
                        + "data: [DONE]\n\n").getBytes(StandardCharsets.UTF_8)));
        doReturn(response).when(client).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));

        OpenAiProperties properties = new OpenAiProperties();
        properties.setApiKey("test-key");
        properties.setRetryBackoffMillis(0);
        OpenAiChatService service = new OpenAiChatService(
                properties, new ObjectMapper(), mock(RagContextAssembler.class), client);

        AiChatStreamResult result = service.streamResult(null, request("turn-done"), ignored -> {
        });

        assertThat(result.complete()).isTrue();
        assertThat(result.response().getReply()).isEqualTo("DONE 前文本");
    }

    @Test
    void emptyStreamingBodyKeepsTheExistingNoCompletionFailure() throws Exception {
        HttpClient client = mock(HttpClient.class);
        HttpResponse<InputStream> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(new ByteArrayInputStream(new byte[0]));
        doReturn(response).when(client).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));

        OpenAiProperties properties = new OpenAiProperties();
        properties.setApiKey("test-key");
        properties.setRetryBackoffMillis(0);
        OpenAiChatService service = new OpenAiChatService(
                properties, new ObjectMapper(), mock(RagContextAssembler.class), client);

        assertThatThrownBy(() -> service.streamResult(null, request("turn-empty"), ignored -> {
        }))
                .hasMessage("AI 流式响应未完成");
    }

    @Test
    void providerCloseAfterTextReturnsAPartialResultWithoutInventingCompletion() throws Exception {
        HttpClient client = mock(HttpClient.class);
        HttpResponse<InputStream> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(new ByteArrayInputStream((
                "data: {\"choices\":[{\"delta\":{\"content\":\"未完成\"}}]}\n\n")
                .getBytes(StandardCharsets.UTF_8)));
        doReturn(response).when(client).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));

        OpenAiProperties properties = new OpenAiProperties();
        properties.setApiKey("test-key");
        properties.setRetryBackoffMillis(0);
        OpenAiChatService service = new OpenAiChatService(
                properties, new ObjectMapper(), mock(RagContextAssembler.class), client);
        AiChatRequest request = request("turn-partial");
        List<String> chunks = new ArrayList<>();

        AiChatStreamResult result = service.streamResult(null, request, chunks::add);

        assertThat(result.complete()).isFalse();
        assertThat(result.response().getReply()).isEqualTo("未完成");
        assertThat(result.response().getTurnId()).isEqualTo("turn-partial");
        assertThat(result.response().isRetryable()).isTrue();
        assertThat(chunks).containsExactly("未完成");
    }

    @Test
    void providerReadFailureAfterTextReturnsAPartialResult() throws Exception {
        HttpClient client = mock(HttpClient.class);
        HttpResponse<InputStream> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(failsAfterEndOf(streamBody(
                "data: {\"choices\":[{\"delta\":{\"content\":\"断流文本\"}}]}\n\n")));
        doReturn(response).when(client).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));

        OpenAiProperties properties = new OpenAiProperties();
        properties.setApiKey("test-key");
        properties.setRetryBackoffMillis(0);
        OpenAiChatService service = new OpenAiChatService(
                properties, new ObjectMapper(), mock(RagContextAssembler.class), client);

        AiChatStreamResult result = service.streamResult(null, request("turn-io"), ignored -> {
        });

        assertThat(result.complete()).isFalse();
        assertThat(result.response().getReply()).isEqualTo("断流文本");
        assertThat(result.response().isRetryable()).isTrue();
    }

    @Test
    void providerCloseFailureAfterTextStillReturnsAPartialResult() throws Exception {
        HttpClient client = mock(HttpClient.class);
        HttpResponse<InputStream> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(failsOnClose(streamBody(
                "data: {\"choices\":[{\"delta\":{\"content\":\"关闭时断流\"}}]}\n\n")));
        doReturn(response).when(client).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));

        OpenAiProperties properties = new OpenAiProperties();
        properties.setApiKey("test-key");
        properties.setRetryBackoffMillis(0);
        OpenAiChatService service = new OpenAiChatService(
                properties, new ObjectMapper(), mock(RagContextAssembler.class), client);

        AiChatStreamResult result = service.streamResult(null, request("turn-close"), ignored -> {
        });

        assertThat(result.complete()).isFalse();
        assertThat(result.response().getReply()).isEqualTo("关闭时断流");
        assertThat(result.response().isRetryable()).isTrue();
    }

    @Test
    void closesTheFinalNon2xxStreamingBodyBeforeReportingProviderFailure() throws Exception {
        HttpClient client = mock(HttpClient.class);
        HttpResponse<InputStream> response = mock(HttpResponse.class);
        CloseTrackingInputStream body = new CloseTrackingInputStream();
        when(response.statusCode()).thenReturn(400);
        when(response.body()).thenReturn(body);
        doReturn(response).when(client).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));

        OpenAiProperties properties = new OpenAiProperties();
        properties.setApiKey("test-key");
        properties.setMaxRetries(0);
        properties.setRetryBackoffMillis(0);
        OpenAiChatService service = new OpenAiChatService(
                properties, new ObjectMapper(), mock(RagContextAssembler.class), client);

        assertThatThrownBy(() -> service.streamResult(null, request("turn-provider-failure"), ignored -> {
        }))
                .hasMessage("AI 请求参数异常，请检查服务配置");
        assertThat(body.closed).isTrue();
    }

    @Test
    void retriesAStreamingProviderFailureAndUsesTheRecoveredReply() throws Exception {
        HttpClient client = mock(HttpClient.class);
        HttpResponse<InputStream> unavailable = mock(HttpResponse.class);
        HttpResponse<InputStream> recovered = mock(HttpResponse.class);
        CloseTrackingInputStream unavailableBody = new CloseTrackingInputStream();
        when(unavailable.statusCode()).thenReturn(503);
        when(unavailable.body()).thenReturn(unavailableBody);
        when(recovered.statusCode()).thenReturn(200);
        when(recovered.body()).thenReturn(new ByteArrayInputStream((
                "data: {\"choices\":[{\"delta\":{\"content\":\"重试后的流式回答\"}}]}\n\n"
                        + "data: [DONE]\n\n").getBytes(StandardCharsets.UTF_8)));
        doReturn(unavailable, recovered).when(client)
                .send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));

        OpenAiProperties properties = new OpenAiProperties();
        properties.setApiKey("test-key");
        properties.setMaxRetries(1);
        properties.setRetryBackoffMillis(0);
        OpenAiChatService service = new OpenAiChatService(
                properties, new ObjectMapper(), mock(RagContextAssembler.class), client);

        AiChatStreamResult result = service.streamResult(null, request("turn-retry"), ignored -> {
        });

        assertThat(result.complete()).isTrue();
        assertThat(result.response().getReply()).isEqualTo("重试后的流式回答");
        verify(client, times(2)).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
        assertThat(unavailableBody.closed).isTrue();
    }

    @Test
    void streamingCarriesRagSourcesAndEvidenceIntoTheProviderRequest() throws Exception {
        HttpClient client = mock(HttpClient.class);
        HttpResponse<InputStream> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(new ByteArrayInputStream((
                "data: {\"choices\":[{\"delta\":{\"content\":\"基于题库证据的回答\"}}]}\n\n"
                        + "data: [DONE]\n\n").getBytes(StandardCharsets.UTF_8)));
        doReturn(response).when(client).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));

        RagContextAssembler assembler = mock(RagContextAssembler.class);
        com.jiakao.ydt.dto.AiSource source =
                new com.jiakao.ydt.dto.AiSource("question:42", 42L, 4, "安全驾驶", 0.91f);
        when(assembler.assemble("科目四安全驾驶", 4)).thenReturn(new RagContextAssembler.RagContext(
                "sourceId: question:42\n答案：A", 4, List.of(source)));

        OpenAiProperties properties = new OpenAiProperties();
        properties.setApiKey("test-key");
        properties.setRetryBackoffMillis(0);
        ObjectMapper objectMapper = new ObjectMapper();
        OpenAiChatService service = new OpenAiChatService(properties, objectMapper, assembler, client);
        AiChatRequest request = request("turn-rag");
        request.setMessage("科目四安全驾驶");
        request.setSubject(4);

        AiChatStreamResult result = service.streamResult(null, request, ignored -> {
        });

        assertThat(result.response().getSources()).containsExactly(source);
        verify(assembler).assemble("科目四安全驾驶", 4);
        var requestCaptor = org.mockito.ArgumentCaptor.forClass(HttpRequest.class);
        verify(client).send(requestCaptor.capture(), any(HttpResponse.BodyHandler.class));
        JsonNode body = objectMapper.readTree(readBody(requestCaptor.getValue()));
        assertThat(body.path("messages").toString())
                .contains("<knowledge_evidence>", "question:42", "答案：A");
    }

    @Test
    void compatibilityStreamRejectsPartialResultWithTheExistingMessage() throws Exception {
        HttpClient client = mock(HttpClient.class);
        HttpResponse<InputStream> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(new ByteArrayInputStream((
                "data: {\"choices\":[{\"delta\":{\"content\":\"部分回答\"}}]}\n\n")
                .getBytes(StandardCharsets.UTF_8)));
        doReturn(response).when(client).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));

        OpenAiProperties properties = new OpenAiProperties();
        properties.setApiKey("test-key");
        properties.setRetryBackoffMillis(0);
        OpenAiChatService service = new OpenAiChatService(
                properties, new ObjectMapper(), mock(RagContextAssembler.class), client);

        assertThatThrownBy(() -> service.stream(null, request("turn-wrapper"), ignored -> {
        }))
                .hasMessage("AI 流式响应未完成");
    }

    @Test
    void chatCopiesTurnIdAndMarksCompletedResponseNotRetryable() throws Exception {
        HttpClient client = mock(HttpClient.class);
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn("{\"choices\":[{\"message\":{\"content\":\"普通回答\"}}]}");
        doReturn(response).when(client).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));

        OpenAiProperties properties = new OpenAiProperties();
        properties.setApiKey("test-key");
        properties.setRetryBackoffMillis(0);
        OpenAiChatService service = new OpenAiChatService(
                properties, new ObjectMapper(), mock(RagContextAssembler.class), client);

        AiChatResponse result = service.chat(null, request("turn-chat"));

        assertThat(result.getTurnId()).isEqualTo("turn-chat");
        assertThat(result.isRetryable()).isFalse();
    }

    @Test
    void turnIdIsRequiredAndBoundedAtBeanValidationBoundary() {
        Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
        AiChatRequest request = request(null);

        request.setTurnId(" ");
        assertThat(hasTurnIdViolation(validator, request)).isTrue();

        request.setTurnId("x".repeat(65));
        assertThat(hasTurnIdViolation(validator, request)).isTrue();

        request.setTurnId("x".repeat(64));
        assertThat(hasTurnIdViolation(validator, request)).isFalse();
    }

    @Test
    void mapsAStreamingProviderFailureToTheExistingProviderMessage() throws Exception {
        HttpClient client = mock(HttpClient.class);
        HttpResponse<InputStream> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(503);
        doReturn(response).when(client).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));

        OpenAiProperties properties = new OpenAiProperties();
        properties.setApiKey("test-key");
        properties.setRetryBackoffMillis(0);
        OpenAiChatService service = new OpenAiChatService(
                properties, new ObjectMapper(), mock(RagContextAssembler.class), client);
        AiChatRequest request = new AiChatRequest();
        request.setMessage("你好");

        assertThatThrownBy(() -> service.stream(null, request, ignored -> {
        }))
                .hasMessage("AI 服务暂时不可用，请稍后重试");
    }

    private AiChatRequest request(String turnId) {
        AiChatRequest request = new AiChatRequest();
        request.setMessage("科目一怎么复习？");
        request.setTurnId(turnId);
        return request;
    }

    private boolean hasTurnIdViolation(Validator validator, AiChatRequest request) {
        Set<jakarta.validation.ConstraintViolation<AiChatRequest>> violations = validator.validate(request);
        return violations.stream().anyMatch(violation ->
                "turnId".contentEquals(violation.getPropertyPath().toString()));
    }

    private ByteArrayInputStream streamBody(String body) {
        return new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8));
    }

    private InputStream failsAfterEndOf(ByteArrayInputStream delegate) {
        return new InputStream() {
            @Override
            public int read() throws IOException {
                int value = delegate.read();
                if (value < 0) {
                    throw new IOException("connection reset");
                }
                return value;
            }

            @Override
            public int read(byte[] bytes, int offset, int length) throws IOException {
                int count = delegate.read(bytes, offset, length);
                if (count < 0) {
                    throw new IOException("connection reset");
                }
                return count;
            }
        };
    }

    private InputStream failsOnClose(ByteArrayInputStream delegate) {
        return new InputStream() {
            @Override
            public int read() {
                return delegate.read();
            }

            @Override
            public int read(byte[] bytes, int offset, int length) {
                return delegate.read(bytes, offset, length);
            }

            @Override
            public void close() throws IOException {
                throw new IOException("close failed");
            }
        };
    }

    private static final class CloseTrackingInputStream extends ByteArrayInputStream {
        private boolean closed;

        private CloseTrackingInputStream() {
            super(new byte[0]);
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    private String readBody(HttpRequest request) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        CountDownLatch completed = new CountDownLatch(1);
        request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<>() {
            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(ByteBuffer item) {
                byte[] bytes = new byte[item.remaining()];
                item.get(bytes);
                output.writeBytes(bytes);
            }

            @Override
            public void onError(Throwable throwable) {
                completed.countDown();
            }

            @Override
            public void onComplete() {
                completed.countDown();
            }
        });
        assertThat(completed.await(1, TimeUnit.SECONDS)).isTrue();
        return output.toString(StandardCharsets.UTF_8);
    }
}
