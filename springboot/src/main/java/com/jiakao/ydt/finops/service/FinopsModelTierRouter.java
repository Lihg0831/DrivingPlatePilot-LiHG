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
 * AI FinOps 智能分级模型路由器（SPEC §3.1.3，升级为通用同厂商模型族路由）。
 *
 * <p>核心不变量：</p>
 * <ul>
 *   <li>不破坏 {@code /app/agent-model-settings} 6 作用域解析链；</li>
 *   <li>开启同厂商模型族守卫时，仅在当前基线模型/网关与目标分级模型同属同一模型族
 *       （如通义千问 {@code qwen-*}、Gemini {@code gemini-*}、DeepSeek {@code deepseek-*} 等）时，
 *       在同协议同网关下执行 {@code LIGHT}/{@code STANDARD}/{@code FLAGSHIP} 分级路由；</li>
 *   <li>绝不将跨厂商模型名（如 {@code gemini-*} 发送至 DashScope 或 {@code qwen-*} 发送至 Gemini 网关）误切到不兼容端点；</li>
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
        if (!isTargetCompatibleWithBase(baseConfig.modelName(), baseConfig.baseUrl(), trimmedTarget, cfg.isGeminiOnlyGuardFlag())) {
            log.warn("finops_same_family_guard_rejected tier={} baseModel={} targetModel={}",
                    tier, baseConfig.modelName(), trimmedTarget);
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
     * Supervisor {@code ROUTER} 节点或纯字符串模型名解析辅助：开启分级且与当前基线同族兼容时返回目标层级模型。
     */
    @Nullable
    public String resolveModelNameForTier(
            @Nullable String baseModelName,
            @Nullable String baseUrl,
            FinopsTierLevel tier) {
        if (baseModelName == null || baseModelName.isBlank() || tier == null) {
            return baseModelName;
        }
        if (!isTieringActive()) {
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
        if (!isTargetCompatibleWithBase(baseModelName, baseUrl, trimmed, cfg.isGeminiOnlyGuardFlag())) {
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
            if (lower.equalsIgnoreCase(safeTrim(cfg.getLightModelName()))
                    || lower.contains("flash-lite")
                    || lower.contains("qwen-turbo")
                    || lower.contains("-mini")
                    || lower.contains("-nano")) {
                return FinopsTierLevel.LIGHT;
            }
            if (lower.equalsIgnoreCase(safeTrim(cfg.getFlagshipModelName()))
                    || lower.contains("qwen-max")
                    || lower.contains("pro")
                    || lower.contains("reasoner")) {
                return FinopsTierLevel.FLAGSHIP;
            }
            if (lower.equalsIgnoreCase(safeTrim(cfg.getStandardModelName()))
                    || lower.contains("qwen-plus")
                    || lower.contains("flash")
                    || lower.contains("deepseek-chat")) {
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

    public static boolean isTargetCompatibleWithBase(
            @Nullable String baseModelName,
            @Nullable String baseUrl,
            @Nullable String targetModelName,
            boolean sameFamilyGuardEnabled) {
        if (targetModelName == null || targetModelName.isBlank()) {
            return false;
        }
        String urlFamily = detectFamilyFromUrl(baseUrl);
        String baseFamily = detectModelFamily(baseModelName, baseUrl);
        String targetFamily = detectFamilyFromModelName(targetModelName);

        // 任何时候都禁止将明确不匹配的异厂模型路由到官方单厂商网关（如把 gemini-* 发给 DashScope）
        if (urlFamily != null && targetFamily != null && !urlFamily.equals(targetFamily)) {
            return false;
        }
        if (sameFamilyGuardEnabled) {
            return baseFamily != null && baseFamily.equals(targetFamily);
        }
        return true;
    }

    @Nullable
    public static String detectModelFamily(@Nullable String modelName, @Nullable String baseUrl) {
        String fromModel = detectFamilyFromModelName(modelName);
        if (fromModel != null) {
            return fromModel;
        }
        return detectFamilyFromUrl(baseUrl);
    }

    @Nullable
    public static String detectFamilyFromModelName(@Nullable String modelName) {
        if (modelName == null || modelName.isBlank()) {
            return null;
        }
        String lower = modelName.trim().toLowerCase(Locale.ROOT);
        if (lower.contains("qwen")) {
            return "qwen";
        }
        if (lower.contains("gemini")) {
            return "gemini";
        }
        if (lower.contains("deepseek")) {
            return "deepseek";
        }
        if (lower.startsWith("gpt-") || lower.startsWith("o1") || lower.startsWith("o3") || lower.startsWith("o4")) {
            return "openai";
        }
        if (lower.contains("claude")) {
            return "claude";
        }
        if (lower.contains("glm")) {
            return "glm";
        }
        if (lower.contains("moonshot") || lower.contains("kimi")) {
            return "moonshot";
        }
        if (lower.contains("doubao")) {
            return "doubao";
        }
        return null;
    }

    @Nullable
    public static String detectFamilyFromUrl(@Nullable String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            return null;
        }
        String lower = baseUrl.trim().toLowerCase(Locale.ROOT);
        if (lower.contains("dashscope.aliyuncs.com")) {
            return "qwen";
        }
        if (lower.contains("generativelanguage.googleapis.com")
                || lower.contains("aiplatform.googleapis.com")) {
            return "gemini";
        }
        if (lower.contains("api.deepseek.com")) {
            return "deepseek";
        }
        if (lower.contains("api.openai.com")) {
            return "openai";
        }
        if (lower.contains("api.anthropic.com")) {
            return "claude";
        }
        if (lower.contains("open.bigmodel.cn")) {
            return "glm";
        }
        if (lower.contains("api.moonshot.cn")) {
            return "moonshot";
        }
        return null;
    }

    public static boolean isGeminiFamily(@Nullable String modelName, @Nullable String baseUrl) {
        return "gemini".equals(detectModelFamily(modelName, baseUrl));
    }

    public static boolean isGeminiModelName(@Nullable String modelName) {
        return "gemini".equals(detectFamilyFromModelName(modelName));
    }

    public static boolean isGeminiBaseUrl(@Nullable String baseUrl) {
        return "gemini".equals(detectFamilyFromUrl(baseUrl));
    }

    public static boolean isCompatibleProvider(@Nullable AgentModelProvider provider) {
        return provider == null
                || provider == AgentModelProvider.OPENAI_COMPATIBLE
                || provider == AgentModelProvider.DASHSCOPE_NATIVE;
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
