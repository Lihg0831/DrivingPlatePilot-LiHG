package com.jiakao.ydt.finops.service;

import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.finops.config.FinopsProperties;
import com.jiakao.ydt.finops.entity.SysAiFinopsConfig;
import com.jiakao.ydt.finops.model.FinopsFeatureCode;
import com.jiakao.ydt.finops.model.FinopsTierLevel;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.Objects;

/**
 * AI FinOps 智能分级模型路由器（SPEC §3.1.3）。
 *
 * <p>核心不变量：</p>
 * <ul>
 *   <li>不破坏 {@code /app/agent-model-settings} 6 作用域解析链；</li>
 *   <li>仅当解析配置属于 Gemini 模型族（modelName 含 {@code gemini} 或 baseUrl 指向 Gemini 网关）时，
 *       在同协议同网关下执行 {@code LIGHT}/{@code STANDARD}/{@code FLAGSHIP} 模型分级路由；</li>
 *   <li>对非 Gemini 配置（如 DashScope {@code qwen-plus}），绝不将 {@code gemini-*} 发送至非 Gemini 端点；</li>
 *   <li>严格保留 {@code provider}、{@code baseUrl}、{@code apiKey}、{@code apiKeyBoundOrigin} 与修订号；</li>
 *   <li>{@link #allowProviderSwitchOnFailure()} 恒返回 {@code false}。</li>
 * </ul>
 */
@Slf4j
@Service
public class FinopsModelTierRouter {

    private static volatile FinopsModelTierRouter activeInstance;

    private final FinopsProperties finopsProperties;
    @Nullable
    private final FinopsUsageService usageService;

    @Autowired
    public FinopsModelTierRouter(
            FinopsProperties finopsProperties,
            ObjectProvider<FinopsUsageService> usageServiceProvider) {
        this(finopsProperties, usageServiceProvider == null ? null : usageServiceProvider.getIfAvailable());
    }

    public FinopsModelTierRouter(
            FinopsProperties finopsProperties,
            @Nullable FinopsUsageService usageService) {
        this.finopsProperties = Objects.requireNonNull(finopsProperties, "finopsProperties");
        this.usageService = usageService;
        activeInstance = this;
    }

    @PostConstruct
    void registerActiveInstance() {
        activeInstance = this;
    }

    @Nullable
    public static FinopsModelTierRouter currentActive() {
        return activeInstance;
    }

    public ResolvedAgentModelConfig resolveForL2(
            @Nullable ResolvedAgentModelConfig baseConfig,
            @Nullable String roleCode) {
        return resolveForTier(baseConfig, tierForRoleAgent(roleCode));
    }

    public ResolvedAgentModelConfig resolveForFeature(
            @Nullable ResolvedAgentModelConfig baseConfig,
            @Nullable String featureCode) {
        return resolveForTier(baseConfig, FinopsFeatureCode.defaultTierFor(featureCode));
    }

    public ResolvedAgentModelConfig resolveForTier(
            @Nullable ResolvedAgentModelConfig baseConfig,
            @Nullable FinopsTierLevel tier) {
        if (baseConfig == null || tier == null
                || tier == FinopsTierLevel.EMBEDDING || tier == FinopsTierLevel.CUSTOM) {
            return baseConfig;
        }
        if (!isTieringActive()) {
            return baseConfig;
        }
        if (!isGeminiFamily(baseConfig.modelName(), baseConfig.baseUrl())) {
            return baseConfig;
        }

        SysAiFinopsConfig cfg = activeConfig();
        String candidate = switch (tier) {
            case LIGHT -> cfg.getLightModelName();
            case STANDARD -> cfg.getStandardModelName();
            case FLAGSHIP -> cfg.getFlagshipModelName();
            default -> baseConfig.modelName();
        };
        if (candidate == null || candidate.isBlank()) {
            return baseConfig;
        }
        String trimmedTarget = candidate.trim();
        if (cfg.isGeminiOnlyGuardFlag() && !isGeminiModelName(trimmedTarget)) {
            log.warn("finops_gemini_only_guard_rejected tier={} targetModel={}", tier, trimmedTarget);
            return baseConfig;
        }
        if (trimmedTarget.equals(baseConfig.modelName())) {
            return baseConfig;
        }

        return new ResolvedAgentModelConfig(
                baseConfig.scope(),
                baseConfig.provider(),
                baseConfig.baseUrl(),
                trimmedTarget,
                baseConfig.apiKey(),
                baseConfig.apiKeyFingerprint(),
                baseConfig.apiKeyBoundOrigin(),
                baseConfig.globalRevision(),
                baseConfig.roleRevision(),
                baseConfig.keyVersion(),
                baseConfig.source());
    }

