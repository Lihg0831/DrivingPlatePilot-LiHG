package com.jiakao.ydt.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "dashscope.chat")
public class OpenAiProperties {
    private String apiKey;
    private String baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1";
    private String chatModel = "qwen-plus";
    private int timeoutSeconds = 25;
    private int maxRetries = 2;
    private long retryBackoffMillis = 200L;
    private int maxPromptChars = 12000;
    private double temperature = 0.4;
    private String systemPrompt = "你是驾考一点通的智能助手，请用简洁、实用的中文回答用户问题。";
}

