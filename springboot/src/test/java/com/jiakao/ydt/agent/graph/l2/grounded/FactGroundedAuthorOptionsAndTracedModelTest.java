package com.jiakao.ydt.agent.graph.l2.grounded;

import com.alibaba.cloud.ai.dashscope.api.DashScopeResponseFormat;
import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatOptions;
import com.jiakao.ydt.agent.graph.runtime.TracedChatModel;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.config.AiAgentProperties;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.ResponseFormat;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientResponseException;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 1 (AC-FG-05 / AC-FG-07):
 * 验证 Fact-Grounded 配置开关安全默认值、双协议 JSON Mode / 推理模型参数构建、
 * HTTP 400 判定以及 TracedChatModel.pinOptions 对 responseFormat/enableThinking/extraBody 的透传。
 */
class FactGroundedAuthorOptionsAndTracedModelTest {

    @Test
    void graphPropertiesKeepSafeRollbackDefaultsInPojoAndSupportV2Transitions() {
        AiAgentProperties.Graph graph = new AiAgentProperties.Graph();

        assertThat(graph.effectiveAdminReportVersion()).isEqualTo(AiAgentProperties.Graph.REPORT_V1);
        assertThat(graph.isAdminV2Enabled()).isFalse();
        assertThat(graph.isFactGroundedInsightsEnabled()).isFalse();

        graph.setAdminReportVersion("V2");
        graph.setFactGroundedInsightsEnabled(true);
        assertThat(graph.effectiveAdminReportVersion()).isEqualTo(AiAgentProperties.Graph.REPORT_V2);
        assertThat(graph.isAdminV2Enabled()).isTrue();
        assertThat(graph.isFactGroundedInsightsEnabled()).isTrue();

        graph.setAdminReportVersion("unknown");
        assertThat(graph.effectiveAdminReportVersion()).isEqualTo(AiAgentProperties.Graph.REPORT_V1);
        assertThat(graph.isAdminV2Enabled()).isFalse();
    }

    @Test
    void structuredOptionsConfigureJsonModeLowTemperatureAndThinkingControlsPerProvider() {
        ChatOptions dsOpts = FactGroundedAuthorOptions.buildStructuredOptions(
                AgentModelProvider.DASHSCOPE_NATIVE, "qwen-plus", false);
        assertThat(dsOpts).isInstanceOf(DashScopeChatOptions.class);
        DashScopeChatOptions dashScope = (DashScopeChatOptions) dsOpts;
        assertThat(dashScope.getResponseFormat()).isNotNull();
        assertThat(dashScope.getResponseFormat().getType()).isEqualTo(DashScopeResponseFormat.Type.JSON_OBJECT);
        assertThat(dashScope.getEnableThinking()).isFalse();
        assertThat(dashScope.getTemperature()).isEqualTo(0.2d);
        assertThat(dashScope.getMaxTokens()).isEqualTo(1400);

        ChatOptions compatQwen = FactGroundedAuthorOptions.buildStructuredOptions(
                AgentModelProvider.OPENAI_COMPATIBLE, "qwen3.8-flash", true);
        assertThat(compatQwen).isInstanceOf(OpenAiChatOptions.class);
        OpenAiChatOptions openAiQwen = (OpenAiChatOptions) compatQwen;
        assertThat(openAiQwen.getResponseFormat()).isNotNull();
        assertThat(openAiQwen.getResponseFormat().getType()).isEqualTo(ResponseFormat.Type.JSON_OBJECT);
        assertThat(openAiQwen.getTemperature()).isEqualTo(0.2d);
        assertThat(openAiQwen.getMaxTokens()).isEqualTo(1400);
        assertThat(openAiQwen.getExtraBody()).containsEntry("enable_thinking", false);

        ChatOptions genericOpenAi = FactGroundedAuthorOptions.buildStructuredOptions(
                AgentModelProvider.OPENAI_COMPATIBLE, "deepseek-chat", false);
        OpenAiChatOptions openAiGeneric = (OpenAiChatOptions) genericOpenAi;
        assertThat(openAiGeneric.getResponseFormat().getType()).isEqualTo(ResponseFormat.Type.JSON_OBJECT);
        assertThat(openAiGeneric.getExtraBody()).isNullOrEmpty();

        assertThat(FactGroundedAuthorOptions.isReasoningModel("deepseek-reasoner")).isTrue();
        assertThat(FactGroundedAuthorOptions.isReasoningModel("DeepSeek-R1-Distill")).isTrue();
        assertThat(FactGroundedAuthorOptions.isReasoningModel("qwq-32b")).isTrue();
        assertThat(FactGroundedAuthorOptions.isReasoningModel("qwen-plus")).isFalse();

        ChatOptions reasonerOpts = FactGroundedAuthorOptions.buildStructuredOptions(
                AgentModelProvider.OPENAI_COMPATIBLE, "deepseek-reasoner", false);
        OpenAiChatOptions openAiReasoner = (OpenAiChatOptions) reasonerOpts;
        assertThat(openAiReasoner.getTemperature()).isNull();
        assertThat(openAiReasoner.getMaxTokens()).isGreaterThanOrEqualTo(4096);
        assertThat(openAiReasoner.getExtraBody()).isNullOrEmpty();

        ChatOptions plainFallback = FactGroundedAuthorOptions.buildPlainFallbackOptions(
                AgentModelProvider.OPENAI_COMPATIBLE, "deepseek-chat");
        OpenAiChatOptions openAiPlain = (OpenAiChatOptions) plainFallback;
        assertThat(openAiPlain.getResponseFormat()).isNull();
        assertThat(openAiPlain.getTemperature()).isNull();
        assertThat(openAiPlain.getExtraBody()).isNullOrEmpty();
    }