    /**
     * Supervisor {@code ROUTER} 节点或纯字符串模型名解析辅助：仅在开启分级且当前端点为 Gemini 族时返回 {@code LIGHT} 模型。
     */
    @Nullable
    public String resolveModelNameForTier(
            @Nullable String baseModelName,
            @Nullable String baseUrl,
            FinopsTierLevel tier) {
        if (baseModelName == null || baseModelName.isBlank() || tier == null) {
            return baseModelName;
        }
        if (!isTieringActive() || !isGeminiFamily(baseModelName, baseUrl)) {
            return baseModelName;
        }
        SysAiFinopsConfig cfg = activeConfig();
        String candidate = switch (tier) {
            case LIGHT -> cfg.getLightModelName();
            case STANDARD -> cfg.getStandardModelName();
            case FLAGSHIP -> cfg.getFlagshipModelName();
            default -> baseModelName;
        };
        if (candidate == null || candidate.isBlank()) {
            return baseModelName;
        }
        String trimmed = candidate.trim();
        if (cfg.isGeminiOnlyGuardFlag() && !isGeminiModelName(trimmed)) {
            return baseModelName;
        }
        return trimmed;
    }

    public FinopsTierLevel tierForRoleAgent(@Nullable String roleCode) {
        if (roleCode == null || roleCode.isBlank()) {
            return FinopsTierLevel.STANDARD;
        }
        return switch (roleCode.trim().toUpperCase(Locale.ROOT)) {
            case "COACH", "SCHOOL", "ADMIN" -> FinopsTierLevel.FLAGSHIP;
            default -> FinopsTierLevel.STANDARD;
        };
    }

    public FinopsTierLevel inferTierFromModelName(@Nullable String modelName, @Nullable String featureCode) {
        if (modelName != null && !modelName.isBlank()) {
            String lower = modelName.trim().toLowerCase(Locale.ROOT);
            SysAiFinopsConfig cfg = activeConfig();
            if (lower.equalsIgnoreCase(safeTrim(cfg.getLightModelName())) || lower.contains("flash-lite")) {
                return FinopsTierLevel.LIGHT;
            }
            if (lower.equalsIgnoreCase(safeTrim(cfg.getFlagshipModelName())) || lower.contains("pro")) {
                return FinopsTierLevel.FLAGSHIP;
            }
            if (lower.equalsIgnoreCase(safeTrim(cfg.getStandardModelName())) || lower.contains("flash")) {
                return FinopsTierLevel.STANDARD;
            }
            if (lower.contains("embedding")) {
                return FinopsTierLevel.EMBEDDING;
            }
        }
        return FinopsFeatureCode.defaultTierFor(featureCode);
    }

    public boolean isTieringActive() {
        if (!finopsProperties.isEnabled()) {
            return false;
        }
        FinopsProperties.Tiering propTiering = finopsProperties.getTiering();
        if (propTiering == null || !propTiering.isEnabled()) {
            return false;
        }
        return activeConfig().isTieringEnabledFlag();
    }

    public boolean allowProviderSwitchOnFailure() {
        return false;
    }

    public static boolean isGeminiFamily(@Nullable String modelName, @Nullable String baseUrl) {
        return isGeminiModelName(modelName) || isGeminiBaseUrl(baseUrl);
    }

    public static boolean isGeminiModelName(@Nullable String modelName) {
        return modelName != null && modelName.toLowerCase(Locale.ROOT).contains("gemini");
    }

    public static boolean isGeminiBaseUrl(@Nullable String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            return false;
        }
        String lower = baseUrl.toLowerCase(Locale.ROOT);
        return lower.contains("generativelanguage.googleapis.com")
                || lower.contains("aiplatform.googleapis.com");
    }

    public static boolean isCompatibleProvider(@Nullable AgentModelProvider provider) {
        return provider == null || provider == AgentModelProvider.OPENAI_COMPATIBLE;
    }

    private SysAiFinopsConfig activeConfig() {
        if (usageService != null) {
            return usageService.getActiveConfigEntity();
        }
        SysAiFinopsConfig cfg = new SysAiFinopsConfig();
        FinopsProperties.Tiering t = finopsProperties.getTiering();
        cfg.setTieringEnabled(t != null && t.isEnabled() ? 1 : 0);
        cfg.setGeminiOnlyGuard(t == null || t.isGeminiOnlyGuard() ? 1 : 0);
        cfg.setLightModelName(t != null ? t.getLightModel() : FinopsProperties.DEFAULT_LIGHT_MODEL);
        cfg.setStandardModelName(t != null ? t.getStandardModel() : FinopsProperties.DEFAULT_STANDARD_MODEL);
        cfg.setFlagshipModelName(t != null ? t.getFlagshipModel() : FinopsProperties.DEFAULT_FLAGSHIP_MODEL);
        return cfg;
    }

    private static String safeTrim(@Nullable String value) {
        return value == null ? "" : value.trim();
    }
}
