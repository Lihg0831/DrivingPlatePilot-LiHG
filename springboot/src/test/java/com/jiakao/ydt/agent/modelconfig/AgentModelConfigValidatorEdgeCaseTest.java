package com.jiakao.ydt.agent.modelconfig;

import com.jiakao.ydt.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Gate 2 regression tests for SSRF, IPv6 embedding, URL normalization,
 * and provider/URL consistency edge cases in {@link AgentModelConfigValidator}.
 */
class AgentModelConfigValidatorEdgeCaseTest {

    private static AgentModelConfigValidator validatorWithRealLiteralDns(AgentModelConfigProperties props) {
        return new AgentModelConfigValidator(props, host -> {
            try {
                // Use real InetAddress literal parsing for IPv4/IPv6 literals; fall back to public IP for hostnames
                String bare = host.startsWith("[") && host.endsWith("]")
                        ? host.substring(1, host.length() - 1)
                        : host;
                if (bare.contains(":") || bare.matches("\\d+\\.\\d+\\.\\d+\\.\\d+")) {
                    return InetAddress.getAllByName(bare);
                }
                return new InetAddress[]{InetAddress.getByName("104.18.26.90")};
            } catch (UnknownHostException e) {
                throw new RuntimeException(e);
            }
        });
    }

    @Test
    void rejectsIpv4CompatibleNat64And6to4EmbeddedPrivateOrMetadataAddresses() {
        AgentModelConfigProperties props = new AgentModelConfigProperties();
        AgentModelConfigValidator validator = validatorWithRealLiteralDns(props);

        // IPv4-mapped IPv6 (unwrapped by JDK) is already rejected,
        // but IPv4-compatible IPv6 (::/96), NAT64 (64:ff9b::/96), and 6to4 (2002::/16) must ALSO be rejected.
        for (String dangerousIpv6Url : List.of(
                "https://[::ffff:127.0.0.1]/v1",
                "https://[::ffff:169.254.169.254]/v1",
                "https://[::127.0.0.1]/v1",
                "https://[::169.254.169.254]/v1",
                "https://[::10.0.0.1]/v1",
                "https://[64:ff9b::127.0.0.1]/v1",
                "https://[64:ff9b::169.254.169.254]/v1",
                "https://[2002:7f00:0001::]/v1")) {
            assertThatThrownBy(() -> validator.validateAndNormalizeBaseUrl(dangerousIpv6Url))
                    .as("Expected SSRF rejection for IPv6 embedded address: %s", dangerousIpv6Url)
                    .isInstanceOf(BusinessException.class)
                    .extracting("code").isEqualTo(400);
        }
    }

    @Test
    void rejectsPercentEncodedCompatibleModePathForDashScopeNative() {
        AgentModelConfigProperties props = new AgentModelConfigProperties();
        AgentModelConfigValidator validator = validatorWithRealLiteralDns(props);

        assertThatThrownBy(() -> validator.validateProviderAndUrlConsistency(
                AgentModelProvider.DASHSCOPE_NATIVE,
                "https://dashscope.aliyuncs.com/%63ompatible-mode/v1"))
                .as("Percent-encoded /compatible-mode must not bypass DASHSCOPE_NATIVE check")
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);
    }

    @Test
    void normalizesMultipleRootSlashesWithoutTrailingSlash() {
        AgentModelConfigProperties props = new AgentModelConfigProperties();
        AgentModelConfigValidator validator = validatorWithRealLiteralDns(props);

        assertThat(validator.validateAndNormalizeBaseUrl("HTTPS://API.DeepSeek.com:443///"))
                .isEqualTo("https://api.deepseek.com");
    }
}
