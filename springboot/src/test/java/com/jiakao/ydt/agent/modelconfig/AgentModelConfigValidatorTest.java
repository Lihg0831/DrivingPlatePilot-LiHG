package com.jiakao.ydt.agent.modelconfig;

import com.jiakao.ydt.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * T1-2 acceptance tests for URL normalization, SSRF blocking, provider/URL consistency,
 * and key-origin binding rules (SPEC-01 FR-01-03, NFR-01-03, §14.2, §17.3, AC-01-03).
 */
class AgentModelConfigValidatorTest {

    private static AgentModelConfigValidator validatorWithFixedDns(
            AgentModelConfigProperties props,
            String ipForHost) {
        return new AgentModelConfigValidator(props, host -> {
            try {
                return new InetAddress[]{InetAddress.getByName(ipForHost)};
            } catch (UnknownHostException e) {
                throw new RuntimeException(e);
            }
        });
    }

    @Test
    void normalizesPublicHttpsUrlAndOriginCorrectly() {
        AgentModelConfigProperties props = new AgentModelConfigProperties();
        AgentModelConfigValidator validator = validatorWithFixedDns(props, "104.18.26.90");

        String normalized = validator.validateAndNormalizeBaseUrl("https://API.DeepSeek.com:443/v1/");
        assertThat(normalized).isEqualTo("https://api.deepseek.com/v1");
        assertThat(validator.normalizeOrigin("https://API.DeepSeek.com:443/v1/chat/completions"))
                .isEqualTo("https://api.deepseek.com");
        assertThat(validator.normalizeOrigin("https://gateway.example.com:8443/v1"))
                .isEqualTo("https://gateway.example.com:8443");
    }

    @Test
    void rejectsNonHttpsDangerousSchemesUserinfoFragmentsAndPrivateOrMetadataAddresses() {
        AgentModelConfigProperties props = new AgentModelConfigProperties();
        AgentModelConfigValidator publicDnsValidator = validatorWithFixedDns(props, "104.18.26.90");

        // Non-HTTPS or forbidden schemes
        for (String badUrl : List.of(
                "http://api.deepseek.com/v1",
                "file:///etc/passwd",
                "ftp://example.com/model",
                "jdbc:mysql://127.0.0.1:3306/db",
                "https://user:pass@api.deepseek.com/v1",
                "https://api.deepseek.com/v1#frag",
                "https://api.deepseek.com:99999/v1")) {
            assertThatThrownBy(() -> publicDnsValidator.validateAndNormalizeBaseUrl(badUrl))
                    .as("Expected rejection for URL: %s", badUrl)
                    .isInstanceOf(BusinessException.class)
                    .extracting("code").isEqualTo(400);
        }

        // Loopback, private RFC1918, cloud metadata, CGNAT
        for (String privateIp : List.of(
                "127.0.0.1",
                "10.0.0.5",
                "172.16.0.10",
                "192.168.1.100",
                "169.254.169.254",
                "100.64.0.1",
                "0.0.0.0",
                "::1")) {
            AgentModelConfigValidator privateValidator = validatorWithFixedDns(props, privateIp);
            assertThatThrownBy(() -> privateValidator.validateAndNormalizeBaseUrl("https://internal.local/v1"))
                    .as("Expected SSRF rejection for resolved IP: %s", privateIp)
                    .isInstanceOf(BusinessException.class)
                    .extracting("code").isEqualTo(400);
        }
    }

