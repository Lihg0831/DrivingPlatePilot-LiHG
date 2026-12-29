package com.jiakao.ydt.security.captcha;

import com.jiakao.ydt.security.state.SecurityStateStore;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

class SvgCaptchaServiceTest {

    @Test
    void generatesInlineSvgDataUriWithoutJavaAwtAndConsumesAnswerOnce() throws Exception {
        SecurityStateStore store = new SecurityStateStore();
        SvgCaptchaService service = new SvgCaptchaService(store, 180);

        SvgCaptchaService.GeneratedCaptcha generated = service.generateWithAnswer();
        CaptchaVO vo = generated.vo();

        assertThat(vo.getCaptchaId()).isNotBlank();
        assertThat(vo.getExpireSeconds()).isEqualTo(180);
        assertThat(vo.getSvgDataUri()).startsWith("data:image/svg+xml;base64,");

        String base64 = vo.getSvgDataUri().substring("data:image/svg+xml;base64,".length());
        String decodedSvg = new String(Base64.getDecoder().decode(base64), StandardCharsets.UTF_8);
        assertThat(decodedSvg).contains("<svg").contains("</svg>").contains("<path");

        // Zero java.awt usage in production source
        String source = Files.readString(Path.of(
                "src/main/java/com/jiakao/ydt/security/captcha/SvgCaptchaService.java"));
        assertThat(source).doesNotContain("java.awt");

        // Single-use verification succeeds once and rejects replay
        assertThat(service.verifyAndConsume(vo.getCaptchaId(), generated.answer())).isTrue();
        assertThat(service.verifyAndConsume(vo.getCaptchaId(), generated.answer())).isFalse();
    }

    @Test
    void wrongAnswerImmediatelyInvalidatesCaptchaToPreventBruteForce() {
        SecurityStateStore store = new SecurityStateStore();
        SvgCaptchaService service = new SvgCaptchaService(store, 180);

        SvgCaptchaService.GeneratedCaptcha generated = service.generateWithAnswer();
        String wrong = String.valueOf(Integer.parseInt(generated.answer()) + 99);

        assertThat(service.verifyAndConsume(generated.vo().getCaptchaId(), wrong)).isFalse();
        assertThat(service.verifyAndConsume(generated.vo().getCaptchaId(), generated.answer())).isFalse();
        assertThat(service.verifyAndConsume("", "12")).isFalse();
        assertThat(service.verifyAndConsume(generated.vo().getCaptchaId(), " ")).isFalse();
    }
}
