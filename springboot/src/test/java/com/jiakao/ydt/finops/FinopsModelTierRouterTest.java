package com.jiakao.ydt.finops;

import com.jiakao.ydt.agent.modelconfig.AgentModelConfigSource;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelScope;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.finops.config.FinopsProperties;
import com.jiakao.ydt.finops.entity.SysAiFinopsConfig;
import com.jiakao.ydt.finops.model.FinopsFeatureCode;
import com.jiakao.ydt.finops.model.FinopsTierLevel;
import com.jiakao.ydt.finops.service.FinopsModelTierRouter;
import com.jiakao.ydt.finops.service.FinopsUsageService;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FinopsModelTierRouterTest {

    @Test
    void routesGeminiFamilyByTierWhilePreserving6ScopeMetadata() {
        FinopsProperties props = new FinopsProperties();
        FinopsUsageService usageService = mock(FinopsUsageService.class);
        SysAiFinopsConfig cfg = defaultDbConfig(1, 1);
        when(usageService.getActiveConfigEntity()).thenReturn(cfg);

        FinopsModelTierRouter router = new FinopsModelTierRouter(props, usageService);
        ResolvedAgentModelConfig base = geminiConfig("gemini-2.5-flash");

        ResolvedAgentModelConfig light = router.resolveForTier(base, FinopsTierLevel.LIGHT);
        assertThat(light.modelName()).isEqualTo("gemini-2.5-flash-lite");
        assertThat(light.scope()).isEqualTo(base.scope());
        assertThat(light.provider()).isEqualTo(base.provider());
        assertThat(light.baseUrl()).isEqualTo(base.baseUrl());
        assertThat(light.apiKey()).isEqualTo(base.apiKey());
        assertThat(light.apiKeyFingerprint()).isEqualTo(base.apiKeyFingerprint());
        assertThat(light.apiKeyBoundOrigin()).isEqualTo(base.apiKeyBoundOrigin());
        assertThat(light.globalRevision()).isEqualTo(base.globalRevision());
        assertThat(light.roleRevision()).isEqualTo(base.roleRevision());
        assertThat(light.keyVersion()).isEqualTo(base.keyVersion());
        assertThat(light.source()).isEqualTo(base.source());

        assertThat(router.resolveForL2(base, "STUDENT").modelName()).isEqualTo("gemini-2.5-flash");
        assertThat(router.resolveForL2(base, "COACH").modelName()).isEqualTo("gemini-2.5-pro");
        assertThat(router.resolveForL2(base, "SCHOOL").modelName()).isEqualTo("gemini-2.5-pro");
        assertThat(router.resolveForL2(base, "ADMIN").modelName()).isEqualTo("gemini-2.5-pro");
        assertThat(router.resolveForFeature(base, FinopsFeatureCode.HOME_SUGGESTION).modelName())
                .isEqualTo("gemini-2.5-flash-lite");
        assertThat(router.resolveForFeature(base, FinopsFeatureCode.OPS_BRIEF).modelName())
                .isEqualTo("gemini-2.5-pro");
        assertThat(router.allowProviderSwitchOnFailure()).isFalse();
    }

    @Test
    void neverRoutesGeminiToNonGeminiEndpointsAndHonorsRollbackSwitches() {
        FinopsProperties props = new FinopsProperties();
        FinopsUsageService usageService = mock(FinopsUsageService.class);
        SysAiFinopsConfig cfg = defaultDbConfig(1, 1);
        when(usageService.getActiveConfigEntity()).thenReturn(cfg);

        FinopsModelTierRouter router = new FinopsModelTierRouter(props, usageService);

        // DashScope Qwen tiers route cleanly within qwen family while blocking cross-vendor gemini-*
        ResolvedAgentModelConfig dashScope = new ResolvedAgentModelConfig(
                AgentModelScope.ADMIN,
                AgentModelProvider.DASHSCOPE_NATIVE,
                "https://dashscope.aliyuncs.com",
                "qwen-plus",
                "sk-test",
                "fp-1",
                "https://dashscope.aliyuncs.com",
                2,
                4,
                1,
                AgentModelConfigSource.ROLE);
        // Currently DB cfg has gemini-* targets -> DashScope MUST NEVER receive gemini-* models
        assertThat(router.resolveForL2(dashScope, "ADMIN")).isSameAs(dashScope);
        assertThat(router.resolveForTier(dashScope, FinopsTierLevel.LIGHT)).isSameAs(dashScope);

        // When DB cfg uses Qwen tiers (default), DashScope routes LIGHT/STANDARD/FLAGSHIP cleanly
        cfg.setLightModelName("qwen-turbo");
        cfg.setStandardModelName("qwen-plus");
        cfg.setFlagshipModelName("qwen-max");
        assertThat(router.resolveForTier(dashScope, FinopsTierLevel.LIGHT).modelName()).isEqualTo("qwen-turbo");
        assertThat(router.resolveForL2(dashScope, "STUDENT").modelName()).isEqualTo("qwen-plus");
        assertThat(router.resolveForL2(dashScope, "ADMIN").modelName()).isEqualTo("qwen-max");
        assertThat(router.resolveForFeature(dashScope, FinopsFeatureCode.HOME_SUGGESTION).modelName())
                .isEqualTo("qwen-turbo");

        // Gemini base must NEVER receive qwen-* targets when DB cfg is Qwen
        ResolvedAgentModelConfig geminiBase = geminiConfig("gemini-2.5-flash");
        assertThat(router.resolveForTier(geminiBase, FinopsTierLevel.FLAGSHIP)).isSameAs(geminiBase);

        // One-click rollback via DB tieringEnabled = 0
        cfg.setTieringEnabled(0);
        assertThat(router.resolveForL2(dashScope, "ADMIN")).isSameAs(dashScope);

        // Same-family guard rejects cross-family target model name
        cfg.setTieringEnabled(1);
        cfg.setFlagshipModelName("gemini-2.5-pro");
        assertThat(router.resolveForTier(dashScope, FinopsTierLevel.FLAGSHIP)).isSameAs(dashScope);
    }

    private static SysAiFinopsConfig defaultDbConfig(int tieringEnabled, int geminiGuard) {
        SysAiFinopsConfig cfg = new SysAiFinopsConfig();
        cfg.setConfigKey("GLOBAL");
        cfg.setTieringEnabled(tieringEnabled);
        cfg.setGeminiOnlyGuard(geminiGuard);
        cfg.setLightModelName("gemini-2.5-flash-lite");
        cfg.setStandardModelName("gemini-2.5-flash");
        cfg.setFlagshipModelName("gemini-2.5-pro");
        return cfg;
    }

    private static ResolvedAgentModelConfig geminiConfig(String modelName) {
        return new ResolvedAgentModelConfig(
                AgentModelScope.ADMIN,
                AgentModelProvider.OPENAI_COMPATIBLE,
                "https://generativelanguage.googleapis.com/v1beta/openai",
                modelName,
                "AIza-test-key",
                "fp-gem",
                "https://generativelanguage.googleapis.com",
                5,
                9,
                1,
                AgentModelConfigSource.ROLE);
    }
}
