package com.jiakao.ydt.agent.modelconfig;

import lombok.Data;
import lombok.ToString;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Configuration properties for four-role Agent model management and environment fallback (SPEC-01 §10.3 / §17).
 *
 * <p>Secrets ({@code masterKey}, {@code legacyMasterKeys}, {@code apiKey}) are excluded from {@code toString()}.</p>
 */
@Data
@ToString(exclude = {"masterKey", "legacyMasterKeys", "apiKey"})
@Component
@ConfigurationProperties(prefix = "ai.agent.model")
public class AgentModelConfigProperties {

    /**
     * Master switch ({@code AI_AGENT_MODEL_CONFIG_ENABLED}). Defaults to false until verified.
     */
    private boolean configEnabled = false;

    /**
     * Base64-encoded 32-byte AES-256 master key ({@code AI_AGENT_CONFIG_MASTER_KEY}).
     */
    private String masterKey = "";

    /**
     * Active master key version; starts at 1.
     */
    private int keyVersion = 1;

    /**
     * Optional legacy master keys keyed by {@code keyVersion} for zero-downtime key rotation (SPEC-01 §17.1).
     */
    private Map<Integer, String> legacyMasterKeys = new LinkedHashMap<>();

    /**
     * Optional host allowlist ({@code AI_AGENT_MODEL_ALLOWED_HOSTS}). When non-empty, only listed hosts are accepted.
     */
    private List<String> allowedHosts = new ArrayList<>();

    /**
     * Whether plain HTTP URLs are allowed (defaults to false: HTTPS only).
     */
    private boolean allowHttp = false;

    /**
     * Whether private/loopback addresses are allowed for explicitly whitelisted hosts (defaults to false).
     */
    private boolean allowPrivateAddresses = false;

    /**
     * Environment fallback provider for role agents (SPEC-01 §10.3).
     */
    private String provider = AgentModelProvider.DASHSCOPE_NATIVE.name();

    /**
     * Environment fallback base URL for role agents.
     */
    private String baseUrl = "https://dashscope.aliyuncs.com";

    /**
     * Environment fallback API key for role agents (bound exclusively to environment baseUrl origin).
     */
    private String apiKey = "";

    /**
     * Environment fallback model name for role agents.
     */
    private String model = "qwen-plus";
}
