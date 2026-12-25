package com.jiakao.ydt.agent.graph.l2.grounded;

import com.alibaba.cloud.ai.dashscope.api.DashScopeResponseFormat;
import com.alibaba.cloud.ai.dashscope.chat.DashScopeChatOptions;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.ResponseFormat;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientResponseException;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Fact-Grounded 轻量作者的模型调用参数加固工厂（AC-FG-05）。
 *
 * <p>为通用对话模型开启原生 JSON Mode、低温度（0.2）与紧凑输出预算（1400 token），
 * 同时显式适配 DashScope 兼容端点（{@code qwen3}）与推理模型（{@code deepseek-reasoner}/{@code r1}/{@code qwq}/{@code o1}/{@code o3}），
 * 并提供双协议 HTTP 400 不支持可选参数检测与无参数回退选项。</p>
 */
public final class FactGroundedAuthorOptions {

    public static final double DEFAULT_TEMPERATURE = 0.2d;
    public static final int DEFAULT_MAX_TOKENS = 1400;
    public static final int REASONING_MAX_TOKENS = 4096;

    private static final Pattern REASONING_MODEL_PATTERN = Pattern.compile(
            "(?i)(?:reasoner|\\br1\\b|deepseek-r1|\\bqwq\\b|\\bo1(?:[-_]|$)|\\bo3(?:[-_]|$))");

    private static final Pattern HTTP_400_MESSAGE_PATTERN = Pattern.compile(
            "(?i)(?:\\bhttp\\s*400\\b|^\\s*400\\b|\\bstatus(?:\\s*code)?\\s*[:=]?\\s*400\\b|invalid_?parameter|response_format|enable_thinking|bad\\s+request)");

    private FactGroundedAuthorOptions() {
    }

    public static boolean isReasoningModel(String modelName) {
        if (modelName == null || modelName.isBlank()) {
            return false;
        }
        return REASONING_MODEL_PATTERN.matcher(modelName.trim()).find();
    }

    public static ChatOptions buildStructuredOptions(
            AgentModelProvider provider,
            String modelName,
            boolean dashScopeCompatibleEndpoint) {
        AgentModelProvider effectiveProvider = provider == null ? AgentModelProvider.DASHSCOPE_NATIVE : provider;
        String safeModel = modelName == null ? "" : modelName.trim();
        boolean reasoning = isReasoningModel(safeModel);

        if (effectiveProvider == AgentModelProvider.OPENAI_COMPATIBLE) {
            OpenAiChatOptions options = new OpenAiChatOptions();
            if (!safeModel.isEmpty()) {
                options.setModel(safeModel);
            }
            if (reasoning) {
                options.setMaxTokens(REASONING_MAX_TOKENS);
            } else {
                options.setResponseFormat(ResponseFormat.builder()
                        .type(ResponseFormat.Type.JSON_OBJECT)
                        .build());
                options.setTemperature(DEFAULT_TEMPERATURE);
                options.setMaxTokens(DEFAULT_MAX_TOKENS);
                if (dashScopeCompatibleEndpoint) {
                    Map<String, Object> extra = new LinkedHashMap<>();
                    extra.put("enable_thinking", false);
                    options.setExtraBody(extra);
                }
            }
            return options;
        }

        DashScopeChatOptions options = new DashScopeChatOptions();
        if (!safeModel.isEmpty()) {
            options.setModel(safeModel);
        }
        if (reasoning) {
            options.setMaxTokens(REASONING_MAX_TOKENS);
        } else {
            options.setResponseFormat(DashScopeResponseFormat.builder()
                    .type(DashScopeResponseFormat.Type.JSON_OBJECT)
                    .build());
            options.setEnableThinking(Boolean.FALSE);
            options.setTemperature(DEFAULT_TEMPERATURE);
            options.setMaxTokens(DEFAULT_MAX_TOKENS);
        }
        return options;
    }

    /**
     * 当上游网关或自定义模型因不支持 {@code response_format}/{@code enable_thinking}/{@code temperature}
     * 返回 HTTP 400 时，剥离全部可选约束参数，仅保留固定模型名以兼容调用。
     */
    public static ChatOptions buildPlainFallbackOptions(AgentModelProvider provider, String modelName) {
        AgentModelProvider effectiveProvider = provider == null ? AgentModelProvider.DASHSCOPE_NATIVE : provider;
        String safeModel = modelName == null ? "" : modelName.trim();
        if (effectiveProvider == AgentModelProvider.OPENAI_COMPATIBLE) {
            OpenAiChatOptions options = new OpenAiChatOptions();
            if (!safeModel.isEmpty()) {
                options.setModel(safeModel);
            }
            return options;
        }
        DashScopeChatOptions options = new DashScopeChatOptions();
        if (!safeModel.isEmpty()) {
            options.setModel(safeModel);
        }
        return options;
    }

    public static boolean isUnsupportedOptionsBadRequest(Throwable failure) {
        Throwable current = failure;
        int depth = 0;
        while (current != null && depth < 16) {
            if (current instanceof HttpClientErrorException httpEx) {
                return httpEx.getStatusCode().value() == 400;
            }
            if (current instanceof RestClientResponseException restEx) {
                return restEx.getStatusCode().value() == 400;
            }
            if (current instanceof NonTransientAiException) {
                String msg = current.getMessage();
                if (msg != null && !msg.isBlank()) {
                    String lower = msg.toLowerCase(Locale.ROOT);
                    if (lower.contains("401") || lower.contains("403")
                            || lower.contains("unauthorized") || lower.contains("invalid api")) {
                        return false;
                    }
                    if (HTTP_400_MESSAGE_PATTERN.matcher(msg).find()) {
                        return true;
                    }
                }
            }
            Throwable next = current.getCause();
            if (next == current) {
                break;
            }
            current = next;
            depth++;
        }
        return false;
    }
}