    @Test
    void tracedChatModelPreservesStructuredOptionsAndDetectsDashScopeCompatibleEndpoint() {
        AtomicReference<Prompt> capturedDs = new AtomicReference<>();
        ChatModel dsDelegate = prompt -> {
            capturedDs.set(prompt);
            return new ChatResponse(List.of(new Generation(new AssistantMessage("{}"))));
        };
        TracedChatModel dsTraced = new TracedChatModel(
                dsDelegate, "qwen-plus", AgentModelProvider.DASHSCOPE_NATIVE,
                "https://dashscope.aliyuncs.com", null);
        assertThat(dsTraced.isDashScopeCompatibleEndpoint()).isFalse();

        ChatOptions dsOpts = FactGroundedAuthorOptions.buildStructuredOptions(
                AgentModelProvider.DASHSCOPE_NATIVE, "qwen-plus", false);
        dsTraced.call(new Prompt("test", dsOpts));
        DashScopeChatOptions pinnedDs = (DashScopeChatOptions) capturedDs.get().getOptions();
        assertThat(pinnedDs.getModel()).isEqualTo("qwen-plus");
        assertThat(pinnedDs.getResponseFormat().getType()).isEqualTo(DashScopeResponseFormat.Type.JSON_OBJECT);
        assertThat(pinnedDs.getEnableThinking()).isFalse();
        assertThat(pinnedDs.getTemperature()).isEqualTo(0.2d);
        assertThat(pinnedDs.getMaxTokens()).isEqualTo(1400);

        AtomicReference<Prompt> capturedOa = new AtomicReference<>();
        ChatModel oaDelegate = prompt -> {
            capturedOa.set(prompt);
            return new ChatResponse(List.of(new Generation(new AssistantMessage("{}"))));
        };
        TracedChatModel oaTraced = new TracedChatModel(
                oaDelegate, "qwen3.8-flash", AgentModelProvider.OPENAI_COMPATIBLE,
                "https://dashscope.aliyuncs.com/compatible-mode/v1", null);
        assertThat(oaTraced.isDashScopeCompatibleEndpoint()).isTrue();

        ChatOptions oaOpts = FactGroundedAuthorOptions.buildStructuredOptions(
                AgentModelProvider.OPENAI_COMPATIBLE, "qwen3.8-flash", true);
        oaTraced.call(new Prompt("test", oaOpts));
        OpenAiChatOptions pinnedOa = (OpenAiChatOptions) capturedOa.get().getOptions();
        assertThat(pinnedOa.getModel()).isEqualTo("qwen3.8-flash");
        assertThat(pinnedOa.getResponseFormat().getType()).isEqualTo(ResponseFormat.Type.JSON_OBJECT);
        assertThat(pinnedOa.getExtraBody()).isEqualTo(Map.of("enable_thinking", false));
        assertThat(pinnedOa.getTemperature()).isEqualTo(0.2d);
        assertThat(pinnedOa.getMaxTokens()).isEqualTo(1400);
    }

    @Test
    void unsupportedOptionsBadRequestDetectorMatchesOnlyHttp400() {
        HttpClientErrorException badRequest = HttpClientErrorException.create(
                HttpStatus.BAD_REQUEST, "Bad Request", HttpHeaders.EMPTY,
                "{\"error\":\"response_format not supported\"}".getBytes(StandardCharsets.UTF_8),
                StandardCharsets.UTF_8);
        RestClientResponseException rest400 = new RestClientResponseException(
                "400 Bad Request", 400, "Bad Request", HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8);
        NonTransientAiException wrapped400 = new NonTransientAiException("HTTP 400 - InvalidParameter", badRequest);
        NonTransientAiException message400 = new NonTransientAiException("400 - response_format unsupported");
        HttpClientErrorException unauthorized = HttpClientErrorException.create(
                HttpStatus.UNAUTHORIZED, "Unauthorized", HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8);
        RuntimeException timeout = new RuntimeException("504 Gateway Timeout");

        assertThat(FactGroundedAuthorOptions.isUnsupportedOptionsBadRequest(badRequest)).isTrue();
        assertThat(FactGroundedAuthorOptions.isUnsupportedOptionsBadRequest(rest400)).isTrue();
        assertThat(FactGroundedAuthorOptions.isUnsupportedOptionsBadRequest(wrapped400)).isTrue();
        assertThat(FactGroundedAuthorOptions.isUnsupportedOptionsBadRequest(message400)).isTrue();
        assertThat(FactGroundedAuthorOptions.isUnsupportedOptionsBadRequest(unauthorized)).isFalse();
        assertThat(FactGroundedAuthorOptions.isUnsupportedOptionsBadRequest(timeout)).isFalse();
    }
}
