package com.jiakao.ydt.extnotify;

import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.extnotify.config.ExternalReminderProperties;
import com.jiakao.ydt.extnotify.security.WebhookUrlValidator;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WebhookUrlValidatorTest {

    private static WebhookUrlValidator validatorWithIp(ExternalReminderProperties props, String ipLiteral) {
        return new WebhookUrlValidator(props, host -> new InetAddress[]{InetAddress.getByName(ipLiteral)});
    }

    @Test
    void acceptsPublicHttpsWebhookAndMasksQueryAndFragment() {
        ExternalReminderProperties props = new ExternalReminderProperties();
        WebhookUrlValidator validator = validatorWithIp(props, "104.18.26.90");

        String raw = "https://oapi.dingtalk.com/robot/send?access_token=super-secret-token";
        assertThat(validator.validateAndNormalize(raw)).isEqualTo(raw);
        assertThat(WebhookUrlValidator.maskUrl(raw))
                .isEqualTo("https://oapi.dingtalk.com/robot/send");
        assertThat(WebhookUrlValidator.maskUrl("https://hooks.example.com:8443/notify?k=1#sec"))
                .isEqualTo("https://hooks.example.com:8443/notify");
    }

    @Test
    void blocksHttpByDefaultUserinfoFragmentsAndReservedHostnames() {
        ExternalReminderProperties props = new ExternalReminderProperties();
        WebhookUrlValidator validator = validatorWithIp(props, "104.18.26.90");

        for (String badUrl : List.of(
                "http://hooks.example.com/notify",
                "ftp://hooks.example.com/notify",
                "https://user:pass@hooks.example.com/notify",
                "https://hooks.example.com/notify#frag",
                "https://localhost/hook",
                "https://localhost./hook",
                "https://api.localhost/hook",
                "https://api.localhost./hook",
                "https://svc.local/hook",
                "https://svc.local./hook",
                "https://db.internal/hook",
                "https://db.internal./hook",
                "https://metadata.google.internal/computeMetadata/v1/",
                "https://metadata.google.internal./computeMetadata/v1/",
                "https://./hook",
                "https://hooks.example.com:70000/notify")) {
            assertThatThrownBy(() -> validator.validateAndNormalize(badUrl))
                    .as("Expected SSRF rejection for URL: %s", badUrl)
                    .isInstanceOf(BusinessException.class)
                    .extracting("code").isEqualTo(400);
        }

        // allowHttpWebhook=true only for non-prod test injection
        props.setAllowHttpWebhook(true);
        assertThat(validator.validateAndNormalize("http://hooks.example.com/notify"))
                .isEqualTo("http://hooks.example.com/notify");
    }

    @Test
    void blocksFullPrivateLoopbackLinkLocalCgnatMulticastAndIpv6EmbeddedRanges() throws UnknownHostException {
        ExternalReminderProperties props = new ExternalReminderProperties();

        List<String> disallowedIps = List.of(
                "0.0.0.1",
                "127.0.0.1",
                "10.0.0.5",
                "172.16.0.10",
                "192.168.1.100",
                "169.254.169.254",
                "100.64.0.1",
                "224.0.0.1",
                "::",
                "::1",
                "fc00::1",
                "fd12:3456::1",
                "fe80::1",
                "fec0::1",
                "::ffff:127.0.0.1",
                "::ffff:169.254.169.254",
                "64:ff9b::10.0.0.1",
                "2002:0a00:0001::1");

        for (String ip : disallowedIps) {
            WebhookUrlValidator validator = validatorWithIp(props, ip);
            assertThatThrownBy(() -> validator.validateAndNormalize("https://webhook.example.com/hook"))
                    .as("Expected SSRF block for resolved IP %s", ip)
                    .isInstanceOf(BusinessException.class)
                    .extracting("code").isEqualTo(400);
        }

        // DNS failure must also reject
        WebhookUrlValidator dnsFail = new WebhookUrlValidator(props, host -> {
            throw new UnknownHostException(host);
        });
        assertThatThrownBy(() -> dnsFail.validateAndNormalize("https://nonexistent.example.com/hook"))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);
    }
}