    @Test
    void enforcesAllowedHostsWhenConfiguredAndAllowsExplicitlyWhitelistedHost() {
        AgentModelConfigProperties props = new AgentModelConfigProperties();
        props.setAllowedHosts(List.of("api.deepseek.com", "dashscope.aliyuncs.com"));
        AgentModelConfigValidator validator = validatorWithFixedDns(props, "104.18.26.90");

        assertThat(validator.validateAndNormalizeBaseUrl("https://api.deepseek.com/v1"))
                .isEqualTo("https://api.deepseek.com/v1");

        assertThatThrownBy(() -> validator.validateAndNormalizeBaseUrl("https://evil.example.com/v1"))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);
    }

    @Test
    void enforcesProviderAndBaseUrlConsistency() {
        AgentModelConfigProperties props = new AgentModelConfigProperties();
        AgentModelConfigValidator validator = validatorWithFixedDns(props, "104.18.26.90");

        // OpenAI-compatible works with DeepSeek and DashScope compatible-mode
        validator.validateProviderAndUrlConsistency(
                AgentModelProvider.OPENAI_COMPATIBLE, "https://api.deepseek.com/v1");
        validator.validateProviderAndUrlConsistency(
                AgentModelProvider.OPENAI_COMPATIBLE, "https://dashscope.aliyuncs.com/compatible-mode/v1");

        // DashScope native works with dashscope.aliyuncs.com
        validator.validateProviderAndUrlConsistency(
                AgentModelProvider.DASHSCOPE_NATIVE, "https://dashscope.aliyuncs.com");

        // DashScope native must reject OpenAI-compatible endpoints or non-DashScope hosts
        assertThatThrownBy(() -> validator.validateProviderAndUrlConsistency(
                AgentModelProvider.DASHSCOPE_NATIVE, "https://dashscope.aliyuncs.com/compatible-mode/v1"))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);
        assertThatThrownBy(() -> validator.validateProviderAndUrlConsistency(
                AgentModelProvider.DASHSCOPE_NATIVE, "https://api.deepseek.com/v1"))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);
    }

    @Test
    void enforcesKeyOriginBindingForKeepReplaceAndClearActions() {
        AgentModelConfigProperties props = new AgentModelConfigProperties();
        AgentModelConfigValidator validator = validatorWithFixedDns(props, "104.18.26.90");

        // KEEP succeeds when origin matches
        validator.validateKeyActionPolicy(
                AgentModelApiKeyAction.KEEP,
                null,
                "https://api.deepseek.com/v1",
                "https://api.deepseek.com",
                true,
                true);

        // KEEP fails when origin changed -> must re-enter API Key (AC-01-03)
        assertThatThrownBy(() -> validator.validateKeyActionPolicy(
                AgentModelApiKeyAction.KEEP,
                null,
                "https://openrouter.ai/api/v1",
                "https://api.deepseek.com",
                true,
                true))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("地址已更换")
                .extracting("code").isEqualTo(400);

        // KEEP fails when no existing key
        assertThatThrownBy(() -> validator.validateKeyActionPolicy(
                AgentModelApiKeyAction.KEEP,
                null,
                "https://api.deepseek.com/v1",
                null,
                false,
                true))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);

        // REPLACE fails when new key is blank
        assertThatThrownBy(() -> validator.validateKeyActionPolicy(
                AgentModelApiKeyAction.REPLACE,
                "   ",
                "https://api.deepseek.com/v1",
                null,
                false,
                true))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);

        // CLEAR fails when retaining a custom URL
        assertThatThrownBy(() -> validator.validateKeyActionPolicy(
                AgentModelApiKeyAction.CLEAR,
                null,
                "https://api.deepseek.com/v1",
                "https://api.deepseek.com",
                true,
                true))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);

        // CLEAR succeeds when role is not setting a custom URL (inheriting parent/env)
        validator.validateKeyActionPolicy(
                AgentModelApiKeyAction.CLEAR,
                null,
                null,
                "https://api.deepseek.com",
                true,
                false);
    }

    @Test
    void validatesModelNameLengthAndControlChars() {
        AgentModelConfigProperties props = new AgentModelConfigProperties();
        AgentModelConfigValidator validator = validatorWithFixedDns(props, "104.18.26.90");

        assertThat(validator.validateAndNormalizeModelName("  deepseek-chat  ")).isEqualTo("deepseek-chat");
        assertThatThrownBy(() -> validator.validateAndNormalizeModelName("   "))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> validator.validateAndNormalizeModelName("a".repeat(129)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> validator.validateAndNormalizeModelName("bad\nmodel"))
                .isInstanceOf(BusinessException.class);
    }
}
